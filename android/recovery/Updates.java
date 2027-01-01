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
  private static final java.util.Map<Integer,Intent> approvals = new java.util.LinkedHashMap<>();
  private static ProjectListener listener;
  private static boolean launching;

  private static volatile ProjectInstall.Attempt projectAttempt;

  /** SessionCallback and the commit broadcast race. Only the first owned terminal receipt wins. */
  private static final class ProjectListener extends PackageInstaller.SessionCallback {
    final PackageInstaller installer;
    final ProjectInstall.Attempt owner;
    final ProjectReceiptWatch watch;
    boolean committed;
    ProjectListener(Context context,PackageInstaller installer,ProjectInstall.Attempt owner) {
      this.installer=installer;
      this.owner=owner;
      Handler main=new Handler(Looper.getMainLooper());
      watch=new ProjectReceiptWatch(main::postDelayed,
          answer->java.util.concurrent.CompletableFuture.runAsync(()->{
            try {
              boolean present=installer.getSessionInfo(owner.session)!=null;
              main.post(()->answer.accept(present));
            } catch(RuntimeException unavailable){main.post(()->answer.accept(null));}
          }),
          ()->projectAttempt==owner,
          state->{
            projectStatus(context,owner.target,owner.session,state);
            complete(context,owner.session,state,"unconfirmed".equals(state)
                ?"Android returned no final receipt. Check the installed version before retrying."
                :"Android reported installation failure.");
          });
      try { installer.registerSessionCallback(this,main); }
      catch(RuntimeException unavailable){ /* The commit receiver and session checks remain active. */ }
    }
    public void onFinished(int id,boolean success){
      if(id==owner.session && projectAttempt==owner)watch.finished(success);
    }
    public void onCreated(int id){}
    public void onBadgingChanged(int id){}
    public void onActiveChanged(int id,boolean active){}
    public void onProgressChanged(int id,float progress){}
    void close(){
      try { installer.unregisterSessionCallback(this); } catch(RuntimeException ignored){}
    }
  }

  private static boolean activeProject(int id) {
    ProjectInstall.Attempt active=projectAttempt;
    return active!=null && active.session==id;
  }

  static boolean projectPending(Context c,String target,int id,boolean cleanup) {
    if(activeProject(id))return true;
    PackageInstaller p=c.getPackageManager().getPackageInstaller();
    PackageInstaller.SessionInfo info=p.getSessionInfo(id);
    if(info==null)return false;
    if(!ProjectInstall.orphan(id,projectAttempt,info.isSealed(),target,info.getAppPackageName()))return true;
    if(cleanup)abandon(p,id);
    return false;
  }

  static void stopProject(Main a,int id) {
    if(!activeProject(id) || project.get()!=a.projectBuild)return;
    projectAttempt.stop();
    if(approvals.containsKey(id) && projectAttempt.stopped())endPrompt(a,id,"cancelled");
  }

  private static void endPrompt(Context c,int id,String state) {
    if(!activeProject(id))return;
    abandon(c.getPackageManager().getPackageInstaller(),id);
    projectStatus(c,projectAttempt.target,id,state);
    complete(c,id,state,"Installation "+state+".");
  }

  private static WeakReference<ProjectBuild> project=new WeakReference<>(null);

  private static void refreshProject() {
    launching=false;
    if(listener!=null && listener.committed)listener.watch.check();
  }

  static void watch(Main a) {
    refreshProject();
    observation.detach();
    foreground = new WeakReference<>(a);
    UpgradeJournal.refresh(a);
    if (a.live != null) a.live.refreshInstallations();
    showApproval(a);
  }

  static void unwatch(Main a) {
    if (foreground.get() == a) {
      observation.detach();
      foreground.clear();
    }
  }

  // Only observe an unresolved self-update while its owner is in the foreground.
  // The session can disappear after onResume without another activity transition.
  private static final InstallObservation observation = new InstallObservation(
      (callback, millis) -> new Handler(Looper.getMainLooper()).postDelayed(callback, millis));

  static void follow(Main a, int session, boolean missing) {
    if (foreground.get() != a) return;
    String owner = a.task.optString("taskId"), thread = a.thread;
    observation.schedule(missing, () -> {
      Main current = foreground.get();
      return current != null && current.task != null && thread != null && thread.equals(current.thread)
          && owner.equals(current.task.optString("taskId"))
          && "Installing".equals(current.task.optString("status"));
    }, () -> {
      Main current = foreground.get();
      if (current != null) UpgradeJournal.refresh(current, session, missing);
    });
  }

  private static void complete(Context context, int session, String state) {
    complete(context, session, state, "");
  }

  private static void complete(Context context, int session, String state, String detail) {
    approvals.remove(session);
    if(activeProject(session)){
      projectAttempt=null;
      if(listener!=null)listener.close();
      listener=null;
      ProjectBuild owner=project.get();
      project.clear();
      if(owner!=null)owner.installed(session,state,detail);
      return;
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

  static PackageInfo installed(Context context) throws PackageManager.NameNotFoundException {
    String name = context.getPackageName();
    ProductContract.verifyHost(name);
    return context.getPackageManager().getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES);
  }

  static boolean matchesInstalled(Context context, JSONObject journal) {
    try {
      PackageInfo info = installed(context);
      return info.packageName.equals(journal.getString("target"))
          && info.getLongVersionCode() == journal.getLong("version")
          && certificate(info).equals(journal.getString("signer"))
          && DeviceSigner.ownsInstall(context);
    } catch (Exception unavailable) {
      return false;
    }
  }

  static void progress(Main a, boolean permission) {
    boolean zh = a.outcomes.chinese();
    BuildTip.show(
        a,
        permission ? (zh ? "等待系统授权" : "Waiting for Android")
            : (zh ? "正在安装" : "Installing"),
        AppIdentity.LABEL);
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
        || !ctx.getPackageName().equals(candidate.packageName)
        || !LocalBuild.available(ctx)
        || !DeviceSigner.owns(ctx, apk)
        || candidate.signingInfo == null
        || candidate.signingInfo.getApkContentsSigners().length != 1
        || candidate.getLongVersionCode() != request.getLong("code")
        || candidate.getLongVersionCode() != LocalBuild.nextCode(ctx))
      throw new SecurityException();
    ProductContract.verifyHost(ctx.getPackageName());
    try (ZipFile zip = new ZipFile(apk); ZipFile installed = new ZipFile(ctx.getApplicationInfo().sourceDir)) {
      ProductContract.verifyPayload(zip, installed);
      ZipEntry entry = zip.getEntry("assets/source.json");
      if (entry == null || entry.getSize() < 0 || entry.getSize() > Versions.MAX_BYTES) throw new SecurityException();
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
    // Recheck after the source-consent Activity, before handing any file to Android.
    if (a.task != null && InstallScope.held(a.task)) {
      UpgradeJournal.blocked(a, a.getString(R.string.vi_setup_held));
      a.builder.pause(a.getString(R.string.vi_setup_held));
      return;
    }
    try {
      Distribution.checkTarget(a);
      startInstall(a, file);
    } catch (Exception problem) {
      UpgradeJournal.blocked(a, problem instanceof SecurityException
          ? "The installed app changed or package verification failed."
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
    int id = createSession(p,a.getPackageName(),file,true);
    try {
      // The system callback can outlive the activity. Freeze the task before handing off the APK.
      UpgradeJournal.prepare(a, id);
      progress(a, false);
      writing = id;
      a.builder.ready = null;
      a.clearCandidate();
      a.busy = true;
      String expected = a.task.getString("apkSha256");
      new Thread(() -> submit(context, p, id, file, expected, null), "Vivy-install").start();
    } catch (Exception error) {
      writing = -1;
      UpgradeJournal.status(a, id, "failed");
      abandon(p, id);
      stopped(a);
      throw error;
    }
  }

  static int installProject(Main a,String target,File file,String digest,JSONObject record) throws Exception {
    if(!ProjectBuild.validId(target) || target.equals(a.getPackageName()) || projectAttempt!=null)
      throw new SecurityException();
    Context context=a.getApplicationContext();
    PackageInstaller p=context.getPackageManager().getPackageInstaller();
    int id=createSession(p,target,file,false);
    ProjectInstall.Attempt attempt=projectAttempt=new ProjectInstall.Attempt(id,target);
    project=new WeakReference<>(a.projectBuild);
    listener=new ProjectListener(context,p,attempt);
    record.put("session",id);
    // Main.shutdown() drops queued UI I/O. Always finish or abandon this Android session.
    new Thread(()->{
      if(context.getSharedPreferences("project.signing",0).edit().putString("install:"+target,record.toString()).commit())
        submit(context,p,id,file,digest,attempt);
      else {
        abandon(p,id);
        new Handler(Looper.getMainLooper()).post(()->complete(context,id,"failed","Could not save installation receipt."));
      }
    },"Vivy-project-install").start();
    return id;
  }

  private static int createSession(PackageInstaller p,String target,File file,boolean self) throws IOException {
    PackageInstaller.SessionParams params =
        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
    params.setAppPackageName(target);
    params.setSize(file.length());
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
      params.setRequireUserAction(self ? PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
          : PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
    return p.createSession(params);
  }

  static boolean inProgress(Context c, int id, boolean awaitingLaunch) {
    if (id < 0) return false;
    if (writing == id) return true;
    PackageInstaller p = c.getPackageManager().getPackageInstaller();
    PackageInstaller.SessionInfo info = p.getSessionInfo(id);
    if (info == null) return false;
    // After process death we cannot resume a half-written APK or replay a lost system intent.
    if (info.isSealed() && (!awaitingLaunch || approvals.containsKey(id)))
      return true;
    abandon(p, id);
    return false;
  }

  private static void abandon(PackageInstaller p, int id) {
    try {
      p.abandonSession(id);
    } catch (RuntimeException alreadyClosed) {}
  }

  private static void submit(Context context, PackageInstaller p, int id, File file, String expected, ProjectInstall.Attempt attempt) {
    String target=attempt==null ? null : attempt.target;
    try (PackageInstaller.Session s = p.openSession(id)) {
      if(attempt!=null && attempt.stopped())throw new InterruptedIOException();
      try (InputStream in = new FileInputStream(file);
          OutputStream out = s.openWrite("base.apk", 0, file.length())) {
        if (!expected.equals(transfer(in, out))) throw new SecurityException("APK changed");
        s.fsync(out);
      }
      // A successful self-update can terminate this process during commit().
      if(target==null)BuildArtifacts.releaseCandidate(context.getCacheDir(),file);
      Intent i = new Intent(context, Updates.class).putExtra("vivySession", id);
      if(target!=null)i.putExtra("projectTarget",target);
      if(attempt!=null && !attempt.submitOnce())throw new InterruptedIOException();
      s.commit(
          PendingIntent.getBroadcast(
                  context, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE)
              .getIntentSender());
      if(attempt!=null)new Handler(Looper.getMainLooper()).post(()->{
        if(projectAttempt==attempt && listener!=null){
          listener.committed=true;
          listener.watch.check();
        }
      });
    } catch (Exception error) {
      abandon(p, id);
      new Handler(Looper.getMainLooper()).post(() -> {
        if(attempt!=null && attempt.stopped()){
          projectStatus(context,target,id,"cancelled");
          complete(context,id,"cancelled","Installation cancelled.");
          return;
        }
        if(target!=null)projectStatus(context,target,id,"failed");
        complete(context,id,"failed","Could not submit the APK to Android.");
      });
    } finally {
      if (writing == id) writing = -1;
      if(target==null)BuildArtifacts.releaseCandidate(context.getCacheDir(),file);
    }
  }

  private static void showApproval(Main a) {
    if (a == null || a.isDestroyed() || a.isFinishing()) return;
    while (!launching && !approvals.isEmpty()) {
      int id = approvals.keySet().iterator().next();
      Intent request = approvals.remove(id);
      try {
        if(activeProject(id)){
          if(projectAttempt.stopped()){endPrompt(a,id,"cancelled");continue;}
          if(!projectAttempt.showOnce())continue;
        }else{
          if (!UpgradeJournal.status(a, id, "confirming")) continue;
          progress(a, true);
        }
        a.startActivity(request);
        launching=true;
      } catch (RuntimeException unavailable) {
        if(activeProject(id))endPrompt(a,id,"failed");
        else complete(a, id, "failed");
      }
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

  private static boolean projectStatus(Context c,String target,int id,String state) {
    try {
      SharedPreferences prefs=c.getSharedPreferences("project.signing",0);
      String key="install:"+target;
      JSONObject row=new JSONObject(prefs.getString(key,""));
      if (!AppIdentity.acceptsProjectResult(target,id,row.getString("packageId"),
          row.getInt("session"),row.getString("status"))) return false;
      prefs.edit().putString(key,row.put("status",state).toString()).apply();
      return true;
    }catch(Exception unavailable){return false;}
  }

  public void onReceive(Context c, Intent i) {
    int id = i.getIntExtra("vivySession", -1);
    if (id < 0 || id != i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, id)) return;
    int result = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
    String target=i.getStringExtra("projectTarget");
    if(activeProject(id) && !projectAttempt.target.equals(target))return;
    if(target!=null) {
      String state=switch(result) {
        case PackageInstaller.STATUS_PENDING_USER_ACTION -> "pending";
        case PackageInstaller.STATUS_SUCCESS -> "installed";
        case PackageInstaller.STATUS_FAILURE_ABORTED -> "cancelled";
        default -> "failed";
      };
      if(!projectStatus(c,target,id,state))return;
      if(!activeProject(id)){
        // No live task owner after process death. Never redispatch a confirmation.
        if("pending".equals(state)){
          abandon(c.getPackageManager().getPackageInstaller(),id);
          projectStatus(c,target,id,"interrupted");
        }
        return;
      }
    }
    if (result == PackageInstaller.STATUS_PENDING_USER_ACTION) {
      if (activeProject(id) && projectAttempt.stopped()){endPrompt(c,id,"cancelled");return;}
      if (!activeProject(id) && !UpgradeJournal.status(c, id, "approval")) return;
      Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
      if (confirm != null) {
        // The Android installer owns the only confirmation. Defer while the app is backgrounded.
        approvals.putIfAbsent(id,confirm);
        showApproval(foreground.get());
        return;
      }
      if(activeProject(id)){endPrompt(c,id,"failed");return;}
    } else if (result == PackageInstaller.STATUS_SUCCESS) {
      complete(c, id, "installed");
      return;
    }
    String state = result == PackageInstaller.STATUS_FAILURE_ABORTED ? "cancelled" : "failed";
    complete(c, id, state, failure(result));
  }
}
