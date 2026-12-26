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

/** Loopback HTTPS endpoint for one pre-enrolled owner. Never accept a first caller as the owner. */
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

  private record Challenge(KeyPair key,long created) {}

  interface Owner {
    boolean authenticated(byte[] credential) throws Exception;
  }

  /** The ledger belongs to this owner, not the app version. Never clear it on restart. */
  static HttpsServer serve(SSLContext tls,KeyStore store,char[] pass,long version,
                           Owner owner,Path ledger,int port) throws Exception {
    KeyPairGenerator g=KeyPairGenerator.getInstance("EC");
    g.initialize(256);
    HttpsServer server=HttpsServer.create(new InetSocketAddress("127.0.0.1",port),4);
    server.setHttpsConfigurator(new HttpsConfigurator(tls));
    server.createContext("/",new HttpHandler(){
      final java.util.LinkedHashMap<String,Challenge> challenges=new java.util.LinkedHashMap<>();
      long interval=System.nanoTime();
      int attempts;

      private byte[] challenge() throws Exception {
        if(challenges.size()>=32)challenges.remove(challenges.keySet().iterator().next());
        KeyPair pair=g.generateKeyPair();
        byte[] hello=Enrollment.pack(Enrollment.nonce(),pair.getPublic().getEncoded());
        challenges.put(Enrollment.hash(hello),new Challenge(pair,System.nanoTime()));
        return hello;
      }

      private byte[] authorize(byte[] body) throws Exception {
        byte[][] data=Enrollment.unpack(body,3);
        try {
          byte[][] req=Enrollment.unpack(data[0],5);
          Challenge challenge=challenges.remove(Enrollment.hash(req[3]));
          Enrollment.check(challenge!=null && System.nanoTime()-challenge.created()<TimeUnit.MINUTES.toNanos(2));
          KeyPair pair=challenge.key();
          Enrollment.check(req[4].length==32 && Arrays.equals(req[0],
              Enrollment.unpack(Enrollment.request(version,req[1],req[2],req[3]),5)[0])
              && Arrays.equals(store.getCertificate("vivy").getEncoded(),req[1]));
          Enrollment.verify(Enrollment.certificate(req[2]).getPublicKey(),data[0],data[1]);
          if(System.nanoTime()-interval>TimeUnit.MINUTES.toNanos(1)){interval=System.nanoTime();attempts=0;}
          Enrollment.check(++attempts<=5 && owner.authenticated(data[2]));
          byte[] binding=Enrollment.pack(req[0],req[1],req[2]);
          // A lost HTTP response can only be recovered by the same proven key and owner.
          if(Files.exists(ledger)){
            byte[][] record=Enrollment.unpack(Files.readAllBytes(ledger),2);
            Enrollment.check(Arrays.equals(binding,record[0]));
            byte[] chain=record[1];
            return Enrollment.pack(data[0],chain,Enrollment.sign(pair.getPrivate(),Enrollment.pack(data[0],chain)));
          }
          byte[] grant=issue(data[0],data[1],req[3],version,store,pass,pair.getPrivate());
          byte[] chain=Enrollment.unpack(grant,3)[1];
          try(java.nio.channels.FileChannel out=java.nio.channels.FileChannel.open(ledger,
              StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
            java.nio.ByteBuffer buffer=java.nio.ByteBuffer.wrap(Enrollment.pack(binding,chain));
            while(buffer.hasRemaining())out.write(buffer);
            out.force(true);
          }
          return grant;
        } finally {Arrays.fill(data[2],(byte)0);}
      }

      public synchronized void handle(HttpExchange x) throws IOException {
        byte[] body=null;
        try {
          Enrollment.check("POST".equals(x.getRequestMethod())
              && "application/octet-stream".equals(x.getRequestHeaders().getFirst("Content-Type")));
          body=x.getRequestBody().readNBytes(32769);
          Enrollment.check(body.length<=32768);
          byte[] result;
          switch(x.getRequestURI().toString()){
            case "/challenge": Enrollment.check(body.length==0);result=challenge();break;
            case "/approve": result=authorize(body);break;
            default:throw new SecurityException();
          }
          byte[] reply=Enrollment.pack(result);
          x.getResponseHeaders().set("Cache-Control","no-store");
          x.sendResponseHeaders(200,reply.length);
          x.getResponseBody().write(reply);
        } catch(Exception invalid) {
          x.sendResponseHeaders(403,-1);
        } finally {
          if(body!=null)Arrays.fill(body,(byte)0);
          x.close();
        }
      }
    });
    server.start();
    return server;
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

}
