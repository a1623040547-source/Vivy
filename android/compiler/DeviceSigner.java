package app.vivy.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import com.android.apksig.ApkSigner;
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
  private static final String LEGACY_CERT =
      "7e609c68478f6e27d553a192efddabf6f700274520211d06935a36fa4f86e005";

  private DeviceSigner() {}

  private static KeyStore identity(Context context) throws Exception {
    KeyStore store = vault();
    if (!AppIdentity.VIVY.equals(context.getPackageName()) || !store.isKeyEntry(KEY_ALIAS)
        || !matches(AppIdentity.VIVY, installed(context), (X509Certificate) store.getCertificate(KEY_ALIAS)))
      throw new SecurityException("Local signing identity unavailable");
    return store;
  }

  static boolean needsMigration(Context context) throws Exception {
    Signature[] signers = installed(context).signingInfo.getApkContentsSigners();
    return AppIdentity.VIVY.equals(context.getPackageName()) && signers.length == 1
        && LEGACY_CERT.equals(Gateway.hash(signers[0].toByteArray()))
        && !vault().containsAlias(KEY_ALIAS);
  }

  // Only accept a user-selected, verified legacy development build. No network or export.
  static synchronized void migrate(Context context, File apk) throws Exception {
    if (!needsMigration(context)) throw new SecurityException();
    X509Certificate cert = (X509Certificate) java.security.cert.CertificateFactory.getInstance("X.509")
        .generateCertificate(new java.io.ByteArrayInputStream(
            installed(context).signingInfo.getApkContentsSigners()[0].toByteArray()));
    if (!owns(context, apk, AppIdentity.VIVY, cert)) throw new SecurityException();
    KeyStore legacy = KeyStore.getInstance("PKCS12");
    char[] password = "vivy-open-test".toCharArray();
    try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(apk)) {
      java.util.zip.ZipEntry entry = zip.getEntry("assets/vivy-open-test.p12");
      if (entry == null || entry.getSize() < 1 || entry.getSize() > 16384)
        throw new SecurityException();
      try (java.io.InputStream in = zip.getInputStream(entry)) {
        legacy.load(in, password);
      }
    }
    if (legacy.size() != 1 || !cert.equals(legacy.getCertificate("vivy")))
      throw new SecurityException();
    KeyStore.PrivateKeyEntry key = (KeyStore.PrivateKeyEntry)
        legacy.getEntry("vivy", new KeyStore.PasswordProtection(password));
    KeyStore store = vault();
    store.setEntry(KEY_ALIAS, key, new android.security.keystore.KeyProtection.Builder(
        KeyProperties.PURPOSE_SIGN).setDigests(KeyProperties.DIGEST_SHA256).build());
    try {
      java.security.Signature proof = java.security.Signature.getInstance("SHA256withECDSA");
      proof.initSign((PrivateKey) identity(context).getKey(KEY_ALIAS, null));
      proof.update(cert.getEncoded());
      byte[] signed = proof.sign();
      proof.initVerify(cert);
      proof.update(cert.getEncoded());
      if (!proof.verify(signed)) throw new SecurityException();
    } catch (Exception failure) {
      store.deleteEntry(KEY_ALIAS);
      throw failure;
    }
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
    return (X509Certificate) identity(context).getCertificate(KEY_ALIAS);
  }

  public static boolean ownsInstall(Context context) throws Exception {
    return matches(AppIdentity.VIVY, installed(context), certificate(context));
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
    ApkVerifier.Result result =
        new ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(28).build().verify();
    return result.isVerified()
        && result.getSignerCertificates().size() == 1
        && cert.equals(result.getSignerCertificates().get(0));
  }

  public static synchronized void sign(Context context, File unsigned, File output)
      throws Exception {
    signTarget(context, unsigned, output, AppIdentity.VIVY, installed(context),
        identity(context), KEY_ALIAS, null);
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
    if (prior != null && !matches(target, prior, cert))
      throw new SecurityException("Vivy's installed signing key does not match");
    PrivateKey key = (PrivateKey) store.getKey(alias, password);
    if (cert == null || key == null) throw new SecurityException("Signing key is unavailable");

    ApkSigner.SignerConfig signer =
        new ApkSigner.SignerConfig.Builder("vivy", key, Collections.singletonList(cert)).build();
    File pending =
        File.createTempFile("signed-", ".apk", output.getAbsoluteFile().getParentFile());
    try {
      new ApkSigner.Builder(Collections.singletonList(signer))
          .setInputApk(unsigned)
          .setOutputApk(pending)
          .setMinSdkVersion(28)
          .setV1SigningEnabled(false)
          .setV2SigningEnabled(true)
          .setV3SigningEnabled(true)
          .setV4SigningEnabled(false)
          .setLibraryPageAlignmentBytes(16384)
          .build()
          .sign();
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
