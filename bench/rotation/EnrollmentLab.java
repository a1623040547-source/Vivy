import app.vivy.android.Enrollment;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.Arrays;

public final class EnrollmentLab {
  static final String TEST="97ac564e55a34697a3604a27c9e9d9e1a2505c79a0e2426e1989c7d60a9220ab";
  public static void main(String[] args) throws Exception {
    KeyStore store=KeyStore.getInstance("PKCS12");
    char[] pass="vivy-open-test".toCharArray();
    try(InputStream input=Files.newInputStream(Paths.get(args[0]))) {store.load(input,pass);}
    Enrollment.check(TEST.equals(Enrollment.hash(store.getCertificate("vivy").getEncoded())));
    long version=Long.parseLong(args[1]);
    byte[] first=null;
    try(ServerSocket ss=new ServerSocket(Enrollment.PORT,1,InetAddress.getByName("127.0.0.1"))) {
      ss.setSoTimeout(180000);
      for(String mode:Arrays.copyOfRange(args,2,args.length)) {
        System.out.println("WAIT "+mode);
        try(Socket socket=ss.accept()) {
          socket.setSoTimeout(120000);
          DataInputStream in=new DataInputStream(socket.getInputStream());
          DataOutputStream out=new DataOutputStream(socket.getOutputStream());
          KeyPairGenerator g=KeyPairGenerator.getInstance("EC");g.initialize(256);
          KeyPair pair=g.generateKeyPair();
          byte[] hello=Enrollment.pack(Enrollment.nonce(),pair.getPublic().getEncoded());
          Enrollment.write(out,hello);
          byte[] req=Enrollment.read(in);
          System.out.println("CODE "+mode+" "+Enrollment.code(req));
          if(mode.equals("cancel")) {Enrollment.check(in.read()==-1);System.out.println("CANCEL no proof");continue;}
          byte[] proof=Enrollment.read(in);
          Enrollment.verify(Enrollment.certificate(Enrollment.unpack(req,5)[2]).getPublicKey(),req,proof);
          if(mode.equals("invalid")) {
            byte[] bad=proof.clone();bad[bad.length-1]^=1;
            try {Issuer.issue(req,bad,hello,version,store,pass,pair.getPrivate());throw new AssertionError();}
            catch(SecurityException|SignatureException expected) {System.out.println("INVALID proof rejected");}
            try {Issuer.issue(req,proof,hello,version+1,store,pass,pair.getPrivate());throw new AssertionError();}
            catch(SecurityException expected) {System.out.println("WRONG version rejected");}
            first=Issuer.issue(req,proof,hello,version,store,pass,pair.getPrivate());
            byte[] damaged=first.clone();damaged[damaged.length-1]^=1;
            Enrollment.write(out,damaged);
          } else if (mode.equals("replay")) {
            Enrollment.write(out,first);
          } else if (mode.equals("wrong")) {
            byte[] chain=Enrollment.unpack(first,3)[1];
            Enrollment.write(out,Enrollment.pack(req,chain,Enrollment.sign(pair.getPrivate(),Enrollment.pack(req,chain))));
          } else if (mode.equals("allow")) {
            Enrollment.write(out,Issuer.issue(req,proof,hello,version,store,pass,pair.getPrivate()));
          } else throw new AssertionError();
          System.out.println("SENT "+mode);
        }
      }
    }
  }
}
