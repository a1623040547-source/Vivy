package app.vivy.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import com.android.apksig.ApkSigner;
import com.android.apksig.SigningCertificateLineage;
import com.android.apksig.ApkVerifier;
import com.android.apksig.apk.ApkUtils;
import com.android.apksig.util.DataSources;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import javax.security.auth.x500.X500Principal;

public final class DeviceSigner {

  private static final String PROVIDER = "AndroidKeyStore";
  private static final String KEY_ALIAS = "vivy.update.local";
  private static final String DEVICE="vivy.update.device";

  private DeviceSigner() {}

  private static File receipt(Context c) {
    return new File(c.getNoBackupFilesDir(),"update.lineage");
  }

  private static String alias(Context c) {
    return receipt(c).exists() ? DEVICE : KEY_ALIAS;
  }

  static boolean needsMigration(Context c) throws Exception {
    PackageInfo info=installed(c);
    return AppIdentity.VIVY.equals(info.packageName) && !receipt(c).exists()
        && !vault().containsAlias(KEY_ALIAS) && !info.signingInfo.hasMultipleSigners()
        && info.signingInfo.getSigningCertificateHistory().length==1;
  }

  static synchronized byte[] prepare(Context c,byte[] hello) throws Exception {
    Enrollment.check(needsMigration(c));
    PackageInfo info=installed(c);
    KeyPairGenerator generator=KeyPairGenerator.getInstance("EC",PROVIDER);
    generator.initialize(new KeyGenParameterSpec.Builder(DEVICE,KeyProperties.PURPOSE_SIGN)
        .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
        .setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA512).build());
    byte[] device=generator.generateKeyPair().getPublic().getEncoded();
    X509Certificate cert=(X509Certificate)vault().getCertificate(DEVICE);
    Enrollment.check(Arrays.equals(device,cert.getPublicKey().getEncoded()));
    return Enrollment.request(info.getLongVersionCode(),info.signingInfo.getApkContentsSigners()[0].toByteArray(),
        cert.getEncoded(),hello);
  }

  static synchronized byte[] proof(Context c,byte[] request) throws Exception {
    Enrollment.check(needsMigration(c));
    KeyStore ks=vault();
    PrivateKey key=(PrivateKey)ks.getKey(DEVICE,null);
    Enrollment.check(key!=null && key.getEncoded()==null &&
        Arrays.equals(ks.getCertificate(DEVICE).getEncoded(),Enrollment.unpack(request,5)[2]));
    return Enrollment.sign(key,request);
  }

  static synchronized void accept(Context c,byte[] request,byte[] grant) throws Exception {
    Enrollment.check(needsMigration(c));
    Enrollment.validate(grant,request);
    checkIdentity(c,grant,false);
    File tmp=File.createTempFile("grant",".tmp",c.getNoBackupFilesDir());
    try {
      Files.write(tmp.toPath(),grant);
      Files.move(tmp.toPath(),receipt(c).toPath(),StandardCopyOption.ATOMIC_MOVE);
    } finally { tmp.delete(); }
  }

  private static boolean history(PackageInfo info,byte[] issuer,byte[] device) {
    Signature[] h=info.signingInfo.getSigningCertificateHistory();
    return h!=null && h.length==2 && Arrays.equals(issuer,h[0].toByteArray())
        && Arrays.equals(device,h[1].toByteArray());
  }

  private static SigningCertificateLineage checkIdentity(Context c,byte[] grant,boolean allowInstalled) throws Exception {
    PackageInfo info=installed(c);
    byte[] request=Enrollment.unpack(grant,3)[0];
    SigningCertificateLineage chain=Enrollment.validate(grant,request);
    byte[][] fields=Enrollment.unpack(request,5);
    X509Certificate device=(X509Certificate)vault().getCertificate(DEVICE);
    Enrollment.check(AppIdentity.VIVY.equals(info.packageName) && device!=null &&
        Arrays.equals(fields[2],device.getEncoded()));
    if (allowInstalled && matches(AppIdentity.VIVY,info,device)) {
      Enrollment.check(history(info,fields[1],fields[2]));
    } else {
      long base=info.getLongVersionCode();
      Enrollment.check(matches(AppIdentity.VIVY,info,Enrollment.certificate(fields[1])) &&
          info.signingInfo.getSigningCertificateHistory().length==1 &&
          Arrays.equals(fields[0],Enrollment.unpack(Enrollment.request(base,fields[1],fields[2],fields[3]),5)[0]));
    }
    return chain;
  }

  private static SigningCertificateLineage chain(Context c) throws Exception {
    return receipt(c).exists() ? checkIdentity(c,Files.readAllBytes(receipt(c).toPath()),true) : null;
  }

  private static KeyStore identity(Context context) throws Exception {
    KeyStore store=vault();
    String name=alias(context);
    if (!AppIdentity.VIVY.equals(context.getPackageName()) || !store.isKeyEntry(name) ||
        (chain(context)==null && !matches(AppIdentity.VIVY,installed(context),
          (X509Certificate)store.getCertificate(name)))) throw new SecurityException("Local signing identity unavailable");
    return store;
  }

  private static KeyStore vault() throws Exception {
    KeyStore store = KeyStore.getInstance(PROVIDER);
    store.load(null);
    return store;
  }

  private static PackageInfo installed(Context context) throws PackageManager.NameNotFoundException {
    return context.getPackageManager()
        .getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
  }

  private static boolean matches(String target, PackageInfo info, X509Certificate certificate)
      throws Exception {
    if (certificate == null
        || info == null
        || !target.equals(info.packageName)
        || info.signingInfo == null) return false;
    Signature[] signers = info.signingInfo.getApkContentsSigners();
    return signers != null
        && signers.length == 1
        && Arrays.equals(signers[0].toByteArray(), certificate.getEncoded());
  }

  private static X509Certificate certificate(Context context) throws Exception {
    return (X509Certificate) identity(context).getCertificate(alias(context));
  }

  public static boolean ownsInstall(Context context) throws Exception {
    return certificate(context)!=null;
  }

  public static boolean owns(Context context, File apk) throws Exception {
    return owns(context, apk, AppIdentity.VIVY, certificate(context));
  }

  static boolean ownsProject(Context context, File apk, String id) throws Exception {
    return owns(context, apk, id, (X509Certificate) vault().getCertificate(projectAlias(id)));
  }

  private static String projectAlias(String id) throws Exception {
    if (!ProjectBuild.validId(id)) throw new SecurityException("Invalid project package");
    return "vivy.project." + EnvironmentStore.hash(id);
  }

  static String fingerprint(String id) throws Exception {
    java.security.cert.Certificate cert = vault().getCertificate(projectAlias(id));
    return cert == null ? "" : Gateway.hash(cert.getEncoded());
  }

  private static boolean owns(Context context, File apk, String target, X509Certificate cert)
      throws Exception {
    if (cert == null || !apk.isFile()) return false;
    PackageInfo info =
        context
            .getPackageManager()
            .getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
    if (!matches(target, info, cert)) return false;
    if (AppIdentity.VIVY.equals(target)) {
      SigningCertificateLineage approved=chain(context);
      if (approved!=null && (!history(info,approved.getCertificatesInLineage().get(0).getEncoded(),cert.getEncoded())
          || !Arrays.equals(approved.getBytes(),SigningCertificateLineage.readFromApkFile(apk).getBytes()))) return false;
    }
    ApkVerifier.Result result =
        new ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(28).build().verify();
    return result.isVerified()
        && result.getSignerCertificates().size() == 1
        && cert.equals(result.getSignerCertificates().get(0));
  }

  public static synchronized void sign(Context context, File unsigned, File output)
      throws Exception {
    signTarget(context, unsigned, output, AppIdentity.VIVY, installed(context),
        identity(context), alias(context), null);
  }

  static synchronized void signProject(Context context, File unsigned, File output, String id)
      throws Exception {
    String alias = projectAlias(id);
    KeyStore store = vault();
    if (!store.containsAlias(alias)) {
      KeyPairGenerator generator =
          KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER);
      generator.initialize(
          new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
              .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
              .setDigests(KeyProperties.DIGEST_SHA256)
              .setCertificateSubject(new X500Principal("CN=" + id))
              .setCertificateNotAfter(new Date(4102444800000L))
              .build());
      generator.generateKeyPair();
    }
    signTarget(context, unsigned, output, id, null, store, alias, null);
  }

  private static void signTarget(
      Context context, File unsigned, File output, String target, PackageInfo prior,
      KeyStore store, String alias, char[] password) throws Exception {
    if (unsigned.getCanonicalFile().equals(output.getCanonicalFile()))
      throw new IllegalArgumentException("Use a separate signed output file");

    try (RandomAccessFile input = new RandomAccessFile(unsigned, "r")) {
      ByteBuffer manifest = ApkUtils.getAndroidManifest(DataSources.asDataSource(input));
      if (!target.equals(ApkUtils.getPackageNameFromBinaryAndroidManifest(manifest.duplicate())))
        throw new SecurityException("Package ID does not match the signing target");
      if (prior != null
          && ApkUtils.getLongVersionCodeFromBinaryAndroidManifest(manifest.duplicate())
              != AppIdentity.nextCode(prior.getLongVersionCode()))
        throw new SecurityException("Invalid update version");
    }

    X509Certificate cert = (X509Certificate) store.getCertificate(alias);
    SigningCertificateLineage approved=prior==null ? null : chain(context);
    if (prior != null && approved==null && !matches(target, prior, cert))
      throw new SecurityException("Vivy's installed signing key does not match");
    PrivateKey key = (PrivateKey) store.getKey(alias, password);
    if (cert == null || key == null) throw new SecurityException("Signing key is unavailable");

    ApkSigner.SignerConfig signer =
        new ApkSigner.SignerConfig.Builder("vivy", key, Collections.singletonList(cert)).build();
    File pending =
        File.createTempFile("signed-", ".apk", output.getAbsoluteFile().getParentFile());
    try {
      ApkSigner.Builder builder=new ApkSigner.Builder(Collections.singletonList(signer))
          .setInputApk(unsigned)
          .setOutputApk(pending)
          .setMinSdkVersion(28)
          .setV1SigningEnabled(false)
          .setV2SigningEnabled(approved==null)
          .setV3SigningEnabled(true)
          .setV4SigningEnabled(false)
          .setLibraryPageAlignmentBytes(16384);
      if (approved!=null) builder.setMinSdkVersionForRotation(28).setSigningCertificateLineage(approved);
      builder.build().sign();
      if (!owns(context, pending, target, cert))
        throw new SecurityException("APK verification failed");
      Files.move(
          pending.toPath(),
          output.toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(pending.toPath());
    }
  }
}
