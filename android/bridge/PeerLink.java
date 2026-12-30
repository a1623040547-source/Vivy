package app.vivy.android;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.util.*;
import javax.net.ssl.*;

/** One connection and two fresh, proof-of-possession keys. Trust comes from BOTH
 * people comparing the combined fingerprint, never from a network service name. */
final class PeerLink implements Closeable {
  private final SSLSocket socket;
  private final DataInputStream in;
  private final DataOutputStream out;
  final String code;
  PeerLink(Socket raw, boolean sender, PrivateKey key, X509Certificate cert) throws Exception {
    SSLContext tls=SSLContext.getInstance("TLS");
    X509KeyManager identity=new X509KeyManager(){
      public PrivateKey getPrivateKey(String alias){return key;}
      public X509Certificate[] getCertificateChain(String alias){return new X509Certificate[]{cert};}
      public String[] getClientAliases(String type,Principal[] issuers){return new String[]{"peer"};}
      public String[] getServerAliases(String type,Principal[] issuers){return new String[]{"peer"};}
      public String chooseClientAlias(String[] types,Principal[] issuers,Socket s){return "peer";}
      public String chooseServerAlias(String type,Principal[] issuers,Socket s){return "EC".equals(type)?"peer":null;}
    };
    X509TrustManager temporary=new X509TrustManager(){
      public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
      public void checkClientTrusted(X509Certificate[] c,String type)throws CertificateException{check(c);}
      public void checkServerTrusted(X509Certificate[] c,String type)throws CertificateException{check(c);}
      private void check(X509Certificate[] c)throws CertificateException{
        if(c==null || c.length!=1 || !(c[0].getPublicKey() instanceof ECPublicKey ec)
            || ec.getParams().getCurve().getField().getFieldSize()!=256
            || !c[0].getSubjectX500Principal().equals(c[0].getIssuerX500Principal())
            || !c[0].getSigAlgOID().equals("1.2.840.10045.4.3.2")
            || Arrays.equals(cert.getPublicKey().getEncoded(),ec.getEncoded()))throw new CertificateException();
        try {c[0].checkValidity(); c[0].verify(ec);}
        catch(GeneralSecurityException e){throw new CertificateException(e);}
      }
    };
    tls.init(new KeyManager[]{identity},new TrustManager[]{temporary},null);
    socket=(SSLSocket)tls.getSocketFactory().createSocket(raw,raw.getInetAddress().getHostAddress(),raw.getPort(),true);
    socket.setUseClientMode(sender);
    if(!sender)socket.setNeedClientAuth(true);
    socket.setEnabledProtocols(new String[]{"TLSv1.2"});
    socket.setEnabledCipherSuites(new String[]{"TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256"});
    socket.setSoTimeout(10000);
    socket.startHandshake();
    socket.setSoTimeout(120000);
    var hash=MessageDigest.getInstance("SHA-256");
    byte[] me=cert.getPublicKey().getEncoded();
    byte[] other=socket.getSession().getPeerCertificates()[0].getPublicKey().getEncoded();
    hash.update(sender?me:other);
    hash.update(sender?other:me);
    byte[] digest=hash.digest();
    StringBuilder display=new StringBuilder();
    for(int i=0;i<12;i++)display.append(String.format(Locale.ROOT,"%02X%s",digest[i],i%2==1 && i<11?" ":""));
    code=display.toString();
    in=new DataInputStream(socket.getInputStream());
    out=new DataOutputStream(socket.getOutputStream());
  }
  void send(String text)throws IOException{
    byte[] data=text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    if(data.length>1600)throw new IOException();
    out.writeShort(data.length);
    out.write(data);
    out.flush();
  }
  String read()throws IOException{
    int n=in.readUnsignedShort();
    if(n==0 || n>1600)throw new IOException();
    byte[] data=new byte[n];
    in.readFully(data);
    return java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString();
  }
  public void close()throws IOException{socket.close();}
}
