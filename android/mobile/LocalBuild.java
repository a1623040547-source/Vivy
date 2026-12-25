package app.vivy.android;

import android.app.Activity;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import org.json.*;

final class LocalBuild {
  static final int REQUEST = 41;
  private final Main a;
  private File exchange;
  private int generation;
  private JSONObject draft;

  LocalBuild(Main host) {
    a = host;
  }

  static boolean supported() {
    return android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE) == 4096
        && Arrays.asList(android.os.Build.SUPPORTED_ABIS).contains("arm64-v8a");
  }

  enum Status {
    READY("ready", "Vivy’s built-in compiler is available."),
    SIGNING_MISMATCH(
        "signingMismatch",
        "The signing key does not match this installation. Your data is unchanged."),
    UNSUPPORTED(
        "unsupportedDevice", "The built-in compiler requires ARM64 and 4 KiB memory pages."),
    UNVERIFIED("unverifiedCompiler", "Android could not verify the local build environment.");
    final String code, detail;

    Status(String code, String detail) {
      this.code = code;
      this.detail = detail;
    }
  }

  static boolean available(Context c) {
    try {
      if (!supported()) return false;
      ActivityInfo info =
          c.getPackageManager().getActivityInfo(new ComponentName(c, CompileActivity.class), 0);
      return info.enabled
          && !info.exported
          && (c.getPackageName() + ":compiler").equals(info.processName);
    } catch (Exception e) {
      return false;
    }
  }

  static long nextCode(Context context) throws PackageManager.NameNotFoundException {
    PackageManager pm = context.getPackageManager();
    long current = pm.getPackageInfo(context.getPackageName(), 0).getLongVersionCode();
    return AppIdentity.nextCode(current);
  }

  Status status() {
    if (!supported()) return Status.UNSUPPORTED;
    if (!available(a)) return Status.UNVERIFIED;
    try {
      if (DeviceSigner.ownsInstall(a)) return Status.READY;
      return Status.SIGNING_MISMATCH;
    } catch (Exception e) {
      return Status.UNVERIFIED;
    }
  }

  private boolean zh() {
    return "zh".equals(a.getResources().getConfiguration().getLocales().get(0).getLanguage());
  }

  private boolean current() {
    return a.running && generation == a.generation && a.versions.draft == draft && !a.isDestroyed();
  }

  void clear() {
    if (exchange != null) exchange.delete();
    exchange = null;
    draft = null;
  }

  void start() {
    generation = a.generation;
    draft = a.versions.draft;
    a.valid = false;
    a.busy = true;
    launch();
  }

  private void decline() {
    if (current())
      a.builder.pause(zh() ? "已取消本机编译，草稿已保留。" : "Build cancelled. Your draft is saved.");
  }

  private void launch() {
    try {
      Distribution.checkTarget(a);
    } catch (Exception stale) {
      a.builder.pause(zh() ? "当前版本或签名已变化，请重新构建。"
          : "The installed version or signature changed. Start a fresh build.");
      return;
    }
    try {
      Status current = status();
      if (current != Status.READY) {
        if (zh() && current == Status.SIGNING_MISMATCH) a.builder.pause("当前应用签名不符，已保留原数据和草稿。");
        else if (zh()) a.builder.pause("本机编译环境已变化，草稿已保留。");
        else a.builder.pause(current.detail + " Draft saved.");
        return;
      }
      exchange = CompileActivity.createJob(a);
      JSONObject ticket = UpgradeJournal.issue(a, draft);
      JSONObject request = new JSONObject().put("source", draft).put("code", ticket.getLong("build"));
      Files.write(exchange.toPath(), request.toString().getBytes(StandardCharsets.UTF_8));
      TaskActivity.mark(a, "build");
      a.live.event("building", true);
      a.startActivityForResult(CompileActivity.request(a, exchange), REQUEST);
    } catch (Exception error) {
      a.builder.pause(
          zh() ? "无法打开当前应用的内置编译器，草稿已保留。" : "Could not open Vivy’s built-in compiler. Draft saved.");
    }
  }

  void result(int code, Intent response) {
    if (!current() || exchange == null) {
      clear();
      return;
    }
    if (code == Activity.RESULT_CANCELED) {
      decline();
      return;
    }
    if (code != Activity.RESULT_OK) {
      String detail = response == null ? null : response.getStringExtra("diagnostic");
      fail(detail == null ? "Build stopped. Check available storage." : detail);
      return;
    }
    final int expected = generation;
    final JSONObject source = draft;
    final File file = exchange;
    exchange = null;
    final long version = a.task.optJSONObject("transfer").optLong("build", -1);
    BuildTip.show(a, zh() ? "核验安装包" : "Checking package", AppIdentity.LABEL);
    a.io.execute(
        () -> {
          try {
            if (!available(a) || file.length() < 50000 || file.length() > 120000000)
              throw new IOException();
            Updates.verifyFile(
                a, file, new JSONObject().put("code", version).put("source", source));
            String digest = Updates.apkDigest(file);
            long toolBytes = MavenGraph.bytes(new File(a.getCacheDir(),"compiler"));
            long libraryBytes = MavenGraph.bytes(new File(a.getNoBackupFilesDir(),"maven-v1"));
            a.runOnUiThread(
                () -> {
                  if (!current() || generation != expected || source != draft) {
                    file.delete();
                    return;
                  }
                  try {
                    a.task.put("apkSha256", digest).put("apkBytes",file.length())
                        .put("compilerBytes",toolBytes).put("libraryBytes",libraryBytes);
                    AcceptanceLedger.built(a);
                  } catch (Exception error) {
                    file.delete();
                    fail("Could not save the acceptance contract.");
                    return;
                  }
                  BuildTip.hide(a);
                  a.builder.ready = file;
                  a.busy = false;
                  a.valid = true;
                  a.evidence =
                      "On-device native build "
                          + version
                          + " compiled. Source, package and signature verified. "
                          + "Installation and post-update checks pending.";
                  a.tasks.tested();
                });
          } catch (Exception error) {
            file.delete();
            a.runOnUiThread(
                () -> {
                  if (current() && generation == expected && source == draft)
                    fail(
                        "The compiled package did not match its source, signature or requested"
                            + " version.");
                });
          }
        });
  }

  private void fail(String diagnostic) {
    BuildTip.finish(a, zh() ? "编译失败" : "Build failed", AppIdentity.LABEL, false);
    a.clearCandidate();
    a.busy = false;
    a.evidence =
        "Local Android build failed. "
            + diagnostic.substring(0, Math.min(1600, diagnostic.length()));
    a.tasks.tested();
  }
}
