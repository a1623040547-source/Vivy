package app.vivy.android;

import java.io.File;
import org.json.*;

final class BuildClient {
  private final Main a;
  private int observedGeneration = -1;
  private boolean available;
  File ready;
  final LocalBuild device;

  BuildClient(Main host) {
    a = host;
    device = new LocalBuild(a);
  }

  static final class Capabilities {
    final LocalBuild.Status local;
    final String route, detail;
    final String host, target;
    final long targetCode, next;

    Capabilities(LocalBuild.Status status, Main a) {
      host = a.getPackageName();
      target = Pairing.target(a);
      long installed = 0, code = 0;
      try {
        code = LocalBuild.nextCode(a);
        installed = a.getPackageManager().getPackageInfo(target, 0).getLongVersionCode();
      } catch (android.content.pm.PackageManager.NameNotFoundException absent) {
        if (code == 0) status = LocalBuild.Status.UNVERIFIED;
      } catch (RuntimeException unavailable) {
        status = LocalBuild.Status.UNVERIFIED;
      }
      targetCode = installed;
      next = code;
      local = status;
      if (localReady()) {
        route = targetCode == 0 ? "localFork" : "localUpdate";
        detail = "Build " + target + " on this device. Open the installed app for verification"
            + " and the next build. Each app keeps its own data and credentials.";
      } else {
        route = "unavailable";
        detail = local.detail;
      }
    }

    boolean localReady() {
      return local == LocalBuild.Status.READY;
    }

    JSONObject json() throws JSONException {
      return new JSONObject()
          .put("route", route)
          .put("reason", local.code)
          .put("detail", detail)
          .put("compilerHost", host)
          .put("targetPackage", target)
          .put("targetInstalledBuild", targetCode)
          .put("nextBuild", next);
    }
  }

  Capabilities capabilities() {
    Capabilities result = new Capabilities(device.status(), a);
    observedGeneration = a.generation;
    available = result.localReady();
    return result;
  }

  boolean localReady() {
    return observedGeneration == a.generation ? available : capabilities().localReady();
  }

  void clear() {
    device.clear();
    if (ready != null) ready.delete();
    ready = null;
  }

  void check() {
    Capabilities result = capabilities();
    if (result.localReady()) {
      device.start();
      return;
    }
    a.valid = false;
    if (a.outcomes.chinese()) {
      if (result.local == LocalBuild.Status.PERSONAL_MISMATCH)
        a.evidence = "目标应用签名不匹配，无法覆盖安装。草稿已保留。";
      else if (result.local == LocalBuild.Status.UNSUPPORTED)
        a.evidence = "本机编译需要 ARM64 和 4 KiB 内存页。草稿已保留。";
      else a.evidence = "未能验证本机编译环境，草稿已保留。";
    } else a.evidence = result.detail + " Native draft retained. No installation occurred.";
    a.clearCandidate();
    a.tasks.tested();
  }

  void pause(String reason) {
    a.busy = false;
    a.generation++;
    if (a.task.optBoolean("distribute")) UpgradeJournal.blocked(a, reason);
    a.tasks.finishTask("Paused");
    a.clearCandidate();
    a.live.event("answer", reason);
  }
}
