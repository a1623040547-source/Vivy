package app.vivy.android;

import com.jcraft.jsch.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** One bounded operation per connection. Never retry an ambiguous remote write. */
final class SshTransport {
  static final int LIMIT = 16384;

  static final class Target {
    final String user, host, directory;
    final int port;
    Target(String user, String host, int port, String directory) {
      if (!user.matches("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,63}") ||
          !host.matches("[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}") || port < 1 || port > 65535 ||
          !directory.matches("/[a-zA-Z0-9_./ -]{0,512}")) throw new IllegalArgumentException();
      this.user=user;
      this.host=host;
      this.port=port;
      this.directory=directory;
    }
  }

  // Android KeyChain private keys are handles. Only JCA signs the SSH authentication payload.
  static final class Credential implements Identity {
    private final PrivateKey key;
    private final byte[] blob;
    Credential(PrivateKey key, RSAPublicKey pub) throws IOException {
      if (pub.getModulus().bitLength() < 2048) throw new IllegalArgumentException();
      this.key=key;
      blob=packet("ssh-rsa",pub.getPublicExponent().toByteArray(),pub.getModulus().toByteArray());
    }
    private static byte[] packet(String name, byte[]... values) throws IOException {
      ByteArrayOutputStream buffer=new ByteArrayOutputStream();
      DataOutputStream out=new DataOutputStream(buffer);
      out.writeInt(name.length());
      out.writeBytes(name);
      for(byte[] bytes:values){ out.writeInt(bytes.length); out.write(bytes); }
      return buffer.toByteArray();
    }
    public byte[] getSignature(byte[] bytes,String algorithm) {
      if (!"rsa-sha2-512".equals(algorithm) && !"rsa-sha2-256".equals(algorithm)) return null;
      try {
        Signature signer=Signature.getInstance(algorithm.endsWith("512")?"SHA512withRSA":"SHA256withRSA");
        signer.initSign(key);
        signer.update(bytes);
        return packet(algorithm,signer.sign());
      } catch (GeneralSecurityException | IOException e) {return null;}
    }
    public byte[] getPublicKeyBlob(){return blob.clone();}
    public byte[] getSignature(byte[] bytes){return null;}
    public String getAlgName(){return "ssh-rsa";}
    public String getName(){return "Android KeyChain";}
    public boolean setPassphrase(byte[] secret){return false;}
    public boolean isEncrypted(){return false;}
    public void clear(){}
  }

