package app.vivy.android;

import android.app.Activity;
import android.content.*;
import android.content.pm.ServiceInfo;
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
  private boolean compileOnly;
  private JSONObject draft;

  LocalBuild(Main host) {
    a = host;
  }

  static long pageSize() {
    try { return android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE); }
    catch (RuntimeException unavailable) { return -1; }
  }

  static String deviceProblem() {
    return AppIdentity.deviceProblem(android.os.Process.is64Bit()
        && Arrays.asList(android.os.Build.SUPPORTED_ABIS).contains("arm64-v8a"), pageSize());
  }

  static boolean supported() { return deviceProblem().isEmpty(); }

  enum Status {
    CHECKING("checking","Checking local compiler","正在检查本机编译器"),
    READY("ready", "Preflight passed. Use /build export to compile and verify without installing.",
        "预检通过。发送 /build export 可实际编译并验签，不安装。"),
    SIGNING_MISMATCH("signingMismatch", "Signing identity differs or is absent. Check the installed build and signer. Do not uninstall.",
        "签名缺失或不匹配。核对安装版本和签名来源，请勿卸载或清除数据。"),
    KEYSTORE("keystoreUnavailable", "Unlock the device and retry /build status. If it persists, report this code. Do not clear data.",
        "无法访问本机密钥库。请解锁设备后重试 /build status，仍失败请反馈状态码，不要清除数据。"),
    ABI("unsupportedAbi", "This compiler needs a 64-bit ARM64 process. Use an ARM64 device.",
        "当前工具链需要 ARM64 的 64 位进程，请使用兼容设备。"),
    PAGE("unsupportedPageSize", "Compiler requires 4 or 16 KiB pages. Use a compatible device or wait for a compatible toolchain.",
        "当前工具链仅支持 4 或 16 KiB 内存页。请使用兼容设备或等待适配，不要修改系统设置。"),
    UNKNOWN_PAGE("pageSizeUnknown", "Cannot read memory page size. Restart and retry /build status.",
        "无法获取内存页大小。重启后请重试 /build status。"),
    NEEDS_PLATFORM("platformRequired","Use /build check to review the Android SDK license and prepare Android 36.",
        "发送 /build check 查看 Android SDK 许可并准备 Android 36。"),
    NEEDS_BUILDER("builderRequired","Start a build to prepare the compiler.", "开始构建时将准备编译器。"),
    COMPONENT("compilerComponentUnavailable", "Private compiler service unavailable. Check the installed build and use a complete same-signed update.",
        "编译组件未启用或隔离配置异常。请核对版本并使用完整同签更新包。"),
    PAYLOAD("compilerPayloadMissing", "Compiler payload missing or unreadable. Use a complete same-signed update.",
        "编译工具不完整或无法执行。请使用完整同签更新包，无需卸载。"),
    STORAGE("compilerStorageLow", "Free at least 450 MiB for initial compiler extraction and retry. Keep app data.",
        "首次解压编译工具需至少 450 MiB 可用空间。请释放空间后重试，不要清除应用数据。"),
    HOST("invalidBuildIdentity", "Check installed app ID and version. Do not uninstall.",
        "应用身份或版本号无效，请核对安装版本，不要卸载。");
    final String code, detail, chinese;
    Status(String code, String detail, String chinese) {
      this.code = code;
      this.detail = detail;
      this.chinese = chinese;
    }
    String describe(boolean zh) { return zh ? chinese : detail; }
  }

  static boolean available(Context c) {
    try {
      if (!supported()) return false;
      ServiceInfo info =
          c.getPackageManager().getServiceInfo(new ComponentName(c, CompileService.class), 0);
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

  static boolean canCompile(Status status) {
    return status == Status.READY
        || status == Status.SIGNING_MISMATCH || status == Status.KEYSTORE;
  }

  Status status() {
    switch (deviceProblem()) {
      case "unsupportedAbi": return Status.ABI;
      case "unsupportedPageSize": return Status.PAGE;
      case "pageSizeUnknown": return Status.UNKNOWN_PAGE;
      default: break;
    }
    if (!available(a)) return Status.COMPONENT;
    try {
      ComponentInputs inputs=ComponentInputs.builder(a);
      File bin = inputs.bin;
      for (String tool : new String[]{"libaapt2.so", "libjrun.so"}) {
        File file = new File(bin, tool);
        if (!file.isFile() || !file.canExecute()) return Status.PAYLOAD;
      }
      String id;
      try (DataInputStream in = new DataInputStream(inputs.open("kit.id"))) {
        byte[] bytes = new byte[64];
        in.readFully(bytes);
        id = new String(bytes, StandardCharsets.US_ASCII);
        if (!id.matches("[0-9a-f]{64}") || in.read()!=-1) return Status.PAYLOAD;
      }
      try (InputStream in = inputs.open("kit.xz")) {
        if (in.read()!=0xfd) return Status.PAYLOAD;
      }
      boolean external = inputs.usesDevicePlatform();
      if (external && new AndroidPlatform(a.getNoBackupFilesDir()).cached() == null) return Status.NEEDS_PLATFORM;
      File cache = new File(inputs.cache(a),"kit-"+id);
      if (a.getCacheDir().getUsableSpace()<450L*1024*1024 && !Engine.reusablePayload(cache,external)) return Status.STORAGE;
    } catch (ComponentInputs.Missing absent) { return Status.NEEDS_BUILDER; }
    catch (Exception error) { return Status.PAYLOAD; }
    try {
      return DeviceSigner.ownsInstall(a) ? Status.READY : Status.SIGNING_MISMATCH;

    } catch (SecurityException mismatch) {
      return Status.SIGNING_MISMATCH;
    } catch (Exception e) { return Status.KEYSTORE; }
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

  void rejoin() {
    if (draft!=a.versions.draft || exchange==null)throw new IllegalStateException();
    generation=a.generation;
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
    int owner = generation;
    JSONObject source = draft;
    boolean unsigned = a.task.optBoolean("compileOnly");
    boolean signingRequired = !unsigned && a.task.optBoolean("distribute");
    JSONObject review=a.task.optJSONObject("skillImport");
    TaskActivity.mark(a, "build");
    a.live.event("building", true);
    a.workspace.execute(() -> {
      File job = null;
      try {
        if (owner != a.generation) return;
        Status state = status();
        if (!canCompile(state) || (signingRequired && state != Status.READY)) {
          a.runOnUiThread(() -> {
            if (!current() || owner != generation) return;
            if (!BuildPreparation.request(a, state, this::launch, a.builder::pause))
              a.builder.pause(state.code + " · " + state.describe(zh()));
          });
          return;
        }
        boolean only = unsigned || state != Status.READY;
        long version = nextCode(a);
        if(signingRequired && a.versions.draft==source) {
          boolean indexed=false;
          try { indexed=LocalEditions.capture(a,source,review); }
          catch(Exception unavailable) { android.util.Log.w("Vivy","Local version could not be indexed"); }
          if(review!=null && !indexed){
            a.runOnUiThread(() -> {
              if(current() && owner==generation) a.builder.pause(zh() ?
                  "无法记录此更新的版本。已保留草稿，未安装。" :
                  "Could not record this update. Draft retained, not installed.");
            });
            return;
          }
        }
        String digest = only ? "" : UpgradeJournal.digest(source);
        job = CompileService.createJob(a);
        JSONObject request = new JSONObject().put("source",source).put("code",version).put("compileOnly",only);
        Files.write(job.toPath(), request.toString().getBytes(StandardCharsets.UTF_8));
        File prepared = job;
        a.runOnUiThread(() -> {
          if (!current() || generation != owner || source != draft) {
            a.workspace.execute(prepared::delete);
            return;
          }
          try {
            Distribution.checkTarget(a);
            compileOnly = only;
            if (!only) UpgradeJournal.issue(a,digest,version);
            exchange = prepared;
            a.buildTip.launch(CompileService.request(a,prepared),REQUEST);
            a.requests.holdCompilation();
          } catch (Exception stale) {
            a.workspace.execute(prepared::delete);
            a.builder.pause(zh() ? "编译器启动失败或版本已变化，草稿已保留。" : "Compiler launch failed or version changed. Draft saved.");
          }
        });
      } catch (Exception error) {
        if (job != null) job.delete();
        a.runOnUiThread(() -> {
          if (current() && generation == owner)
            a.builder.pause(zh() ? "无法准备编译输入，草稿已保留。" : "Could not prepare compiler input. Draft saved.");
        });
      }
    });
  }

  void result(int code, Intent response) {
    if(current())SessionLog.of(a).event("build",code==Activity.RESULT_OK?"ok":code==Activity.RESULT_CANCELED?"cancelled":"error","","",0,0,0,0);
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
      // A compile ticket reserves a version before the compiler starts. It
      // cannot be an installer receipt here. Only retire it on compiler error.
      if (detail != null && !compileOnly && a.task.has("deliveryRevision")) {
        if(response.getBooleanExtra("compilerTimeout",false)) {
          try { a.task.put("retryCompiler",true); } catch(org.json.JSONException ignored) {}
        }
        a.task.remove("transfer");
        a.task.remove("acceptance");
      }
      fail(detail == null ? "Build stopped. Check available storage." : detail);
      return;
    }
    long bytes = response == null ? 0 : response.getLongExtra("unsignedBytes",0);
    if (compileOnly) {
      if (bytes <= 0) { fail("Missing compile receipt"); return; }
      BuildTip.finish(a, zh() ? "编译通过，未签名" : "Compiled, unsigned", AppIdentity.LABEL, true);
      a.clearCandidate();
      a.busy = a.valid = false;
      a.evidence = "compiledUnsigned";
      a.builder.unsignedBytes = bytes;
      a.tasks.tested();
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
            if (!available(a) || file.length() < 50000 || file.length() > PersonalPackage.MAX_APK_BYTES)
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
