package app.vivy.android;

import java.io.File;
import org.json.*;

final class BuildClient {
  private final Main a;
  File ready;
  long unsignedBytes;
  final LocalBuild device;

  BuildClient(Main host) {
    a = host;
    device = new LocalBuild(a);
  }

  static final class Capabilities {
    final LocalBuild.Status local;
    final String route, detail;
    final String target;
    final long page = LocalBuild.pageSize();
    final String abi = android.os.Build.SUPPORTED_ABIS.length == 0 ? "unknown" : android.os.Build.SUPPORTED_ABIS[0];
    final int sdk = android.os.Build.VERSION.SDK_INT;
    final boolean is64 = android.os.Process.is64Bit();

    String report(boolean zh) {
      return "Build " + targetCode + " · API " + sdk + " · " + abi + (is64 ? " (64)" : " (32)")
          + " · " + page + " B · " + local.code + "\n" + local.describe(zh);
    }
    final long targetCode, next;

    Capabilities(LocalBuild.Status status, Main a) {
      target = a.getPackageName();
      targetCode = a.versions.code;
      long code = 0;
      try {
        ProductContract.verifyHost(target);
        code = AppIdentity.nextCode(targetCode);
      } catch (RuntimeException unavailable) {
        status = LocalBuild.Status.HOST;
      }
      next = code;
      local = status;
      if (localReady()) {
        route = "localUpdate";
        detail = "Update this installation after Android confirmation. Reopen it to run saved checks."
            + " New runtime permissions require separate authorization.";
      } else {
        route = LocalBuild.canCompile(status) ? "compileOnly" : "unavailable";
        detail = report(a.outcomes.chinese());
      }
    }

    boolean localReady() {
      return local == LocalBuild.Status.READY;
    }

    JSONObject json() throws JSONException {
      return new JSONObject()
          .put("route", route)
          .put("reason", local.code)
          .put("androidRelease",android.os.Build.VERSION.RELEASE).put("pageBytes", page).put("abi", abi).put("api", sdk).put("process64", is64)
          .put("diagnose", "/build status")
          .put("canCompile",LocalBuild.canCompile(local)).put("canSignUpdate",localReady())
          .put("currentPackage", target)
          .put("installedBuild", targetCode)
          .put("nextBuild", next);
    }
  }

  // Informational only. The compiler checks the payload, free space and signer
  // again for every job. Never cache a signer, key, or permission grant.
  private volatile LocalBuild.Status observed;
  void refresh() { observed = device.status(); }

  Capabilities capabilities() {
    LocalBuild.Status status = observed;
    return new Capabilities(status == null ? LocalBuild.Status.CHECKING : status, a);
  }

  boolean canCompile() {
    return LocalBuild.canCompile(capabilities().local);
  }

  void clear() {
    device.clear();
    if (ready != null) BuildArtifacts.releaseCandidate(a.getCacheDir(), ready);
    ready = null;
  }

  void check() {
    device.start();
  }

  void pause(String reason) {
    a.busy = false;
    a.generation++;
    if (a.task.optBoolean("distribute")) UpgradeJournal.blocked(a, reason);
    a.tasks.finishTask("Paused");
    a.clearCandidate();
    a.live.event("status", reason);
  }
}
