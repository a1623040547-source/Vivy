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
import com.sun.net.httpserver.*;
import javax.net.ssl.*;
import java.util.concurrent.*;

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
    SignerCapabilities minimal=new SignerCapabilities.Builder().setInstalledData(true).setSharedUid(false)
        .setAuth(false).setRollback(false).setPermission(false).build();
    byte[] chain=new SigningCertificateLineage.Builder(origin,device).setMinSdkVersion(28)
        .setOriginalCapabilities(minimal).setNewCapabilities(minimal).build().getBytes();
    byte[] grant=Enrollment.pack(request,chain,Enrollment.sign(session,Enrollment.pack(request,chain)));
    Enrollment.validate(grant,request);
    return grant;
  }

  interface Review {
    void show(long version,String fingerprint,String code);
    boolean approve(String code);
  }

  static void serve(SSLContext tls,KeyStore store,char[] pass,long version,Review owner) throws Exception {
    KeyPairGenerator g=KeyPairGenerator.getInstance("EC");
    g.initialize(256);
    KeyPair pair=g.generateKeyPair();
    byte[] hello=Enrollment.pack(Enrollment.nonce(),pair.getPublic().getEncoded());
    HttpsServer server=HttpsServer.create(new InetSocketAddress("127.0.0.1",Enrollment.PORT),1);
    server.setHttpsConfigurator(new HttpsConfigurator(tls));
    CountDownLatch done=new CountDownLatch(1);
    long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(3);
    server.createContext("/",new HttpHandler(){
      byte[] request;
      boolean started,closed;
      public synchronized void handle(HttpExchange x) throws IOException {
        try {
          Enrollment.check(!closed && System.nanoTime()<deadline && "POST".equals(x.getRequestMethod())
              && "application/octet-stream".equals(x.getRequestHeaders().getFirst("Content-Type")));
          byte[] body=x.getRequestBody().readNBytes(32769);
          Enrollment.check(body.length<=32768);
          byte[] result;
          switch(x.getRequestURI().toString()) {
            case "/challenge":
              Enrollment.check(!started && body.length==0);
              started=true;
              result=hello;
              break;
            case "/review":
              Enrollment.check(started && request==null);
              byte[][] fields=Enrollment.unpack(body,5);
              Enrollment.check(Arrays.equals(hello,fields[3]) && Arrays.equals(fields[1],store.getCertificate("vivy").getEncoded()));
              request=body;
              owner.show(version,Enrollment.hash(fields[2]),Enrollment.code(request));
              result=hello;
              break;
            case "/approve":
              closed=true;
              byte[][] data=Enrollment.unpack(body,2);
              Enrollment.check(request!=null && Arrays.equals(data[0],request));
              Enrollment.verify(Enrollment.certificate(Enrollment.unpack(request,5)[2]).getPublicKey(),request,data[1]);
              Enrollment.check(owner.approve(Enrollment.code(request)) && System.nanoTime()<deadline);
              result=issue(request,data[1],hello,version,store,pass,pair.getPrivate());
              break;
            default:throw new SecurityException();
          }
          byte[] reply=Enrollment.pack(result);
          x.getResponseHeaders().set("Cache-Control","no-store");
          x.sendResponseHeaders(200,reply.length);
          x.getResponseBody().write(reply);
        } catch(Exception invalid) {
          closed=true;
          x.sendResponseHeaders(403,-1);
        } finally {
          x.close();
          if(closed)done.countDown();
        }
      }
    });
    server.start();
    try {done.await(180,TimeUnit.SECONDS);}
    finally {server.stop(1);}
  }

  static KeyStore load(String file,char[] pass) throws Exception {
    KeyStore store=KeyStore.getInstance("PKCS12");
    try(InputStream in=Files.newInputStream(Paths.get(file))){store.load(in,pass);}
    return store;
  }

  static SSLContext context(KeyStore transport,char[] password) throws Exception {
    KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    km.init(transport,password);
    SSLContext tls=SSLContext.getInstance("TLS");
    tls.init(km.getKeyManagers(),null,null);
    return tls;
  }

  public static void main(String[] args) throws Exception {
    Console c=System.console();
    if(args.length!=3 || c==null)throw new IllegalArgumentException("Issuer <issuer.p12> <installed version> <tls.p12>");
    char[] pass=c.readPassword("Issuer store password: ");
    char[] transport=c.readPassword("Separate HTTPS store password: ");
    try {
      KeyStore ks=load(args[0],pass),tls=load(args[2],transport);
      Enrollment.check(tls.size()==1 && !tls.getCertificate(tls.aliases().nextElement()).getPublicKey().equals(ks.getCertificate("vivy").getPublicKey()));
      serve(context(tls,transport),ks,pass,Long.parseLong(args[1]),new Review(){
        public void show(long version,String fingerprint,String code) {
          c.printf("Vivy %d -> %d%nDevice certificate %s%nPhone code %s%n",version,version+1,fingerprint,code);
        }
        public boolean approve(String code) {
          return ("APPROVE "+code).equals(c.readLine("Verify owner, release and both screens independently. Type APPROVE and the phone code: "));
        }
      });
    } finally {Arrays.fill(pass,'\0');Arrays.fill(transport,'\0');}
  }
}
