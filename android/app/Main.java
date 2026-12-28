package app.vivy.android;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;
import org.json.*;

public class Main extends MutableContextWrapper implements androidx.lifecycle.LifecycleOwner {
  private static Main instance;
  private final Context app;
  private ShellActivity screen;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final androidx.lifecycle.LifecycleRegistry idle = new androidx.lifecycle.LifecycleRegistry(this);
  private boolean started, destroyed;
  private PreviewDisplay display;
  static Main acquire(Context c) {
    if(instance==null)instance=new Main(c.getApplicationContext());
    return instance;
  }
  private Main(Context app){super(app);this.app=app;}
  public androidx.lifecycle.Lifecycle getLifecycle(){return screen==null?idle:screen.getLifecycle();}
  boolean isDestroyed(){return destroyed;}
  boolean isFinishing(){return screen!=null && screen.isFinishing();}
  boolean hasWindow(){return screen!=null;}
  boolean visible(){return foreground;}
  Window getWindow(){return screen.getWindow();}
  View getCurrentFocus(){return screen==null?null:screen.getCurrentFocus();}
  void runOnUiThread(Runnable r){if(Looper.myLooper()==Looper.getMainLooper())r.run();else ui.post(r);}
  void startActivityForResult(Intent intent,int request){
    if(screen==null)throw new ActivityNotFoundException("Requires open Vivy window");
    screen.startActivityForResult(intent,request);
  }
  void runDetached(){
    if(screen!=null || display!=null)return;
    mountJobFrame();
  }
  boolean visitScheduled(String target) throws Exception {
    if (foreground || running || busy || pages.getActive() || !sessions.available()
        || (screen!=null && screen.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)))
      return false;
    if(display==null){
      // A stopped Activity cannot produce Compose frames. Move only the render
      // root while the private display drives the existing workspace engine.
      releaseFrame();
      try {mountJobFrame();} catch(Exception failure){restoreWindow();throw failure;}
    }
    return sessions.visit(target);
  }
  void restoreWindow(){
    if(screen==null)return;
    if(display!=null || frame.getParent()==null){
      releaseFrame();
      setBaseContext(screen);
      screen.setContentView(frame);
    }
    if(gateway!=null) sessions.restoreVisit();
  }
  private void mountJobFrame(){
    SessionLog.start(getNoBackupFilesDir(),getPackageName());
    display=new PreviewDisplay();
    android.content.res.Configuration config=new android.content.res.Configuration(getResources().getConfiguration());
    config.screenWidthDp=360; config.screenHeightDp=720;
    try {
      FrameLayout box=display.open(app,config);
      setBaseContext(box.getContext());
      if(frame==null)frame=new FrameLayout(this);
      box.addView(frame);
      start(null);
    } catch(RuntimeException failure) {display.close();display=null;setBaseContext(app);throw failure;}
  }
  private void releaseFrame(){
    if(frame!=null && frame.getParent() instanceof ViewGroup parent)parent.removeView(frame);
    if(display!=null){display.close();display=null;}
  }
  void detach(ShellActivity owner){
    if(screen!=owner)return;
    dismissOpening();
    pages.clear();
    previews.close();
    screen=null;
    releaseFrame();
    setBaseContext(app);
    if(destroyed)return;
    if(running || busy || requests.hasWork() || !started || gateway==null){
      try { runDetached(); }
      catch(RuntimeException failure){ shutdown(); }
    }
    else shutdown();
  }
  private boolean idleAfterMount;
  void releaseIdle(){
    idleAfterMount=false;
    if(running || busy || requests.hasWork() || gateway==null)return;
    if(screen==null)shutdown();
    else if(display!=null){
      // Restoring the original chat starts a new composition. A stopped Activity
      // has no frame clock to finish its layout checks. Keep the render target
      // alive until both workers acknowledge that particular mount.
      if(live==null || agent==null || !live.checked || !agent.checked())idleAfterMount=true;
      else restoreWindow();
    }
  }

  final Standby standby=new Standby(this);
  final BuildTip buildTip = new BuildTip(this);
  File pending;
  Delivery.Copy apkCopy;
  String logTicket;
  boolean awaitingLogDestination;
  final Features features = new Features(this);

  protected void onActivityResult(int code, int result, Intent intent) {

    if (connections.returned(code,result,intent)) return;
    buildTip.returned(code);
    if(code==LogExport.SAVE){LogExport.saved(this,result,intent);return;}
    if (skills.onResult(code, result)) return;
    if (code == Delivery.SAVE) {
      Delivery.result(this, result, intent);
      return;
    }
    if (projectBuild.handles(code)) {
      projectBuild.result(code, result, intent);
      return;
    }
    if (space.handles(code)) {
      space.result(code, result, intent);
      return;
    }
    if (code == LocalBuild.REQUEST) {
      builder.device.result(result, intent);
      return;
    }
    if (code == Attachments.REQUEST_CODE) {
      attachments.result(result, intent);
      return;
    }
    if (code == Images.REQUEST_CODE) {
      images.result(result, intent);
      return;
    }
    if (code >= 20000 && code < 30000) {
      features.result(code, result, intent);
      return;
    }
    if (code >= 100) {
      documents.result(code, result, intent);
      return;
    }
    if (code != 20 || pending == null) return;
    File apk = pending;
    pending = null;
    if (apk != builder.ready || !"Installing".equals(task.optString("status"))) return;
    if (!valid || !getPackageManager().canRequestPackageInstalls()) {
      UpgradeJournal.declined(this);
      clearCandidate();
      return;
    }
    install(apk);
  }

  private void install(File apk) {
    workspaces.reset();
    try {
      Updates.install(this, apk);
    } catch (Exception e) {
      UpgradeJournal.status(this, -1, "failed");
      builder.pause(
          "zh".equals(getResources().getConfiguration().getLocales().get(0).getLanguage())
              ? "无法安装，草稿已保留。"
              : "Android could not install the update. Your draft was saved.");
    }
  }

  Versions versions;
  LocalRuntime local;
  CandidateChecks checks;
  Gateway gateway;
  FrameLayout frame;
  ChatScreen live, preview;
  AgentWorker agent, probe;
  String thread;
  final AgentAccess access = new AgentAccess(this);
  final Providers providers = new Providers(this);
  final Knowledge knowledge = new Knowledge(this);
  final Attachments attachments = new Attachments(this);
  final Outcomes outcomes = new Outcomes(this);
  final TaskScheduler scheduler = new TaskScheduler(this);
  final Images images = new Images(this);
  final Settings settings = new Settings(this);
  final Commands bridge = new Commands(this);
  final Documents documents = new Documents(this);
  final PreviewHost previews = new PreviewHost(this);
  final WorkspaceLedger workspaces = new WorkspaceLedger(this);

  JSONObject editingCard() {
    return workspaces.editing();
  }

  void stopEditing() {
    workspaces.unselect();
  }

  void previewAction(String id, String action) {
    workspaces.action(id, action);
  }

  final SharedSpace space = new SharedSpace(this);
  final ProjectBuild projectBuild = new ProjectBuild(this);
  final Sessions sessions = new Sessions(this);
  final Dialogue dialogue = new Dialogue(this);
  final ChatRequests requests = new ChatRequests(this);
  final PlatformExecutor executor = new PlatformExecutor(this);
  final SkillSpace skills = new SkillSpace(this);
  final Tasks tasks = new Tasks(this);
  final AppPages pages = new AppPages(this);
  final Connections connections = new Connections(this);
  final BuildClient builder = new BuildClient(this);
  JSONArray conversation = new JSONArray();
  boolean authorized;
  String evidence = "Unchecked";
  volatile boolean running;
  boolean valid, busy;
  final Verification verification = new Verification(this);
  final Activation activation = new Activation(this);
  volatile int generation;
  int steps;

  String title = "Local edit";
  JSONObject task;
  // One ordered queue for worker snapshots, workspace effects and durable checkpoints.
  final ExecutorService workspace = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
    r.run();
  }, "VivyWorkspace"));
  final ExecutorService io = Executors.newSingleThreadExecutor();

  void save(Bundle state) {
    if(awaitingLogDestination)state.putString("diagnostic",logTicket);
    if (gateway != null) state.putString("modelWait", requests.recreation());
  }

  void attach(ShellActivity owner,Bundle state) {
    releaseFrame();
    screen=owner;
    setBaseContext(owner);
    getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.WHITE));
    SessionLog.start(getNoBackupFilesDir(),getPackageName());
    if(state!=null && logTicket==null && state.getString("diagnostic")!=null){
      logTicket=state.getString("diagnostic");
      awaitingLogDestination=true;
      skills.getExportBusy().setValue(true);
    }
    owner.getOnBackPressedDispatcher()
        .addCallback(
            this,
            new androidx.activity.OnBackPressedCallback(true) {
              @Override
              public void handleOnBackPressed() {
                if (standby.exit())return;
                if (previews.close()) return;
                if (hasCandidate() && !running) {
                  if (workspaces.busy()) workspaces.abort();
                  else discardPreview();
                } else {
                  setEnabled(false);
                  try {
                    owner.getOnBackPressedDispatcher().onBackPressed();
                  } finally {
                    setEnabled(true);
                  }
                }
              }
            });
    if (state == null && android.os.Build.VERSION.SDK_INT >= 31) {
      // The matching app artwork owns the exit. Leave system-only restores to Android.
      owner.getSplashScreen().setOnExitAnimationListener(view -> view.remove());
    }
    if(frame==null)frame = new FrameLayout(this);
    frame.setBackgroundColor(Color.WHITE);
    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    if (!started && state == null) {
      opening = (FrameLayout) owner.getLayoutInflater().inflate(R.layout.vi_pending, frame, false);
      opening.setOnApplyWindowInsetsListener((v, i) -> {
        v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(),
            i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
        return i;
      });
      View mark = opening.getChildAt(0);
      android.widget.TextView line = (android.widget.TextView) opening.getChildAt(1);
      FrameLayout stage = opening;
      // vi_launch bounds are x30..78 and y37..74 on a 108-unit artboard.
      View.OnLayoutChangeListener align = (v, l, t, r, b, ol, ot, or, ob) -> {
        float dp = stage.getResources().getDisplayMetrics().density;
        float top = stage.getPaddingTop();
        float safe = stage.getHeight() - top - stage.getPaddingBottom();
        float width = stage.getWidth() - stage.getPaddingLeft() - stage.getPaddingRight();
        float pad = Math.min(24 * dp, safe * .08f);
        float unit = mark.getHeight() / 108f;
        if (unit <= 0 || safe <= 0 || line.getHeight() <= 0) return;
        float available = safe - 2 * pad - line.getHeight();
        float scale = Math.min(1f, Math.min((width - 40 * dp) / (48 * unit),
            available / (37 * unit + 22 * dp)));
        if (scale <= 0) {
          mark.setVisibility(View.INVISIBLE);
          line.setTranslationY(top + (safe - line.getHeight()) / 2f - line.getTop());
          return;
        }
        mark.setVisibility(View.VISIBLE);
        float below = (20 * unit + 22 * dp) * scale;
        float center = frame.getHeight() / 2f - stage.getTop();
        float y = Math.max(top + pad + 17 * unit * scale,
            Math.min(center, top + safe - pad - line.getHeight() - below));
        mark.setScaleX(scale);
        mark.setScaleY(scale);
        mark.setTranslationY(y - mark.getTop() - mark.getHeight() / 2f);
        line.setTranslationY(y + below - line.getTop());
      };
      stage.addOnLayoutChangeListener(align);
      line.addOnLayoutChangeListener(align);
      frame.addView(opening);
    }
    owner.setContentView(frame);
    getWindow().setStatusBarColor(Color.TRANSPARENT);
    getWindow().setNavigationBarColor(Color.TRANSPARENT);
    if (android.os.Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
    androidx.core.view.WindowInsetsControllerCompat bars =
        androidx.core.view.WindowCompat.getInsetsController(getWindow(), frame);
    bars.setAppearanceLightStatusBars(true);
    bars.setAppearanceLightNavigationBars(true);
    start(state);
  }
  private void start(Bundle state){
    if(started)return;
    started=true;
    if (state != null) tasks.recreation = state.getString("modelWait");
    workspace.execute(() -> {
      try {
        versions = new Versions(this);
        scheduler.open();
        Schedules.INSTANCE.open(versions.db);
        Schedules.INSTANCE.restore(this);
        attachments.open();
        sessions.restore();
        space.open();
        space.currentProject();
        builder.refresh();
        runOnUiThread(this::startSession);
      } catch (Exception error) {
        runOnUiThread(() -> {
          if (isDestroyed() || isFinishing()) return;
          if(screen==null){shutdown();return;}
          dismissOpening();
          boolean zh = outcomes.chinese();
          DialogStyle.builder(this)
              .setTitle(zh ? "暂时无法启动 Vivy" : "Vivy couldn’t start")
              .setMessage(zh ? "无法打开本地存储。" : "Couldn’t open local storage.")
              .setPositiveButton(zh ? "重试" : "Retry", (dialog, which) -> {shutdown();screen.recreate();})
              .setNegativeButton(zh ? "关闭" : "Close", (dialog, which) -> screen.finish())
              .setOnCancelListener(dialog -> screen.finish())
              .show();
        });
      }
    });
  }

  private FrameLayout opening;

  private android.animation.ValueAnimator openingExit;
  private androidx.core.view.OneShotPreDrawListener openingDraw;
  private void revealSession() {
    final FrameLayout stage = opening;
    if (stage == null || openingDraw != null || openingExit != null) return;
    // Pre-draw observes layout without cancelling the draw or delaying input.
    openingDraw = androidx.core.view.OneShotPreDrawListener.add(frame, () -> {
      openingDraw = null;
      if (opening != stage) return;
      if (!foreground || isFinishing() || isDestroyed() ||
          !android.animation.ValueAnimator.areAnimatorsEnabled()) {
        dismissOpening();
        return;
      }
      stage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
      android.animation.ValueAnimator exit = android.animation.ValueAnimator.ofFloat(1f, 0f);
      openingExit = exit;
      exit.setDuration(180L);
      exit.setInterpolator(new android.view.animation.DecelerateInterpolator());
      exit.addUpdateListener(a -> {
        float remaining = (Float) a.getAnimatedValue();
        // Release the lettering before dense chat text shows through it.
        for (int i = 0; i < stage.getChildCount(); i++) stage.getChildAt(i).setAlpha(remaining);
        stage.setAlpha(remaining * (2f - remaining));
      });
      exit.addListener(new android.animation.AnimatorListenerAdapter() {
        @Override public void onAnimationEnd(android.animation.Animator animation) {
          if (openingExit != animation) return;
          openingExit = null;
          dismissOpening();
        }
      });
      exit.start();
    });
  }

  private void dismissOpening() {
    if (openingDraw != null) {
      openingDraw.removeListener();
      openingDraw = null;
    }
    android.animation.ValueAnimator exit = openingExit;
    openingExit = null;
    if (exit != null) exit.cancel();
    if (opening == null) return;
    frame.removeView(opening);
    opening = null;
  }

  private volatile boolean foreground;

  private void startSession() {
    if (isDestroyed() || isFinishing()) return;
    try {
      gateway = new Gateway(this);
      local = new LocalRuntime(this);
      if ("Running".equals(task.optString("status"))) tasks.finishTask("Interrupted");
      restart();
      revealSession();
      if (foreground) Updates.watch(this);
      space.sync(false);
    } catch (Exception e) {
      message("Vivy could not start this version. Choose a recovery snapshot.");
      recover();
    }
  }

  void message(String s) {
    if(screen!=null) Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  void remove(ChatScreen screen) {
    if (screen != null) {
      frame.removeView(screen.view);
      screen.dispose();
    }
  }

  void remove(AgentWorker view) {
    if (view != null) {
      view.destroy();
    }
  }

  void clearCandidate() {
    builder.clear();
    if (checks != null && !valid) busy = false;
    checks = null;
    valid = false;
    remove(preview);
    preview = null;
    remove(probe);
    probe = null;
  }

  void discardPreview() {
    if ("Review required".equals(task.optString("status"))) tasks.finishTask("Declined");
    generation++;
    pending = null;
    if (running || busy) tasks.cancel();
    clearCandidate();

    if (live != null) {
      live.event("discarded", true);
    }
  }

  void restart() throws Exception {
    pages.clear();
    previews.close();
    workspaces.reset();
    pending = null;
    tasks.cancel();
    clearCandidate();
    remove(agent);
    agent = null;
    remove(live);

    title = "Local edit";
    evidence = "Unchecked";
    live = new ChatScreen(this, versions.live, false);
    agent = requests.rejoin();
    if (agent == null) {
      agent = new AgentWorker(this, versions.live, false);
      agent.start();
    }
    live.start();
  }

  void execute(JSONArray selectors, JSONArray actions) {
    if (busy || preview != null) throw new IllegalStateException();
    try {
      DialogStyle.read(versions.draft);
      checks = new CandidateChecks(this, actions);
      versions.trial = new JSONObject(versions.data.toString());
      valid = false;
      busy = true;
      evidence = "Testing";
      preview = new ChatScreen(this, versions.draft, true);
      preview.expected = selectors;
      probe = new AgentWorker(this, versions.draft, true);
      probe.start();
      preview.start();
    } catch (Exception invalid) {
      evidence =
          "Preview failed. "
              + (invalid.getMessage() == null
                  ? "Check screen, dialog and worker definitions."
                  : invalid.getMessage());
      clearCandidate();
      tasks.tested();
    }
  }

  void health(AgentWorker view) {
    if (view.current()) health(view.trial(), view.checked(), view.fault());
  }

  void health(boolean trial, boolean checked, String fault) {
    boolean ok = checked && fault.isEmpty();
    if (!trial) {
      if (!ok) {
        if (activation.failed(fault)) return;
        long safe = Long.parseLong(versions.get("healthy", "0"));
        if (safe != 0 && safe != versions.id) {
          restore(safe, outcomes.chinese() ? "上一次通过启动检查的修订" : "Last working revision");
        } else recover();
      } else if (live.checked && agent.checked() && live.fault.isEmpty() && agent.fault().isEmpty()) {
        if (activation.ready()) return;
        long healthy = versions.id;
        workspace.execute(() -> {
          if (versions.id == healthy) versions.put("healthy", Long.toString(healthy));
        });
        tasks.ready();
        if(foreground && !running && !busy) sessions.restoreVisit();
        if(idleAfterMount)ui.post(this::releaseIdle);
      }
      return;
    }
    if (ok) {
      if (preview.checked && probe.checked() && checks != null) checks.ready();
      return;
    }
    evidence = fault;
    if (running && !valid) {
      clearCandidate();
      tasks.tested();
    } else {
      message(evidence);
      discardPreview();
    }
  }

  void dialog(String title, String detail, Runnable yes, Runnable no) {
    dialog(title, detail, outcomes.chinese() ? "允许" : "Allow", yes, no);
  }

  void dialog(String title, String detail, String action, Runnable yes, Runnable no) {
    if(screen==null){no.run();return;}
    DialogStyle.builder(this)
        .setTitle(title)
        .setMessage(detail)
        .setNegativeButton(outcomes.chinese() ? "取消" : "Cancel", (d, w) -> no.run())
        .setOnCancelListener(d -> no.run())
        .setPositiveButton(action, (d, w) -> yes.run())
        .show();
  }

  boolean hasCandidate() {
    return preview != null || builder.ready != null;
  }

  boolean buildsApk() {
    return (task != null && task.optBoolean("distribute")) || versions.nativeChange();
  }

  void applyVerified() {
    JSONObject job = task;
    int turn = generation;
    frame.post(() -> approve(job, turn, true));
  }

  void approve() {
    approve(task, generation, false);
  }

  private void approve(JSONObject job, int turn, boolean automatic) {
    if (isFinishing() || isDestroyed() || task != job || turn != generation
        || !valid || !hasCandidate() || running || busy) return;
    if (automatic && (!authorized || !access.full() || !"Review required".equals(job.optString("status"))
        || preview == null || builder.ready != null || !verification.readyForActivation())) {
      clearCandidate();
      return;
    }
    if (live.pending()) {
      frame.postDelayed(() -> approve(job, turn, automatic), 100);
      return;
    }
    if (versions.nativeChange() || builder.ready != null) {
      if (builder.ready == null) {
        discardPreview();
        return;
      }
      install(builder.ready);
      return;
    }
    try {
      activation.commit();
    } catch (Exception ex) {
      message(outcomes.chinese() ? "无法应用该修订，请重新检查。" : "Could not apply changes");
      workspaces.abort();
    }
  }

  private void restore(long id, String target) {
    boolean zh = outcomes.chinese();
    String effect = id == 0
        ? (zh ? "将重置应用数据。" : "App data will be reset.")
        : (zh ? "将恢复该修订的数据和兼容的更改。" : "Data and compatible changes will be restored.");
    dialog(
        zh ? "恢复 Vivy？" : "Restore Vivy?",
        target + "\n\n" + effect + (zh ? "会创建新修订并清空草稿，已安装的版本不变。"
            : " A new revision will be created and drafts cleared. The installed build won’t change."),
        zh ? "恢复" : "Restore",
        () -> {
          try {
            versions.restore(id);
            restart();
          } catch (Exception e) {
            message(zh ? "恢复失败，请选择其他修订。" : "Recovery failed. Choose another revision.");
            recover();
          }
        }, () -> {});
  }

  void recover() {
    if(screen==null){shutdown();return;}
    dismissOpening();
    boolean zh = outcomes.chinese();
    try {
      JSONArray rows = versions.history();
      String[] items = new String[rows.length() + 1];
      items[0] = zh ? "使用已安装的版本" : "Start fresh with the installed app";
      java.text.DateFormat date = java.text.DateFormat.getDateTimeInstance(
          java.text.DateFormat.MEDIUM, java.text.DateFormat.MEDIUM,
          getResources().getConfiguration().getLocales().get(0));
      for (int i = 0; i < rows.length(); i++) {
        JSONObject r = rows.getJSONObject(i);
        String title = r.optString("title").trim();
        if (title.matches("Restored #[0-9]+") || title.equals("Restored local interface"))
          title = zh ? "已恢复的修订" : "Restored revision";
        if (title.startsWith("Native build ") && zh) title = "安装版本 " + title.substring(13);
        if (title.isEmpty()) title = zh ? "本地修订" : "Local revision";
        items[i + 1] = title + "\n" + date.format(new java.util.Date(r.getLong("time")));
      }
      DialogStyle.builder(this)
          .setTitle(zh ? "恢复 Vivy" : "Restore Vivy")
          .setNegativeButton(zh ? "取消" : "Cancel", null)
          .setItems(items, (d, i) -> restore(i == 0 ? 0 : rows.optJSONObject(i - 1).optLong("id"), items[i]))
          .show();
    } catch (Exception e) {
      message(zh ? "无法读取本地修订。" : "Couldn’t load local revisions.");
    }
  }

  public boolean onKeyDown(int code, KeyEvent e) {
    if (e.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN
        && e.getAction() == KeyEvent.ACTION_DOWN
        && e.getRepeatCount() == 8) {
      recover();
      return true;
    }
    return false;
  }

  protected void onResume() {

    foreground = true;
    restoreWindow();
    if (requests != null) requests.protectTransfer();
    if (live != null) Updates.watch(this);
  }

  protected void onPause() {
    standby.exit();
    foreground = false;
    if (openingDraw != null || openingExit != null) dismissOpening();
    Updates.unwatch(this);

  }

  protected void onStop() {
    if (live != null) sessions.queueInput();

  }

  private void shutdown() {
    if(destroyed)return;
    destroyed=true;
    if(instance==this)instance=null;
    releaseFrame();
    dismissOpening();
    pages.clear();
    previews.close();
    if (gateway != null) {
      if (running) tasks.finishTask("Interrupted");
      tasks.cancel();
    }
    remove(agent);
    agent = null;
    remove(live);
    live = null;
    clearCandidate();
    requests.close();
    projectBuild.clear();
    space.close();
    workspace.execute(() -> { if (versions != null) versions.db.close(); });
    workspace.shutdown();
    io.shutdownNow();

  }
}