  private static final class Pin implements HostKeyRepository {
    final String expected;
    volatile String seen;
    Pin(String expected){this.expected=expected;}
    public int check(String host,byte[] blob){
      try {
        seen="SHA256:"+Base64.getEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(blob));
        return seen.equals(expected)?OK:NOT_INCLUDED;
      } catch (GeneralSecurityException e){return NOT_INCLUDED;}
    }
    public String getKnownHostsRepositoryID(){return "Pinned host";}
    public HostKey[] getHostKey(){return new HostKey[0];}
    public HostKey[] getHostKey(String host,String type){return getHostKey();}
    public void add(HostKey key,UserInfo info){}
    public void remove(String host,String type){}
    public void remove(String host,String type,byte[] key){}
  }

  static final class Result {
    final String status;
    int exit=-1;
    boolean truncated, dispatched;
    String output="", error="", fingerprint="";
    byte[] bytes;
    Result(String status){this.status=status;}
  }

  private static final class Capture extends OutputStream {
    final ByteArrayOutputStream data=new ByteArrayOutputStream();
    boolean truncated;
    public void write(int value) {
      if(data.size()<LIMIT)data.write(value); else truncated=true;
    }
    public void write(byte[] bytes,int offset,int size) {
      int n=Math.min(LIMIT-data.size(),size);
      data.write(bytes,offset,n);
      truncated |= n<size;
    }
    public String toString(){return new String(data.toByteArray(),StandardCharsets.UTF_8);}
  }

  private final Pin pin;
  private final Session session;
  private final String directory;
  private volatile boolean dispatched, cancelled;

  SshTransport(Target target, String fingerprint, Credential identity) throws JSchException {
    pin=new Pin(fingerprint);
    directory=target.directory;
    JSch client=new JSch();
    client.setHostKeyRepository(pin);
    if(identity!=null)client.addIdentity(identity,null);
    session=client.getSession(target.user,target.host,target.port);
    session.setConfig("StrictHostKeyChecking","yes");
    session.setConfig("PreferredAuthentications","publickey");
    session.setConfig("PubkeyAcceptedAlgorithms","rsa-sha2-512,rsa-sha2-256");
    session.setConfig("server_host_key","ecdsa-sha2-nistp256,rsa-sha2-512,rsa-sha2-256");
    session.setConfig("kex","ecdh-sha2-nistp256,diffie-hellman-group14-sha256");
    session.setConfig("cipher.c2s","aes128-ctr,aes256-ctr");
    session.setConfig("cipher.s2c","aes128-ctr,aes256-ctr");
    session.setDaemonThread(true);
  }

  Result run(String op,String value,byte[] data,int timeout,BooleanSupplier active) {
    if(!active.getAsBoolean())return new Result("cancelled");
    FutureTask<Result> task=new FutureTask<>(()->execute(op,value,data,timeout));
    Thread worker=new Thread(task,"Vivy SSH");
    worker.setDaemon(true);
    long end=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeout);
    worker.start();
    Result result;
    try {
      for(;;){
        long left=end-System.nanoTime();
        if(!active.getAsBoolean()){result=new Result("cancelled");break;}
        if(left<=0){result=new Result("timeout");break;}
        try {result=task.get(Math.min(left,100000000L),TimeUnit.NANOSECONDS);break;}
        catch(TimeoutException ignored){}
      }
    } catch(InterruptedException e){Thread.currentThread().interrupt();result=new Result("cancelled");}
      catch(ExecutionException e){result=new Result("transport_error");}
    finally {
      cancelled=true;
      task.cancel(true);
      session.disconnect();
    }
    result.dispatched=dispatched;
    return result;
  }

  private Result execute(String op,String value,byte[] data,int timeout) {
    try {
      session.connect(Math.min(10000,timeout));
      if(cancelled || pin.expected==null)return new Result("cancelled");
      if(op.equals("exec")){
        ChannelExec cmd=(ChannelExec)session.openChannel("exec");
        Capture out=new Capture(),err=new Capture();
        cmd.setCommand("cd '"+directory+"' && (\n"+value+"\n)");
        cmd.setInputStream(new ByteArrayInputStream(new byte[0]));
        cmd.setOutputStream(out);
        cmd.setErrStream(err);
        if(cancelled)return new Result("cancelled");
        dispatched=true;
        cmd.connect(timeout);
        while(!cmd.isClosed())Thread.sleep(15);
        Result r=new Result(cmd.getExitStatus()<0?"unknown_exit":"executed");
        r.exit=cmd.getExitStatus();
        r.output=out.toString();
        r.error=err.toString();
        r.truncated=out.truncated||err.truncated;
        return r;
      }
      if(!value.matches("[a-zA-Z0-9_][a-zA-Z0-9_. -]{0,159}"))return new Result("invalid_filename");
      ChannelSftp files=(ChannelSftp)session.openChannel("sftp");
      files.connect(timeout);
      files.cd(directory);
      if(op.equals("get")){
        SftpATTRS attr=files.lstat(value);
        if(!attr.isReg() || attr.isLink())return new Result("not_regular");
        if(attr.getSize()>LIMIT)return new Result("too_large");
        Capture bytes=new Capture();
        try(InputStream in=files.get(value)){
          byte[] buffer=new byte[4096];
          for(int n;(n=in.read(buffer))!=-1;){
            bytes.write(buffer,0,n);
            if(bytes.truncated)return new Result("too_large");
          }
        }
        Result r=new Result("downloaded");
        r.bytes=bytes.data.toByteArray();
        return r;
      }
      if(!op.equals("put") || data==null || data.length>LIMIT)return new Result("invalid_upload");
      try { files.lstat(value); return new Result("already_exists"); }
      catch(SftpException e){if(e.id!=ChannelSftp.SSH_FX_NO_SUCH_FILE)throw e;}
      if(cancelled)return new Result("cancelled");
      dispatched=true;
      files.put(new ByteArrayInputStream(data),value);
      return new Result("uploaded");
    } catch (JSchException e) {
      if(pin.seen!=null && !pin.seen.equals(pin.expected)){
        Result r=new Result(pin.expected==null?"verify_host":"host_changed");
        r.fingerprint=pin.seen;
        return r;
      }
      if(e.getCause() instanceof java.net.SocketTimeoutException)return new Result("timeout");
      if(String.valueOf(e.getMessage()).startsWith("Auth fail"))return new Result("auth_failed");
      return new Result("connection_failed");
    } catch (SftpException e){return new Result(e.id==2?"missing_path":"sftp_failed");}
      catch (IOException e){return new Result("transfer_failed");}
      catch (InterruptedException e){Thread.currentThread().interrupt();return new Result("cancelled");}
    finally {session.disconnect();}
  }
}
