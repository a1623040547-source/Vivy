package app.vivy.android;

import com.android.apksig.SigningCertificateLineage;
import java.io.*;
import java.security.*;
import java.security.cert.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;

/** Public transcript shared with the one-shot issuer. No provider credentials. */
public final class Enrollment {
  public static final int PORT=38741;
  public static final String PACKAGE="app.vivy.android.dev";
  public static void check(boolean ok) { if (!ok) throw new SecurityException("Invalid enrollment"); }
  public static byte[] read(DataInputStream in) throws IOException {
    int n=in.readInt();
    check(n>0 && n<=32768);
    byte[] bytes=new byte[n];
    in.readFully(bytes);
    return bytes;
  }
  public static void write(DataOutputStream out, byte[] bytes) throws IOException {
    out.writeInt(bytes.length);
    out.write(bytes);
    out.flush();
  }
  public static byte[] pack(byte[]... fields) throws IOException {
    ByteArrayOutputStream buf=new ByteArrayOutputStream();
    for (byte[] f:fields) write(new DataOutputStream(buf),f);
    return buf.toByteArray();
  }
  public static byte[][] unpack(byte[] input,int count) throws IOException {
    DataInputStream in=new DataInputStream(new ByteArrayInputStream(input));
    byte[][] fields=new byte[count][];
    for(int i=0;i<count;i++) fields[i]=read(in);
    check(in.read()==-1);
    return fields;
  }
  public static byte[] nonce() {
    byte[] n=new byte[32];
    new SecureRandom().nextBytes(n);
    return n;
  }
  public static byte[] sign(PrivateKey key,byte[] message) throws Exception {
    Signature s=Signature.getInstance("SHA256withECDSA");
    s.initSign(key);
    s.update(message);
    return s.sign();
  }
  public static void verify(PublicKey key,byte[] message,byte[] proof) throws Exception {
    Signature s=Signature.getInstance("SHA256withECDSA");
    s.initVerify(key);
    s.update(message);
    check(s.verify(proof));
  }
  public static String hash(byte[] data) throws Exception {
    StringBuilder out=new StringBuilder();
    for(byte b:MessageDigest.getInstance("SHA-256").digest(data))
      out.append(String.format(Locale.ROOT,"%02x",b));
    return out.toString();
  }
  public static String code(byte[] request) throws Exception {
    return hash(request).substring(0,20);
  }
  public static X509Certificate certificate(byte[] der) throws Exception {
    X509Certificate c=(X509Certificate)CertificateFactory.getInstance("X.509")
        .generateCertificate(new ByteArrayInputStream(der));
    check(Arrays.equals(c.getEncoded(),der));
    return c;
  }
  public static byte[] request(long base,byte[] issuer,byte[] device,byte[] hello) throws Exception {
    check(base>0 && base<2100000000L);
    return pack(("Vivy rotation 1\n"+PACKAGE+"\n"+base+"\n"+(base+1)).getBytes("UTF-8"),
        issuer,device,hello,nonce());
  }
  public static SigningCertificateLineage validate(byte[] grant,byte[] request) throws Exception {
    byte[][] fields=unpack(grant,3);
    check(Arrays.equals(fields[0],request));
    byte[][] req=unpack(request,5);
    byte[][] hello=unpack(req[3],2);
    PublicKey session=KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(hello[1]));
    verify(session,pack(request,fields[1]),fields[2]);
    SigningCertificateLineage chain=SigningCertificateLineage.readFromBytes(fields[1]);
    List<X509Certificate> certs=chain.getCertificatesInLineage();
    check(certs.size()==2 && Arrays.equals(certs.get(0).getEncoded(),req[1])
        && Arrays.equals(certs.get(1).getEncoded(),req[2]) && !certs.get(0).equals(certs.get(1)));
    SigningCertificateLineage.SignerCapabilities caps=chain.getSignerCapabilities(certs.get(0));
    check(caps.hasInstalledData() && !caps.hasRollback() && !caps.hasAuth()
        && !caps.hasSharedUid() && !caps.hasPermission());
    return chain;
  }
  private Enrollment() {}
}
