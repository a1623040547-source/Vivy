import app.vivy.android.Enrollment;
import java.security.*;
import java.nio.file.*;


/** Runs the same HTTPS issuer, restricted to the isolated test identity. */
public final class EnrollmentLab {
  static final String TEST="97ac564e55a34697a3604a27c9e9d9e1a2505c79a0e2426e1989c7d60a9220ab";
  public static void main(String[] args) throws Exception {
    char[] pass="vivy-open-test".toCharArray(), transport="test-only".toCharArray();
    KeyStore store=Issuer.load(args[0],pass);
    Enrollment.check(TEST.equals(Enrollment.hash(store.getCertificate("vivy").getEncoded())));
    long version=Long.parseLong(args[1]);
    String mode=args[3];
    if(mode.equals("negative")) {
      KeyStore child=Issuer.load(args[2],transport);
      KeyPair session=KeyPairGenerator.getInstance("EC").generateKeyPair();
      byte[] hello=Enrollment.pack(Enrollment.nonce(),session.getPublic().getEncoded());
      byte[] old=store.getCertificate("vivy").getEncoded(),device=child.getCertificate("tls").getEncoded();
      byte[] req=Enrollment.request(version,old,device,hello);
      byte[] proof=Enrollment.sign((PrivateKey)child.getKey("tls",transport),req);
      byte[] bad=proof.clone();bad[bad.length-1]^=1;
      reject(()->Issuer.issue(req,bad,hello,version,store,pass,session.getPrivate()));
      reject(()->Issuer.issue(req,proof,Enrollment.nonce(),version,store,pass,session.getPrivate()));
      reject(()->Issuer.issue(req,proof,hello,version+1,store,pass,session.getPrivate()));
      byte[] grant=Issuer.issue(req,proof,hello,version,store,pass,session.getPrivate());
      reject(()->Enrollment.validate(grant,Enrollment.request(version,old,device,hello)));
      grant[grant.length-1]^=1;
      reject(()->Enrollment.validate(grant,req));
      System.out.println("Rejected wrong proof, session, version, replay and modified grant");
      return;
    }
    Enrollment.check(mode.equals("account") && args.length==6);
    byte[] expected=Files.readAllBytes(Paths.get(args[4]));
    Enrollment.check(expected.length==32);
    Issuer.serve(Issuer.context(Issuer.load(args[2],transport),transport),store,pass,version,
        credential->MessageDigest.isEqual(expected,MessageDigest.getInstance("SHA-256").digest(credential)),
        Paths.get(args[5]),Enrollment.PORT);
    System.out.println("Synthetic owner service ready");
  }
  interface Attempt { void run() throws Exception; }
  static void reject(Attempt attempt) throws Exception {
    try { attempt.run();throw new AssertionError("unexpected authorization"); }
    catch(SecurityException|SignatureException expected) {}
  }
}
