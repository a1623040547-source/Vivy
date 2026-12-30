package app.vivy.android;

import android.content.Context;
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

  String identity() { return assets.getApplicationInfo().sourceDir; }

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

  static ComponentInputs builder(Context host) {
    return resolve(host, "builder", "libjrun.so");
  }

  static File runtime(Context host) {
    return new File(resolve(host, "runtime", "libvivycore.so").bin, "libvivycore.so");
  }

  private static ComponentInputs resolve(Context host, String role, String executable) {
    ComponentInputs embedded = new ComponentInputs(host);
    if (new File(embedded.bin, executable).isFile()) return embedded;
    Properties pins = new Properties();
    try (InputStream spec = host.getAssets().open("components.properties")) {
      pins.load(spec);
      PackageManager pm = host.getPackageManager();
      for (String revision : pins.getProperty(role, "").split(",")) {
        if (!revision.matches("[1-9][0-9]{0,8}")) continue;
        String name = "app.vivy.components." + role + ".v" + revision;
        String pin = pins.getProperty(name, "");
        if (!pin.matches("[a-f0-9]{64}")) continue;
        try {
          PackageInfo info = pm.getPackageInfo(name, 0);
          ApplicationInfo app = info.applicationInfo;
          if (!app.enabled || info.getLongVersionCode() != Long.parseLong(revision)
              || app.splitSourceDirs != null || (app.flags & ApplicationInfo.FLAG_HAS_CODE) != 0) continue;
          String key = app.sourceDir + ":" + pin;
          if (!verified.contains(key)) {
            if (!pin.equals(digest(new File(app.sourceDir)))) continue;
            if (role.equals("builder")) {
              try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(app.sourceDir)) {
                if (zip.getEntry("assets/kit.xz") == null || zip.getEntry("assets/kit.id") == null) continue;
              }
            }
            verified.add(key);
          }
          Context resources = host.createPackageContext(name, 0);
          ApplicationInfo resolved = resources.getApplicationInfo();
          if (!app.sourceDir.equals(resolved.sourceDir)
              || !app.nativeLibraryDir.equals(resolved.nativeLibraryDir)) continue;
          ComponentInputs candidate = new ComponentInputs(resources);
          if (role.equals("builder") && !new File(candidate.bin,"libaapt2.so").canExecute()) continue;
          if (new File(candidate.bin, executable).canExecute()) return candidate;
        } catch (Exception unavailable) {
          // The pinned prior revision remains eligible when a candidate disappears.
        }
      }
    } catch (IOException absent) {
      // The caller reports a missing payload through its normal availability check.
    }
    return embedded;
  }
}
