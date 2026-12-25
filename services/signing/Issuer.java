import app.vivy.android.Enrollment;
import com.android.apksig.SigningCertificateLineage;
import com.android.apksig.SigningCertificateLineage.SignerConfig;
import com.android.apksig.SigningCertificateLineage.SignerCapabilities;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.Arrays;

/** One foreground, loopback-only session. Transport never authenticates the owner. */
public final class Issuer {
  static byte[] issue(byte[] request,byte[] proof,byte[] hello,long version,KeyStore store,
                      char[] pass,PrivateKey session) throws Exception {
    byte[][] fields=Enrollment.unpack(request,5);
    X509Certificate parent=(X509Certificate)store.getCertificate("vivy");
    X509Certificate child=Enrollment.certificate(fields[2]);
    Enrollment.check(Arrays.equals(fields[1],parent.getEncoded()) && !child.equals(parent)
        && Arrays.equals(hello,fields[3]) && fields[4].length==32
        && Arrays.equals(fields[0],Enrollment.unpack(Enrollment.request(version,fields[1],fields[2],hello),5)[0]));
    Enrollment.verify(child.getPublicKey(),request,proof);
    SignerConfig origin=new SignerConfig.Builder((PrivateKey)store.getKey("vivy",pass),parent).build();
    SignerConfig device=new SignerConfig.Builder((com.android.apksig.KeyConfig)null,child).build();
    // AndroidX declares a signature permission. Without PERMISSION, Android rejects its redeclaration.
    SignerCapabilities minimal=new SignerCapabilities.Builder().setInstalledData(true).setSharedUid(false)
        .setAuth(false).setRollback(false).setPermission(true).build();
    byte[] chain=new SigningCertificateLineage.Builder(origin,device).setMinSdkVersion(28)
        .setOriginalCapabilities(minimal).setNewCapabilities(minimal).build().getBytes();
    byte[] grant=Enrollment.pack(request,chain,Enrollment.sign(session,Enrollment.pack(request,chain)));
    Enrollment.validate(grant,request);
    return grant;
  }

  public static void main(String[] args) throws Exception {
    if (args.length!=2 || System.console()==null) throw new IllegalArgumentException("Interactive console: Issuer <issuer.p12> <installed version>");
    long version=Long.parseLong(args[1]);
    char[] pass=System.console().readPassword("Issuer store password: ");
    KeyStore ks=KeyStore.getInstance("PKCS12");
    try(InputStream in=Files.newInputStream(Paths.get(args[0]))) { ks.load(in,pass); }
    try(ServerSocket server=new ServerSocket(Enrollment.PORT,1,InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(120000);
      System.out.println("Waiting for one owner-verified device via USB");
      try(Socket socket=server.accept()) {
        socket.setSoTimeout(120000);
        DataInputStream in=new DataInputStream(socket.getInputStream());
        DataOutputStream out=new DataOutputStream(socket.getOutputStream());
        KeyPairGenerator g=KeyPairGenerator.getInstance("EC");
        g.initialize(256);
        KeyPair session=g.generateKeyPair();
        byte[] hello=Enrollment.pack(Enrollment.nonce(),session.getPublic().getEncoded());
        Enrollment.write(out,hello);
        byte[] request=Enrollment.read(in);
        System.out.println("Vivy "+version+" → "+(version+1)+"  "+Enrollment.code(request));
        System.out.println("Verify the owner and installed release independently. Compare both screens. Device certificate: "+
            Enrollment.hash(Enrollment.unpack(request,5)[2]));
        byte[] proof=Enrollment.read(in);
        String answer=System.console().readLine("If authorized, type APPROVE followed by a space and the exact phone code: ");
        Enrollment.check(("APPROVE "+Enrollment.code(request)).equals(answer));
        Enrollment.write(out,issue(request,proof,hello,version,ks,pass,session.getPrivate()));
      }
    } finally {Arrays.fill(pass,'\0');}
  }
}
