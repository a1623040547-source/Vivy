import app.vivy.android.Enrollment;
import com.sun.net.httpserver.HttpsServer;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.util.Arrays;
import javax.net.ssl.*;

/** Only synthetic certificates. Generate two EC test keystores with alias tls and SAN IP:127.0.0.1. */
public final class OwnerTest {
  static HttpClient client;
  static HttpsServer server;
  static byte[] parent;
  static final char[] lab="test-only".toCharArray();
  static byte[] post(String name,byte[] data,int expected) throws Exception {
    var request=HttpRequest.newBuilder(URI.create("https://127.0.0.1:"+server.getAddress().getPort()+"/"+name))
        .header("Content-Type","application/octet-stream").POST(HttpRequest.BodyPublishers.ofByteArray(data)).build();
    var response=client.send(request,HttpResponse.BodyHandlers.ofByteArray());
    Enrollment.check(response.statusCode()==expected);
    return expected==200 ? Enrollment.unpack(response.body(),1)[0] : null;
  }
  static byte[] attempt(KeyStore device,byte[] credential) throws Exception {
    byte[] hello=post("challenge",new byte[0],200);
    byte[] request=Enrollment.request(126,parent,device.getCertificate("tls").getEncoded(),hello);
    return Enrollment.pack(request,Enrollment.sign((PrivateKey)device.getKey("tls",lab),request),credential);
  }
  static byte[] chain(byte[] attempt) throws Exception {
    byte[] reply=post("approve",attempt,200);
    Enrollment.validate(reply,Enrollment.unpack(attempt,3)[0]);
    return Enrollment.unpack(reply,3)[1];
  }
  public static void main(String[] args) throws Exception {
    char[] pass="vivy-open-test".toCharArray();
    var store=Issuer.load(args[0],pass);
    parent=store.getCertificate("vivy").getEncoded();
    Enrollment.check(EnrollmentLab.TEST.equals(Enrollment.hash(parent)));
    var first=Issuer.load(args[1],lab);
    var other=Issuer.load(args[2],lab);
    var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    trust.init(first);
    var tls=SSLContext.getInstance("TLS");
    tls.init(null,trust.getTrustManagers(),null);
    client=HttpClient.newBuilder().sslContext(tls).build();
    byte[] owner=Enrollment.nonce(),saved=null;
    Path ledger=Files.createTempDirectory("vivy-owner").resolve("registration");
    for(int i=0;i<2;i++){
      server=Issuer.serve(Issuer.context(first,lab),store,pass,126,
          proof->MessageDigest.isEqual(owner,proof),ledger,0);
      try {
        post("approve",attempt(first,Enrollment.nonce()),403);
        if(i==0) Enrollment.check(!Files.exists(ledger));
        byte[] request=attempt(first,owner);
        byte[] value=chain(request);
        post("approve",request,403);
        post("approve",attempt(other,owner),403);
        if(i==0)saved=value;
        else Enrollment.check(Arrays.equals(value,saved));
      }finally{server.stop(0);}
    }
    System.out.println("HTTPS owner verification, replay denial, other-device denial, same-key recovery across restart OK");
  }
}
