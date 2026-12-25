package app.vivy.android;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import java.io.*;
import java.lang.ref.WeakReference;
import java.util.zip.*;
import org.json.*;

public class Updates extends BroadcastReceiver {
  private static volatile WeakReference<Main> foreground = new WeakReference<>(null);
  private static volatile int writing = -1;
  private static int approvalSession = -1;
  private static Intent approval;

  static void watch(Main a) {
    foreground = new WeakReference<>(a);
    UpgradeJournal.refresh(a);
    if (a.live != null) a.live.refreshInstallations();
    showApproval(a);
  }

  static void peerReported(String thread) {
    Main a = foreground.get();
    if (a != null) a.runOnUiThread(() -> {
      if (foreground.get() != a || a.isDestroyed() || a.live == null) return;
      if (thread.equals(a.thread)) a.live.refreshInstallations();
      a.sessions.changed();
    });
  }

  static void unwatch(Main a) {
    if (foreground.get() == a) foreground.clear();
  }

  private static void complete(Context context, int session, String state) {
    complete(context, session, state, "");
  }

  private static void complete(Context context, int session, String state, String detail) {
    if (approvalSession == session) {
      approval = null;
      approvalSession = -1;
    }
    if (!UpgradeJournal.status(context, session, state, detail)) return;
    Main a = foreground.get();
    if (a != null) {
      UpgradeJournal.refresh(a);
      if (a.live != null) a.live.refreshInstallations();
    }
  }

  static String certificate(PackageInfo info) throws Exception {
    if (info == null || info.signingInfo == null) throw new SecurityException();
    Signature[] signers = info.signingInfo.getApkContentsSigners();
    if (signers.length != 1) throw new SecurityException();
    return Gateway.hash(signers[0].toByteArray());
  }

  static boolean personalInstalled(Context context, JSONObject handoff) {
    return handoff.optBoolean("fork") && matchesInstalled(context, handoff);
  }

  static boolean matchesInstalled(Context context, JSONObject handoff) {
    try {
      String target = Pairing.target(context);
      if (!target.equals(handoff.optString("target", target))) return false;
      PackageInfo info =
          context
              .getPackageManager()
              .getPackageInfo(target, PackageManager.GET_SIGNING_CERTIFICATES);
      if (info.getLongVersionCode() != handoff.getLong("version")
          || !certificate(info).equals(handoff.getString("signer"))) return false;
      String recipe = handoff.getJSONObject("task").optString("recipeHash");
      if (!recipe.isEmpty())
        AcceptanceHandoff.checkPackage(new File(info.applicationInfo.sourceDir), recipe);
      return true;
    } catch (Exception unavailable) {
      return false;
    }
  }

  static void installed(Main a, JSONObject handoff, boolean zh) {
    String label = handoff.optString("label", Pairing.label(a));
    BuildTip.action(
        a,
        zh ? "已安装 " + label : label + " installed",
        zh ? "打开新版运行验收" : "Open to run checks",
        zh ? "打开" : "Open",
        () -> {
          try {
            String target = Pairing.target(a);
            Intent launch = a.getPackageManager().getLaunchIntentForPackage(target);
            if (launch == null || !personalInstalled(a, handoff)) throw new SecurityException();
            a.startActivity(launch);
          } catch (RuntimeException unavailable) {
            a.message(zh ? "无法打开此版本。" : "This build is no longer available.");
          }
        });
  }

  static void progress(Main a, boolean permission) {
    boolean zh = a.outcomes.chinese();
    BuildTip.show(
        a,
        permission ? (zh ? "等待系统授权" : "Waiting for Android")
            : (zh ? "正在安装" : "Installing"),
        Pairing.label(a));
  }

  static void stopped(Main a) {
    boolean zh = a.outcomes.chinese();
    BuildTip.finish(a, zh ? "安装未完成" : "Installation stopped",
        zh ? "已保留草稿" : "Draft saved", false);
  }

  static String apkDigest(File file) throws Exception {
    try (InputStream in = new FileInputStream(file)) {
      return transfer(in, null);
    }
  }

