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
  private static final String KEY_FILE = "vivy-open-test.p12";
  private static final String KEY_PASSWORD = "vivy-open-test";
  private static final String KEY_ALIAS = "vivy";
  private static KeyStore identityStore;

  private DeviceSigner() {}

  private static synchronized KeyStore identity(Context context) throws Exception {
    if (!AppIdentity.member(context.getPackageName())) throw new SecurityException("Unknown build host");
    if (identityStore == null) {
      KeyStore store = KeyStore.getInstance("PKCS12");
      try (java.io.InputStream in = context.getAssets().open(KEY_FILE)) {
        store.load(in, KEY_PASSWORD.toCharArray());
      }
      PackageInfo host = context.getPackageManager().getPackageInfo(context.getPackageName(),
          PackageManager.GET_SIGNING_CERTIFICATES);
      if (!store.isKeyEntry(KEY_ALIAS)
          || !matches(context.getPackageName(), host, (X509Certificate) store.getCertificate(KEY_ALIAS)))
        throw new SecurityException("Bundled identity does not match the installed app");
      identityStore = store;
    }
    return identityStore;
  }

  static void copyIdentity(Context context, File assets) throws Exception {
    identity(context);
    try (java.io.InputStream in = context.getAssets().open(KEY_FILE)) {
      Files.copy(in, new File(assets, KEY_FILE).toPath());
    }
  }

  private static KeyStore vault() throws Exception {
    KeyStore store = KeyStore.getInstance(PROVIDER);
    store.load(null);
    return store;
  }

  private static PackageInfo installed(Context context) {
    try {
      return context
          .getPackageManager()
          .getPackageInfo(Pairing.target(context), PackageManager.GET_SIGNING_CERTIFICATES);
    } catch (PackageManager.NameNotFoundException missing) {
      return null;
    }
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
    return matches(Pairing.target(context), installed(context), certificate(context));
  }

  public static boolean owns(Context context, File apk) throws Exception {
    return owns(context, apk, Pairing.target(context), certificate(context));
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
    PackageInfo prior = installed(context);
    if (prior == null) throw new SecurityException("Missing installed host");
    signTarget(context, unsigned, output, Pairing.target(context), prior,
        identity(context), KEY_ALIAS, KEY_PASSWORD.toCharArray());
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
              <= prior.getLongVersionCode())
        throw new SecurityException("Build must advance the installed version");
    }

    X509Certificate cert = (X509Certificate) store.getCertificate(alias);
    if (prior != null && !matches(target, prior, cert))
      throw new SecurityException("The installed target belongs to a different signing key");
    PrivateKey key = (PrivateKey) store.getKey(alias, password);
    if (cert == null || key == null) throw new SecurityException("Signing key is unavailable");

    ApkSigner.SignerConfig signer =
        new ApkSigner.SignerConfig.Builder("vivy", key, Collections.singletonList(cert)).build();
    File pending =
        File.createTempFile("personal-", ".apk", output.getAbsoluteFile().getParentFile());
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
