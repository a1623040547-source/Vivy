package app.vivy.android;

import android.content.Context;
import app.vivy.components.ComponentCache;
import app.vivy.components.ComponentCache.Role;
import android.content.pm.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Resolve only Android-installed, pinned inputs. No provider code is loaded into the VM. */
final class ComponentInputs {
  private static final Set<String> verified = ConcurrentHashMap.newKeySet();
  final File bin;
  private final Context assets;

  private ComponentInputs(Context assets) {
    this.assets = assets;
    bin = new File(assets.getApplicationInfo().nativeLibraryDir);
  }

  File cache(Context host) {
    return new File(host.getCacheDir(), assets == host ? "compiler" : "compiler-" + assets.getPackageName());
  }

  boolean usesDevicePlatform() throws IOException {
    try (InputStream in = open("platform.id")) {
      byte[] id = new byte[AndroidPlatform.ID.length()];
      new DataInputStream(in).readFully(id);
      if (in.read() != -1 || !AndroidPlatform.ID.equals(new String(id, java.nio.charset.StandardCharsets.US_ASCII)))
        throw new IOException("Unsupported Android platform");
      return true;
    } catch (FileNotFoundException bundled) { return false; }
  }

  InputStream open(String name) throws IOException {
    return assets.getAssets().open(name);
  }

  private static String digest(File file) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
      byte[] buf = new byte[131072];
      for (int n; (n = in.read(buf)) != -1;) digest.update(buf, 0, n);
    }
    StringBuilder result = new StringBuilder();
    for (byte b : digest.digest()) result.append(String.format(Locale.ROOT, "%02x", b));
    return result.toString();
  }

  private static boolean accepted(PackageInfo info, File apk, ComponentPin pin, boolean installed) throws Exception {
    if (info == null || info.signingInfo == null || info.applicationInfo == null
        || info.applicationInfo.splitSourceDirs != null
        || (info.applicationInfo.flags & ApplicationInfo.FLAG_HAS_CODE) != 0) return false;
    Signature[] certs = info.signingInfo.getApkContentsSigners();
    if (certs == null || certs.length != 1) return false;
    byte[] hash = MessageDigest.getInstance("SHA-256").digest(certs[0].toByteArray());
    StringBuilder signer = new StringBuilder();
    for (byte b : hash) signer.append(String.format(Locale.ROOT, "%02x", b));
    String key = apk.getAbsolutePath() + ":" + pin.sha;
    boolean trusted = installed && verified.contains(key);
    if (!pin.matches(info.packageName, info.getLongVersionCode(), apk.length(), signer.toString(),
        trusted ? pin.sha : digest(apk))) return false;
    if (trusted) return true;
    try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(apk)) {
      if (pin.role == Role.BUILDER && (zip.getEntry("assets/kit.xz") == null
          || zip.getEntry("assets/kit.id") == null)) return false;
    }
    // Only immutable Android-installed paths may reuse a previous full digest check.
    if (installed) verified.add(key);
    return true;
  }

  static ComponentInputs builder(Context host) throws IOException {
    return resolve(host,Role.BUILDER,"libjrun.so");
  }

  static File runtime(Context host) throws IOException {
    return new File(resolve(host,Role.RUNTIME,"libvivycore.so").bin,"libvivycore.so");
  }

  private static ComponentInputs resolve(Context host, Role role, String executable) throws IOException {
    if (new File(host.getApplicationInfo().nativeLibraryDir, executable).canExecute())
      return new ComponentInputs(host);
    Properties manifest = new Properties();
    try (InputStream stream = host.getAssets().open("components.properties")) {
      manifest.load(stream);
    } catch (FileNotFoundException legacy) {
      return new ComponentInputs(host);
    }
    try {
      return select(host, role, executable, ComponentPin.approved(role, manifest));
    } catch (Missing unavailable) {
      if (Boolean.parseBoolean(manifest.getProperty("localTrial")))
        throw new IOException("Local component unavailable: " + role);
      throw unavailable;
    }
  }

  static final class Missing extends IOException {
    Missing(Role role) { super("Android component required: " + role); }
  }

  static void require(Context host, Role role) throws IOException {
    if (role == Role.BUILDER) builder(host); else runtime(host);
  }

  private static ComponentInputs select(Context host, Role role, String executable, ComponentPin[] pins)
      throws IOException {
    ComponentInputs embedded = new ComponentInputs(host);
    if (pins.length == 0) return embedded;
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) throw new IOException("Component verification needs a worker");
    PackageManager pm = host.getPackageManager();
    for (ComponentPin pin : pins) {
      if (pin.role != role) throw new IOException("Component role mismatch");
      try {
        PackageInfo info = pm.getPackageInfo(pin.name, PackageManager.GET_SIGNING_CERTIFICATES);
        ApplicationInfo app = info.applicationInfo;
        if (app == null || !app.enabled || !accepted(info,new File(app.sourceDir),pin,true)) continue;
        Context resources = host.createPackageContext(pin.name, 0);
        ApplicationInfo resolved = resources.getApplicationInfo();
        if (!app.sourceDir.equals(resolved.sourceDir)
            || !app.nativeLibraryDir.equals(resolved.nativeLibraryDir)) continue;
        ComponentInputs candidate = new ComponentInputs(resources);
        if (role == Role.BUILDER && !new File(candidate.bin,"libaapt2.so").canExecute()) continue;
        if (new File(candidate.bin, executable).canExecute()) return candidate;
      } catch (Exception unavailable) {
        // A removed or incompatible package does not invalidate the prior version.
      }
    }
    if (new File(embedded.bin,executable).canExecute()
        && (role != Role.BUILDER || new File(embedded.bin,"libaapt2.so").canExecute())) return embedded;
    throw new Missing(role);
  }

  static File stage(Context host, Role role) throws IOException {
    Properties manifest = new Properties();
    try (InputStream stream = host.getAssets().open("components.properties")) {
      manifest.load(stream);
    }
    if (Boolean.parseBoolean(manifest.getProperty("localTrial")))
      throw new IOException("No public distribution for local pins");
    ComponentPin pin = ComponentPin.approved(role, manifest)[0];
    PackageManager pm = host.getPackageManager();
    File root = host.getNoBackupFilesDir();
    synchronized (role) {
      try (RandomAccessFile file = new RandomAccessFile(new File(root,role.name()+".lock"),"rw");
           java.nio.channels.FileLock held = file.getChannel().lock()) {
        File apk = new ComponentCache(root).prepare(role,pin.revision,pin.bytes,pin.sha);
        PackageInfo info = pm.getPackageArchiveInfo(apk.getPath(),PackageManager.GET_SIGNING_CERTIFICATES);
        if (!accepted(info,apk,pin,false)) throw new IOException("Component identity mismatch");
        File dir = new File(host.getCacheDir(),"device-install");
        java.nio.file.Files.createDirectories(dir.toPath());
        File copy = File.createTempFile("provider-", ".apk", dir);
        try {
          java.nio.file.Files.copy(apk.toPath(),copy.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
          if (!pin.sha.equals(digest(copy))) throw new IOException("Changed provider copy");
          return copy;
        } catch (Exception error) {
          copy.delete();
          throw error;
        }
      } catch (IOException e) { throw e; }
      catch (Exception e) { throw new IOException("Component verification failed", e); }
    }
  }
}