  private static String transfer(InputStream in, OutputStream out) throws Exception {
    java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
    byte[] buffer = new byte[65536];
    int n;
    while ((n = in.read(buffer)) != -1) {
      digest.update(buffer, 0, n);
      if (out != null) out.write(buffer, 0, n);
    }
    StringBuilder hex = new StringBuilder();
    for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.US, "%02x", b));
    return hex.toString();
  }

  static void verifyFile(Context ctx, File apk, JSONObject request) throws Exception {
    PackageInfo candidate =
        ctx.getPackageManager()
            .getPackageArchiveInfo(apk.toString(), PackageManager.GET_SIGNING_CERTIFICATES);
    if (candidate == null
        || !Pairing.target(ctx).equals(candidate.packageName)
        || !LocalBuild.available(ctx)
        || !DeviceSigner.owns(ctx, apk)
        || candidate.signingInfo == null
        || candidate.signingInfo.getApkContentsSigners().length != 1
        || candidate.getLongVersionCode() != request.getLong("code")
        || candidate.getLongVersionCode() != LocalBuild.nextCode(ctx))
      throw new SecurityException();
    ProductContract.verifyHost(ctx.getPackageName(), candidate.packageName, Pairing.label(ctx));
    try (ZipFile zip = new ZipFile(apk)) {
      ProductContract.verifyPayload(zip);
      ZipEntry entry = zip.getEntry("assets/source.json");
      if (entry == null || entry.getSize() > 2000000) throw new SecurityException();
      BufferedReader reader =
          new BufferedReader(new InputStreamReader(zip.getInputStream(entry), "UTF-8"));
      JSONObject actual = new JSONObject(reader.readLine()),
          expected = request.getJSONObject("source");
      if (actual.length() != expected.length()) throw new SecurityException();
      for (java.util.Iterator<String> it = expected.keys(); it.hasNext(); ) {
        String key = it.next();
        if (!expected.getString(key).equals(actual.getString(key))) throw new SecurityException();
      }
    }
  }

  static void install(Main a, File file) throws Exception {
    try {
      Distribution.checkTarget(a);
      startInstall(a, file);
    } catch (Exception problem) {
      UpgradeJournal.blocked(a, problem instanceof SecurityException
          ? "Installation target changed or package verification failed."
          : "Android could not start the installation.");
      throw problem;
    }
  }

  private static void startInstall(Main a, File file) throws Exception {
    if (!a.getPackageManager().canRequestPackageInstalls()) {
      UpgradeJournal.prepare(a, -1);
      a.pending = file;
      try {
        progress(a, true);
        a.startActivityForResult(
            new Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + a.getPackageName())),
            20);
      } catch (Exception error) {
        a.pending = null;
        UpgradeJournal.status(a, -1, "failed");
        stopped(a);
        throw error;
      }
      return;
    }
    Context context = a.getApplicationContext();
    PackageInstaller p = context.getPackageManager().getPackageInstaller();
    PackageInstaller.SessionParams params =
        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
    params.setAppPackageName(Pairing.target(a));
    params.setSize(file.length());
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
      params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
    int id = p.createSession(params);
    try {
      // The system callback can outlive the activity. Freeze the task before handing off the APK.
      UpgradeJournal.prepare(a, id);
      progress(a, false);
      writing = id;
      a.builder.ready = null;
      a.clearCandidate();
      a.busy = true;
      String expected = a.task.getString("apkSha256");
      new Thread(() -> submit(context, p, id, file, expected), "Vivy-install").start();
    } catch (Exception error) {
      writing = -1;
      UpgradeJournal.status(a, id, "failed");
      abandon(p, id);
      stopped(a);
      throw error;
    }
  }

  static boolean inProgress(Context c, int id, boolean awaitingLaunch) {
    if (id < 0) return false;
    if (writing == id) return true;
    PackageInstaller p = c.getPackageManager().getPackageInstaller();
    PackageInstaller.SessionInfo info = p.getSessionInfo(id);
    if (info == null) return false;
    // After process death we cannot resume a half-written APK or replay a lost system intent.
    if (info.isSealed() && (!awaitingLaunch || id == approvalSession && approval != null))
      return true;
    abandon(p, id);
    return false;
  }

  private static void abandon(PackageInstaller p, int id) {
    try {
      p.abandonSession(id);
    } catch (RuntimeException alreadyClosed) {}
  }

  private static void submit(Context context, PackageInstaller p, int id, File file, String expected) {
    try (PackageInstaller.Session s = p.openSession(id)) {
      try (InputStream in = new FileInputStream(file);
          OutputStream out = s.openWrite("base.apk", 0, file.length())) {
        if (!expected.equals(transfer(in, out))) throw new SecurityException("APK changed");
        s.fsync(out);
      }
      Intent i = new Intent(context, Updates.class).putExtra("vivySession", id);
      s.commit(
          PendingIntent.getBroadcast(
                  context, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE)
              .getIntentSender());
    } catch (Exception error) {
      abandon(p, id);
      new Handler(Looper.getMainLooper()).post(() -> complete(context, id, "failed",
          "Could not submit the APK to Android."));
    } finally {
      if (writing == id) writing = -1;
      file.delete();
    }
  }

  private static void showApproval(Main a) {
    if (approval == null || a == null || a.isDestroyed() || a.isFinishing()) return;
    int id = approvalSession;
    Intent request = approval;
    approval = null;
    approvalSession = -1;
    try {
      if (!UpgradeJournal.status(a, id, "confirming")) return;
      progress(a, true);
      a.startActivity(request);
    } catch (RuntimeException unavailable) {
      complete(a, id, "failed");
    }
  }

  private static String failure(int code) {
    switch (code) {
      case PackageInstaller.STATUS_FAILURE_ABORTED: return "Installation cancelled.";
      case PackageInstaller.STATUS_FAILURE_BLOCKED: return "Android blocked installation.";
      case PackageInstaller.STATUS_FAILURE_CONFLICT: return "Conflicting installed package.";
      case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: return "Package incompatible with device.";
      case PackageInstaller.STATUS_FAILURE_INVALID: return "Android rejected the APK.";
      case PackageInstaller.STATUS_FAILURE_STORAGE: return "Insufficient storage for installation.";
      default: return "PackageInstaller status " + code;
    }
  }

  public void onReceive(Context c, Intent i) {
    int id = i.getIntExtra("vivySession", -1);
    if (id < 0 || id != i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, id)) return;
    int result = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
    if (result == PackageInstaller.STATUS_PENDING_USER_ACTION) {
      if (!UpgradeJournal.status(c, id, "approval")) return;
      Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
      if (confirm != null) {
        // The Android installer owns the only confirmation. Defer while the app is backgrounded.
        approvalSession = id;
        approval = confirm;
        showApproval(foreground.get());
        return;
      }
    } else if (result == PackageInstaller.STATUS_SUCCESS) {
      complete(c, id, "installed");
      return;
    }
    String state = result == PackageInstaller.STATUS_FAILURE_ABORTED ? "cancelled" : "failed";
    complete(c, id, state, failure(result));
  }
}
