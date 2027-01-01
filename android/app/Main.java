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
  private Main peer, secondPeer, peerOwner;
  private String roomMount;
  private Main recoveryFor(String id){
    if(peer!=null && !peer.destroyed && peer.recoveryThread.equals(id))return peer;
    if(secondPeer!=null && !secondPeer.destroyed && secondPeer.recoveryThread.equals(id))return secondPeer;
    return null;
  }
  // A side application owns a persistent Core conversation distinct from both
  // the selected chat and any detached execution lease.
  private final Main[] foregroundAgents=new Main[2];
  JSONObject agentTarget, agentReply;
  String agentDelivery, agentScope, agentOrigin, agentReceipt, agentPersona;
  final java.util.Map<String,String> roomAdmissions=new java.util.HashMap<>();
  private boolean foregroundBusy(){
    for(Main agent:foregroundAgents)if(agent!=null && !agent.destroyed &&
        (agent.running || agent.busy || !agent.agentReady() || agent.requests.hasWork()))return true;
    return !roomAdmissions.isEmpty();
  }
  Main roomJob(String owner,String job){
    for(Main agent:foregroundAgents)
      if(agent!=null && agent.agentReady() && owner.equals(agent.agentScope) &&
          job.equals(agent.task.optString("taskId")))return agent;
    return null;
  }
  Main agentSession(String scope,String id,boolean create) {
    if(destroyed || recoveryThread!=null || id.equals(thread))return null;
    int slot=-1;
    for(int i=0;i<foregroundAgents.length;i++){
      Main w=foregroundAgents[i];
      if(w==null || w.destroyed){slot=i;continue;}
      if(id.equals(w.recoveryThread))return scope.equals(w.agentScope)?w:null;
      if(slot<0 && !roomAdmissions.containsValue(w.recoveryThread) && w.agentReady() && !w.tasks.busyForMessage() && !w.requests.hasWork())slot=i;
    }
    if(!create || slot<0)return null;
    if(foregroundAgents[slot]!=null)foregroundAgents[slot].shutdown();
    Main w=new Main(app);
    w.recoveryThread=id;
    w.agentScope=scope;
    foregroundAgents[slot]=w;
    try {w.runDetached();return w;}
    catch(RuntimeException failure){w.shutdown();foregroundAgents[slot]=null;throw failure;}
  }
  boolean agentReady(){return !destroyed && readyForQueue && agentScope!=null && recoveryThread.equals(thread);}

  String recoveryThread;
  boolean recovering(String id){return recoveryFor(id)!=null;}
  boolean ownsRecovery(Main owner,String id){return owner!=null && recoveryFor(id)==owner;}
  // A restored conversation uses the same workspace engine, but never borrows
  // the Activity or exchanges the open chat's keys with its own.
  void viewRecovery(String id){
    Main w=recoveryFor(id);
    if(w!=null)ConversationUIKt.showRecovery(this,w,id);
  }
  private String visitTask;
  private String roomLease;
  private boolean roomMountPending;
  Main roomWorker(String id,String job) {
    Main w=recoveryFor(id);
    return w!=null && job.equals(w.roomLease) ? w : null;
  }
  boolean readyForRoom(){return !destroyed && readyForQueue && roomLease!=null;}
  // A subdirectory still shares the revision and write boundary of its project.
  private static String independentMount(RoomOrders.Order o) throws Exception {
    WorkspacePath path=WorkspacePath.resolve(new JSONObject(o.target).getString("path"));
    return path.local()?path.mount:null;
  }
  boolean canMountRoom(RoomOrders.Order o) throws Exception {
    if(!peerActive())return true;
    if(secondPeer!=null || peer.roomMount==null || recovering(o.thread))return false;
    String mount=independentMount(o);
    if(mount==null || mount.equals(peer.roomMount))return false;
    android.app.ActivityManager manager=getSystemService(android.app.ActivityManager.class);
    if(manager==null || manager.isLowRamDevice())return false;
    android.app.ActivityManager.MemoryInfo info=new android.app.ActivityManager.MemoryInfo();
    manager.getMemoryInfo(info);
    return !info.lowMemory && info.availMem>info.threshold;
  }
  boolean mountRoom(RoomOrders.Order o) throws Exception {
    if(!canMountRoom(o) || !sessions.bindRoom(o))return false;
    Main w=new Main(app);
    w.peerOwner=this;
    w.recoveryThread=o.thread;
    w.roomLease=o.job;
    w.roomMount=independentMount(o);
    w.roomMountPending=true;
    w.visitTask=o.job;
    if(peer==null)peer=w;else secondPeer=w;
    try {w.runDetached();return true;}
    catch(Exception e){
      if(peer==w)peer=null;else secondPeer=null;
      w.peerOwner=null;
      w.shutdown();
      throw e;
    }
  }
  void releaseRoom(Main owner){
    if(owner!=null && (peer==owner || secondPeer==owner)){
      // Android may stop observing while a tool is still active. Keep its
      // cancellation identity, but do not pin an idle peer forever.
      owner.roomMountPending=false;
      if(owner.running || owner.busy || owner.requests.hasWork())return;
      owner.roomLease=null;
      if(!owner.readyForQueue)owner.shutdown();
      peerActive();
    }
  }
  boolean recoverPeer(String id) {
    if(peer!=null || id.equals(thread) || requests.state(id)!=null)return false;
    try(android.database.Cursor c=versions.db.rawQuery(
        "SELECT t.v,m.v,EXISTS(SELECT 1 FROM task_queue q WHERE q.thread=t.thread AND q.predecessor=m.v) FROM chat_state t JOIN chat_state m ON m.thread=t.thread AND m.k='update.visit' WHERE t.thread=? AND t.k='task'",
        new String[]{id})) {
      if(!c.moveToFirst())return false;
      JSONObject source=new JSONObject(c.getString(0));
      String job=c.getString(1);
      if(job==null || job.isEmpty() || !job.equals(source.optString("taskId"))
          || !id.equals(source.optString("thread")))return false;
      boolean queue=c.getInt(2)!=0 && TaskQueue.canContinue(source);
      boolean delegated=source.has("roomOrigin");
      if(delegated && (!RoomExecution.INSTANCE.resumable(this,source) ||
          source.has("reviewPath") && (source.optBoolean("userStopped") || "Paused".equals(source.optString("status"))))){
        RoomReview.retire(this,source,false);
        return false;
      }
      if(!queue && ((!delegated && !source.has("waitBuild")) || source.optBoolean("userStopped")
          || !("Running".equals(source.optString("status")) || "Interrupted".equals(source.optString("status")))))return false;
      peer=new Main(app);
      peer.peerOwner=this;
      peer.recoveryThread=id;
      if(delegated)peer.roomLease=job;
      peer.visitTask=job;
      peer.runDetached();
      sessions.changed();
      return true;
    }catch(Exception unavailable){
      if(peer!=null)peer.shutdown();
      peer=null;
      return false;
    }
  }
  boolean peerActive(){
    if(secondPeer!=null && !keepPeer(secondPeer))secondPeer=null;
    if(peer!=null && !keepPeer(peer)){
      peer=secondPeer;
      secondPeer=null;
    }
    return peer!=null;
  }
  private boolean keepPeer(Main peer){
    if(!peer.destroyed && (peer.roomMountPending || !peer.readyForQueue || peer.running || peer.busy || peer.requests.hasWork() || peer.tasks.queue.getDispatchPending()))return true;
    String id=peer.recoveryThread;
    if(peer.readyForQueue) {
      tasks.queue.takeBack(id,peer.tasks.queue);
      // A mounted UI is not evidence that an interrupted job actually resumed.
      JSONObject result=peer.task;
      if(result!=null && result.has("reviewPath") && id.equals(result.optString("thread"))
          && result.optString("taskId").equals(peer.visitTask) && result.optString("status").matches("Interrupted|Paused")){
        try { RoomReview.retire(this,result,true); }
        catch(Exception unavailable){ /* Leave the visit for the next recovery pass. */ }
      }
      if(result!=null && id.equals(result.optString("thread")) &&
          (result.optBoolean("userStopped") || result.optString("status").matches("Cancelled|Declined|Review required|Failed|Closed") ||
              TaskQueue.canContinue(result) && android.database.DatabaseUtils.longForQuery(versions.db,
                  "SELECT count(*) FROM task_queue WHERE thread=? AND predecessor=?",
                  new String[]{id,result.optString("taskId")})==0))
        versions.db.delete("chat_state","thread=? AND k='update.visit' AND v=?",new String[]{id,peer.visitTask});
    }
    peer.peerOwner=null;
    peer.shutdown();
    sessions.changed();
    return false;
  }
  private boolean readyForQueue;

  private final Context app;
  private ShellActivity screen;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final androidx.lifecycle.LifecycleRegistry idle = new androidx.lifecycle.LifecycleRegistry(this);
  private boolean destroyed;
  private enum Launch { NEW, LOADING, READY, MOUNTED, FAILED }
  private Launch launch=Launch.NEW;
  private ShellActivity failureOwner;
  private volatile String launchPhase="new";
  private long launchStart;
  private final String launchSpan=SessionLog.span();
  void startupEvent(String phase,String status) {
    if(recoveryThread!=null || launchStart==0)return;
    SessionLog.startup(getPackageName(),versions==null?0:versions.code,launchSpan,phase,status,screen!=null,
        SystemClock.elapsedRealtime()-launchStart);
  }
  void layoutEvent(ChatScreen owner,String state,int count) {
    String role=owner==live?"live":owner==preview?"probe":"visit";
    String target=display!=null?"private":foreground?"window":"paused";
    String code="layout_"+role+"_"+target;
    android.util.Log.i("VivyRecovery",code+" "+state+" mounted="+count+
        " instance="+System.identityHashCode(owner));
    SessionLog.layout(getPackageName(),versions==null?0:versions.code,
        launchSpan+"/"+System.identityHashCode(owner),code,state,count,
        launchStart==0?0:SystemClock.elapsedRealtime()-launchStart);
  }
  private void loading(String phase){
    launchPhase=phase;
    startupEvent(phase,"start");
  }
  private void traceLaunch(String event) {
    android.util.Log.i("VivyLaunch",event+" phase="+launchPhase+" elapsedMs="+
        (SystemClock.elapsedRealtime()-launchStart)+" window="+(screen!=null));
  }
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
  volatile ViewerControl viewerControl;
  boolean visible(){return foreground;}
  java.lang.ref.WeakReference<RoomPort> roomWindow;
  Main deviceWindow() {
    if (visible() && !destroyed && recoveryThread==null) return this;
    RoomPort port=roomWindow==null?null:roomWindow.get();
    return instance!=null && (instance.foregroundAgents[0]==this || instance.foregroundAgents[1]==this) && port!=null && port.attachedHere() ? instance : null;
  }
  static boolean readingSource(String owner){
    Main main=instance;
    if(main==null || !main.visible())return false;
    for(Main agent:main.foregroundAgents) {
      RoomPort port=agent==null || agent.roomWindow==null?null:agent.roomWindow.get();
      if(port!=null && port.receivesOrders(owner) && port.attachedHere())return true;
    }
    return false;
  }
  static boolean reading(String id){
    Main main=instance;
    return main!=null && main.visible() && id.equals(main.thread);
  }
  private Intent pendingOutcome;

  void retryRoomReturn(Runnable restore) {
    ui.post(() -> {
      if (pendingOutcome == null && !isFinishing() && !isDestroyed()) restore.run();
    });
  }
  void outcomeIntent(Intent intent){
    if(intent==null)return;
    boolean widget=WidgetRoute.ACTION.equals(intent.getAction());
    if(widget ? !TaskWidget.accepts(this,intent) : TaskNotifications.destination(this,intent)==null)return;
    if(sessions!=null)sessions.cancelPendingNavigation();
    pendingOutcome=new Intent(intent.getAction(),intent.getData())
        .putExtra("ticket",intent.getStringExtra("ticket"))
        .putExtra("choose",widget && intent.getBooleanExtra("choose",false));
    openOutcome();
  }
  private void openOutcome(){
    if(pendingOutcome==null || !foreground || !readyForQueue || live==null || !live.checked)return;
    Intent intent=pendingOutcome;
    pendingOutcome=null;
    if(WidgetRoute.ACTION.equals(intent.getAction())){
      TaskWidget.open(this,intent);
      return;
    }
    String destination=TaskNotifications.destination(this,intent);
    if(destination==null)return;
    if(TaskNotifications.delegated(intent)){
      TaskNotifications.finish(this,intent,TaskNotifications.openSource(this,intent));
      return;
    }
    Boolean room=RoomOutcome.open(this,destination);
    boolean opened=Boolean.TRUE.equals(room);
    if(room==null && sessions.exists(destination)){
      pages.clear();
      sessions.open(destination);
      opened=true;
    }
    TaskNotifications.finish(this,intent,opened);
  }
  ShellActivity permissionWindow(){return visible() && !isFinishing() ? screen : null;}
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
  boolean stoppedInstallProbe(ChatScreen owner) {
    return owner == preview && running && busy && UpgradeJournal.checking(this)
        && !foreground && display == null && screen != null && !isDestroyed() && !isFinishing();
  }

  // A replacement can reach the first layout after the Activity has stopped.
  // Keep the same session and checks, but give Compose a resumed render target.
  boolean mountStoppedCheck(ChatScreen owner) {
    if (owner!=live || owner.checked || foreground || display!=null || screen==null ||
        screen.getLifecycle().getCurrentState()!=androidx.lifecycle.Lifecycle.State.CREATED ||
        isDestroyed() || isFinishing()) return false;
    releaseFrame();
    try {
      mountJobFrame();
      android.util.Log.i("VivyRecovery","Checking stopped window on private display");
      return true;
    } catch(RuntimeException unavailable) {
      restoreWindow();
      android.util.Log.w("VivyRecovery","Private check display unavailable");
      return false;
    }
  }
  boolean visitScheduled(String target) throws Exception {
    if (recovering(target) || foreground || running || busy || pages.getActive() || !sessions.available()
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
    SessionLog.start(getNoBackupFilesDir(),getPackageName(),
        () -> app.getPackageManager().getPackageInfo(app.getPackageName(),0).getLongVersionCode());
    display=new PreviewDisplay();
    android.content.res.Configuration config=new android.content.res.Configuration(getResources().getConfiguration());
    config.screenWidthDp=360; config.screenHeightDp=720;
    try {
      FrameLayout box=display.open(app,config);
      setBaseContext(box.getContext());
      if(frame==null)frame=new SessionFrame();
      box.addView(frame);
      if (preview != null) preview.resumeInstallLayout();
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
    failureOwner=null;
    if(launch==Launch.FAILED){ shutdown();return; }
    if(peer!=null || foregroundBusy() || running || busy || requests.hasWork() || gateway==null){
      try { runDetached(); }
      catch(RuntimeException failure){ shutdown(); }
    }
    else shutdown();
  }
  private boolean idleAfterMount;
  void releaseIdle(){
    idleAfterMount=false;
    if(agentScope!=null || foregroundBusy() || peer!=null || running || busy || requests.hasWork() || gateway==null)return;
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

  ComponentInstaller componentInstall;

  protected void onActivityResult(int code, int result, Intent intent) {
    if (componentInstall != null && componentInstall.result(code, result)) return;

    if (bridge.projects.route.result(this,code,result,intent)) return;
    if (bridge.authorization.route.result(this,code,result)) return;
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
          getString(R.string.vi_install_failed));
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
  Verification verification = new Verification(this);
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
    pages.saveWindow(state);
    state.putInt("device.install.next",skills.getDeviceInstall().getNextRequest());
    if(pendingOutcome!=null)state.putParcelable("outcome.pending",pendingOutcome);
    if(awaitingLogDestination)state.putString("diagnostic",logTicket);
    if (gateway != null) state.putString("modelWait", requests.recreation());
  }

  void attach(ShellActivity owner,Bundle state) {
    if(state!=null)skills.getDeviceInstall().restoreCursor(state.getInt("device.install.next"));
    releaseFrame();
    screen=owner;
    pages.readWindow(state);
    setBaseContext(owner);
    if(state!=null && pendingOutcome==null)pendingOutcome=state.getParcelable("outcome.pending");
    getWindow().setBackgroundDrawableResource(R.drawable.vi_window);
    SessionLog.start(getNoBackupFilesDir(),getPackageName(),
        () -> app.getPackageManager().getPackageInfo(app.getPackageName(),0).getLongVersionCode());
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
                if (!hasCandidate() && sessions.returnFromMedia()) return;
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
    if(frame==null)frame = new SessionFrame();
    frame.setBackgroundResource(R.drawable.vi_window);
    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    if (live==null && opening==null) {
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
    if (readyForQueue) owner.restoreCapture();
  }
  private void start(Bundle state){
    if(launch!=Launch.NEW){bindLaunch();return;}
    launchStart=SystemClock.elapsedRealtime();
    launch=Launch.LOADING;
    loading("versions");
    traceLaunch(state==null?"open":"recreate");
    if (state != null) tasks.recreation = state.getString("modelWait");
    workspace.execute(() -> {
      try {
        versions = new Versions(this,recoveryThread);
        ConnectionFolder.restore(this);
        loading("scheduler");
        scheduler.open();
        Schedules.INSTANCE.open(versions.db);
        if(recoveryThread==null)Schedules.INSTANCE.restore(this);
        loading("attachments");
        attachments.open();
        loading("session");
        sessions.restore();
        if(recoveryThread==null)Schedules.INSTANCE.resumePeers(this);
        loading("workspace");
        space.open();
        space.currentProject();
        loading("builder");
        builder.refresh();
        runOnUiThread(() -> {
          if(destroyed)return;
          launch=Launch.READY;
          bindLaunch();
        });
      } catch (Exception error) {
        runOnUiThread(() -> {
          if(destroyed)return;
          launch=Launch.FAILED;
          startupEvent(launchPhase,"error");
          traceLaunch("failed "+error.getClass().getSimpleName());
          bindLaunch();
        });
      }
    });
  }

  // The job can load before a window exists. A closing window must not consume readiness.
  private void bindLaunch(){
    if(destroyed || isFinishing())return;
    if(launch==Launch.READY) {
      loading("mount");
      traceLaunch("ready");
      startSession();
    } else if(launch==Launch.FAILED){
      if(screen==null){shutdown();return;}
      if(failureOwner==screen || !foreground)return;
      ShellActivity owner=screen;
      failureOwner=owner;
      DialogStyle.builder(this)
          .setTitle(getString(R.string.vi_start_failed))
          .setMessage(getString(R.string.vi_storage_unavailable))
          .setPositiveButton(getString(R.string.vi_retry), (dialog, which) -> {
            if(screen==owner){shutdown();owner.recreate();}
          })
          .setNegativeButton(getString(R.string.vi_close), (dialog, which) -> owner.finish())
          .setOnCancelListener(dialog -> owner.finish())
          .show();
    }
  }

  private FrameLayout opening;
  private android.animation.ValueAnimator openingExit;

  // A private display, a detached tree and a root pre-draw are not a visible
  // chat. Recheck the child and window after draw before removing the cover.
  private final class SessionFrame extends FrameLayout {
    private View presented;
    SessionFrame(){super(Main.this);}
    @Override protected void onDetachedFromWindow(){
      presented=null;
      super.onDetachedFromWindow();
    }
    @Override protected boolean drawChild(Canvas canvas,View child,long time) {
      boolean more=super.drawChild(canvas,child,time);
      if(child!=presented && live!=null && child==live.view && Main.this.visible() && display==null
          && child.isShown() && child.getWidth()>0 && child.getHeight()>0) {
        presented=child;
        final ShellActivity window=screen;
        post(()->{
          if(presented!=child)return;
          if(destroyed || screen!=window || !Main.this.visible() || display!=null || live==null ||
              child!=live.view || !child.isShown() || child.getParent()!=this || isFinishing()) {
            presented=null;
            return;
          }
          setBackgroundColor(Color.WHITE);
          startupEvent("presented","ok");
          revealSession();
        });
      }
      return more;
    }
  }

  private void revealSession() {
      final FrameLayout stage=opening;
      if(stage==null || openingExit!=null || launch!=Launch.MOUNTED)return;
      traceLaunch("firstLayout");
      startupEvent("layout","ok");
      if (!foreground || isFinishing() || isDestroyed()) return;
      if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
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
  }

  private void dismissOpening() {
    android.animation.ValueAnimator exit = openingExit;
    openingExit = null;
    if (exit != null) exit.cancel();
    if (opening == null) return;
    frame.removeView(opening);
    opening = null;
  }

  private volatile boolean foreground;
  volatile long foregroundEpoch;

  private void startSession() {
    if (isDestroyed() || isFinishing()) return;
    try {
      gateway = new Gateway(this);
      local = new LocalRuntime(this);
      if ("Running".equals(task.optString("status"))) tasks.finishTask("Interrupted");
      restart();
      launch=Launch.MOUNTED;
      if (foreground) Updates.watch(this);
      space.sync(false);
    } catch (Exception e) {
      if(launch==Launch.MOUNTED){traceLaunch("postMount "+e.getClass().getSimpleName());return;}
      launch=Launch.FAILED;
      startupEvent("mount","error");
      traceLaunch("mountFailure "+e.getClass().getSimpleName());
      if(screen==null){shutdown();return;}
      failureOwner=screen;
      if(opening!=null){
        opening.bringToFront();
        android.widget.TextView line=(android.widget.TextView)opening.getChildAt(1);
        line.setText(R.string.vi_start_failed);
        android.widget.Button restoreButton=new android.widget.Button(this);
        restoreButton.setText(R.string.vi_restore_title);
        restoreButton.setOnClickListener(v -> recover());
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-2,-2,android.view.Gravity.BOTTOM|android.view.Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin=(int)(24*getResources().getDisplayMetrics().density);
        opening.addView(restoreButton,lp);
      }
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
        startupEvent(live!=null && !live.fault.isEmpty()?"screen":"worker","error");
        android.util.Log.w("VivyRecovery","Startup check failed: "+
            (live!=null && !live.fault.isEmpty()?"screen":"worker")+
            " foreground="+foreground+" private="+(display!=null));
        if (activation.failed(fault)) return;
        long safe = Long.parseLong(versions.get("healthy", "0"));
        if (safe != 0 && safe != versions.id) {
          if (screen == null) return;
          if (launch == Launch.MOUNTED) dismissOpening();
          String[] options = {getString(R.string.vi_recover_installed), getString(R.string.vi_last_working)};
          DialogStyle.builder(this)
              .setTitle(getString(R.string.vi_restore_title))
              .setItems(options, (dialog, index) -> restore(index == 0 ? -1 : safe, options[index]))
              .show();
        } else recover();
      } else if (live.checked && agent.checked() && live.fault.isEmpty() && agent.fault().isEmpty()) {
        startupEvent("worker","ok");
        if (activation.ready()) return;
        long healthy = versions.id;
        workspace.execute(() -> {
          if (versions.id == healthy) versions.put("healthy", Long.toString(healthy));
        });
        if (screen != null) screen.restoreCapture();
        tasks.ready();
        readyForQueue=true;
        if (recoveryThread==null) {
          TaskWidget.refresh(this);
          try { RoomExecution.INSTANCE.restore(this); }
          catch (Exception unavailable) { /* Keep the original lease for the next mount. */ }
        }
        if(recoveryThread!=null) {
          live.retireWorkerSurface();
          sessions.changed();
        }
        TaskWidget.refresh(this);
        pages.restoreWindowPage(pendingOutcome!=null);
        UpgradeDestination.resume(this,pendingOutcome!=null);
        if(pendingOutcome!=null) openOutcome();
        else if(foreground && !running && !busy) sessions.restoreVisit();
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
    dialog(title, detail, getString(R.string.vi_allow), yes, no);
  }

  void dialog(String title, String detail, String action, Runnable yes, Runnable no) {
    if(screen==null){no.run();return;}
    DialogStyle.builder(this)
        .setTitle(title)
        .setMessage(detail)
        .setNegativeButton(getString(R.string.vi_cancel), (d, w) -> no.run())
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
      message(getString(R.string.vi_apply_failed));
      workspaces.abort();
    }
  }

  private void restore(long id, String target) {
    dialog(
        getString(R.string.vi_restore_confirm),
        getString(id == -1 ? R.string.vi_recover_keep : id == 0 ? R.string.vi_restore_reset : R.string.vi_restore_data, target),
        getString(R.string.vi_restore),
        () -> {
          try {
            if (id == -1) versions.recoverInstalled();
            else versions.restore(id);
            if(launch==Launch.FAILED){
              ShellActivity owner=screen;
              shutdown();
              if(owner!=null)owner.recreate();
            }else restart();
          } catch (Exception e) {
            message(getString(R.string.vi_restore_failed));
            recover();
          }
        }, () -> {});
  }

  void recover() {
    if(screen==null){shutdown();return;}
    if(launch==Launch.MOUNTED)dismissOpening();
    try {
      JSONArray rows = versions.history();
      String[] items = new String[rows.length() + 2];
      items[0] = getString(R.string.vi_recover_installed);
      items[items.length - 1] = getString(R.string.vi_fresh);
      java.text.DateFormat date = java.text.DateFormat.getDateTimeInstance(
          java.text.DateFormat.MEDIUM, java.text.DateFormat.MEDIUM,
          getResources().getConfiguration().getLocales().get(0));
      for (int i = 0; i < rows.length(); i++) {
        JSONObject r = rows.getJSONObject(i);
        String title = r.optString("title").trim();
        if (title.matches("Restored #[0-9]+") || title.equals("Restored local interface"))
          title = getString(R.string.vi_restored_revision);
        if (title.startsWith("Native build ")) title = getString(R.string.vi_native_build, title.substring(13));
        if (title.isEmpty()) title = getString(R.string.vi_local_revision);
        items[i + 1] = title + "\n" + date.format(new java.util.Date(r.getLong("time")));
      }
      DialogStyle.builder(this)
          .setTitle(getString(R.string.vi_restore_title))
          .setNegativeButton(getString(R.string.vi_cancel), null)
          .setItems(items, (d, i) -> restore(i == 0 ? -1 : i == items.length - 1 ? 0 : rows.optJSONObject(i - 1).optLong("id"), items[i]))
          .show();
    } catch (Exception e) {
      message(getString(R.string.vi_revisions_unavailable));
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

  private Runnable calendarReturn;

  void calendarLaunched() {
    String origin = thread;
    long page = pages.getGeneration();
    long visit = foregroundEpoch;
    long sent = android.os.SystemClock.elapsedRealtime();
    calendarReturn = () -> {
      if (foregroundEpoch == visit + 1 && page == pages.getGeneration()
          && java.util.Objects.equals(origin, thread)
          && android.os.SystemClock.elapsedRealtime() - sent < 300000)
        pages.showCalendarReturn();
    };
  }

  protected void onResume() {

    foreground = true;
    if (componentInstall != null) componentInstall.resumed();
    Runnable returned = calendarReturn;
    calendarReturn = null;
    bindLaunch();
    restoreWindow();
    if (preview != null) preview.resumeInstallLayout();
    if(frame!=null && opening!=null)frame.invalidate();
    if (readyForQueue) {
      pages.restoreWindowPage(pendingOutcome!=null);
      UpgradeDestination.resume(this,pendingOutcome!=null);
    }
    openOutcome();
    if (requests != null) requests.protectTransfer();
    if (live != null) Updates.watch(this);
    if (readyForQueue) TaskWidget.refresh(this);
    if (returned != null) returned.run();
  }

  protected void onPause() {
    if (readyForQueue) UpgradeDestination.pause(this);
    standby.exit();
    foreground = false;
    foregroundEpoch++;
    pages.clearCalendarReturn();
    if (openingExit != null) dismissOpening();
    Updates.unwatch(this);

  }

  protected void onStop() {
    if (live != null) sessions.queueInput();
    if (gateway != null) Schedules.INSTANCE.resumePeers(this);

  }

  private void shutdown() {
    if(destroyed)return;
    destroyed=true;
    // A worker can outlive its Android job. On independent shutdown its
    // queue still belongs to the original host, never a replacement peer.
    Main owner=peerOwner;
    peerOwner=null;
    if(owner!=null && (owner.peer==this || owner.secondPeer==this) && !owner.destroyed)
      ui.post(()->{if((owner.peer==this || owner.secondPeer==this) && !owner.destroyed)owner.peerActive();});
    for(int i=0;i<foregroundAgents.length;i++){
      Main w=foregroundAgents[i];foregroundAgents[i]=null;if(w!=null)w.shutdown();
    }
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
