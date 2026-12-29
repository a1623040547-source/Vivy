package app.vivy.android;

import java.nio.file.*;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class SshTransportTest {
  static String pin;
  static SshTransport.Target target;
  static SshTransport.Credential credential;
  static SshTransport.Result check(String status,String op,String value,byte[] data,int timeout) throws Exception {
    SshTransport.Result r=new SshTransport(target,pin,credential).run(op,value,data,timeout,()->true);
    if(!status.equals(r.status))throw new AssertionError(status+" got "+r.status);
    System.out.println(status);
    return r;
  }
  public static void main(String[] args) throws Exception {
    String dir=args[0]+"/selected workspace";
    target=new SshTransport.Target(args[1],"127.0.0.1",Integer.parseInt(args[2]),dir);
    String seen=check("verify_host","probe","",null,4000).fingerprint;
    if(!seen.equals(args[3]))throw new AssertionError();
    pin=seen;
    check("auth_failed","exec","touch incorrect",null,4000);
    KeyFactory keys=KeyFactory.getInstance("RSA");
    byte[] raw=Base64.getDecoder().decode(Files.readString(Path.of("client"))
        .replaceAll("-----[^-]+-----|\\s",""));
    credential=new SshTransport.Credential(keys.generatePrivate(new PKCS8EncodedKeySpec(raw)),
        (RSAPublicKey)keys.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(Path.of("client.der")))));
    pin="different";
    check("host_changed","exec","touch incorrect",null,4000);
    pin=seen;
    var r=check("executed","exec","printf sample > test; printf hi; printf err >&2; exit 7",null,4000);
    if(r.exit!=7 || !r.output.equals("hi") || !r.error.equals("err") ||
        Files.exists(Path.of(dir,"incorrect")))throw new AssertionError();
    var eof=check("executed","exec","cat; printf done",null,4000);
    if(eof.exit!=0 || !eof.output.equals("done"))throw new AssertionError();
    byte[] data={9,0,1,-1};
    check("uploaded","put","round trip",data,4000);
    if(!Arrays.equals(data,check("downloaded","get","round trip",null,4000).bytes))throw new AssertionError();
    if(!new String(check("downloaded","get","test",null,4000).bytes).equals("sample"))throw new AssertionError();
    check("already_exists","put","test",data,4000);
    check("invalid_filename","get","../client",null,4000);
    Files.createSymbolicLink(Path.of(dir,"link"),Path.of("test"));
    check("not_regular","get","link",null,4000);
    Files.write(Path.of(dir,"large"),new byte[SshTransport.LIMIT+1]);
    check("too_large","get","large",null,4000);
    if(!check("timeout","exec","sleep 3",null,1100).dispatched)throw new AssertionError();
    AtomicInteger count=new AtomicInteger();
    var c=new SshTransport(target,pin,credential).run("exec","sleep 3",null,4500,()->count.incrementAndGet()<9);
    if(!c.status.equals("cancelled")||!c.dispatched)throw new AssertionError();
    System.out.println("cancelled");
  }
}
