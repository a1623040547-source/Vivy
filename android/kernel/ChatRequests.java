package app.vivy.android;

import android.os.SystemClock;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

// Model calls may overlap. The UI, permission prompts, project edits and
// verification always belong to the foreground thread. Only the main thread
// may change ownership or publish a result.
final class ChatRequests {
  private final Main a;
  void stageSkill(JSONObject call,JSONObject spec,JSONObject result) {
    NativeCodex core=engines.get(a.thread);
    if(core!=null && core.task.equals(a.task.optString("taskId"))) {
      try { core.stageSkill(call,spec,result); }
      catch(JSONException malformed) { /* An unverified effect keeps its in-flight guard. */ }
    }
  }

  NativeCodex.Question question(String key) {
    NativeCodex core=engines.get(a.thread);
    NativeCodex.Question q=core==null?null:core.question;
    return q!=null && (core.task+"/"+q.item).equals(key) && !q.reply.isDone()?q:null;
  }

  private final Map<String,NativeCodex> engines = new HashMap<>();

  boolean projectOnce(String job,java.util.function.BooleanSupplier current,java.util.function.BiConsumer<String,JSONArray> add) {
    NativeCodex core=engines.get(a.thread);
    return core!=null && core.task.equals(job) && core.projectOnce(current,add);
  }

  CheckoutDirectory workingDirectory(String thread,String job) {
    NativeCodex core=engines.get(thread);
    return core!=null && core.task.equals(job) ? core.workingDirectory() : null;
  }

  NativeCodex.RetryWait retryWait(String taskId) {
    Call c=calls.get(a.thread);
    NativeCodex core=engines.get(a.thread);
    return c!=null && !c.cancelled && !c.ready && c.taskId.equals(taskId)
        && core!=null && core.task.equals(taskId) ? core.retryWait : null;
  }

  boolean canSteer() {
    NativeCodex core=engines.get(a.thread);
    Call c=calls.get(a.thread);
    return a.running && core!=null && core.task.equals(a.task.optString("taskId"))
        && (c==null || c.owns() && !c.cancelled && !c.waitingForUser) && core.canSteer();
  }

  String steerTarget() {
    return canSteer() ? engines.get(a.thread).steerTarget() : "";
  }

  boolean steer(String messageId,String text,java.util.function.Consumer<String> done) {
    if(!canSteer())return false;
    String owner=a.thread;
    NativeCodex engine=engines.get(owner);
    return engine.steer(messageId,text,status->{
      if("accepted".equals(status) && engines.get(owner)==engine) {
        try { engine.tools.installExcluded=a.sessions.steerDelivery(owner,engine.task,text); }
        catch(Exception failed) {
          if(owner.equals(a.thread))a.tasks.cancel();
          else {a.sessions.finishDetached(owner,engine.task,"Interrupted",null); drop(owner);}
          done.accept("uncertain");
          return;
        }
      }
      done.accept(status);
    });
  }

  private boolean protectedTransfer;
  private final android.os.Handler lifetime = new android.os.Handler(android.os.Looper.getMainLooper());
  private final Runnable endTransfer = this::endTransfer;
  private void endTransfer() {
    lifetime.removeCallbacks(endTransfer);
    if(protectedTransfer) a.stopService(new android.content.Intent(a,ModelTransfer.class));
    protectedTransfer=false;
    if(!a.isDestroyed() && !a.running && !hasWork() && !a.buildTip.getOccupied()) {
      Schedules.INSTANCE.done(a);
      a.releaseIdle();
    }
  }
  boolean hasWork(){return !calls.isEmpty();}
  private boolean transferring() {
    if(a.buildTip.getOccupied())return true;
    for(Call c:calls.values()) {
      NativeCodex engine=engines.get(c.thread);
      if(!c.ready && !c.cancelled && !c.waitingForUser && engine!=null &&
          engine.active() && engine.question==null) return true;
    }
    return false;
  }
  void protectTransfer() {
    if(!transferring()) { settleTransfer(); return; }
    lifetime.removeCallbacks(endTransfer);
    Schedules.INSTANCE.watch(a,90000L);
    if((protectedTransfer && ModelTransfer.active) || !a.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return;
    try {
      // Start only while visible. A quick response may finish before onStartCommand.
      protectedTransfer=a.startService(new android.content.Intent(a,ModelTransfer.class))!=null;
    } catch (RuntimeException unavailable) {
      android.util.Log.w("VivyCore","Background transfer unavailable: "+unavailable.getClass().getSimpleName());
    }
  }
  private void settleTransfer() {
    if(transferring())return;
    lifetime.removeCallbacks(endTransfer);
    lifetime.postDelayed(endTransfer,5000);
  }

  void stopEngine(String thread) {
    NativeCodex core = engines.remove(thread);
    if (core != null) core.close();
    if(engines.isEmpty()) settleTransfer();
  }
  private static final int MAX_PARKED = 4;
  private final ExecutorService pool = Executors.newFixedThreadPool(MAX_PARKED+1, r -> new Thread(() -> {
    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
    r.run();
  }, "VivyModel"));
  private final Map<String, Call> calls = new HashMap<>();


  ChatRequests(Main host) {
    a = host;
  }

  private final class Call {
    boolean preparedRuntime;
    final String thread = a.thread, taskId = a.task.optString("taskId");
    final boolean migrated = a.task.has("waitBuild");
    final String receipt;
    final String goal;
    final String roomOwner=a.task.optBoolean("roomForeground") ? "" : a.task.optString("roomOwner");
    final long base = a.versions.id;
    final JSONObject draft = a.versions.draft; // Versions replaces the snapshot on commit.
    final long started = SystemClock.elapsedRealtime();
    final int step = a.steps;
    final PromptCache profile = a.tasks.cache;
    Gateway transport = a.gateway.transport();
    final String revision = a.gateway.modelRevision();
    final AgentWorker worker = a.agent;
    final boolean plain;
    final Images.Attachment media;
    int generation = a.generation;
    NativeTools tools;
    boolean reviewed, reconnecting;
    boolean building;
    LocalBuild local;
    Verification checks;
    String project;
    Runnable completion;
    boolean parked, ready, waitingForUser;
    String preview = "";
    long received, detachedAttempt;
    volatile boolean cancelled;
    Gateway.Reply result;
    ModelFailure error;
    int attempts;



    Call(Images.Attachment attachment, String observation, String request) {
      goal = request;
      media = attachment;
      JSONObject cp = a.task.optJSONObject("checkpoint");
      receipt = observation;
      JSONObject work = cp == null ? null : cp.optJSONObject("work");
      plain =
          work != null
              && !work.optBoolean("active")
              && !work.optBoolean("outcomeReview") && !work.has("outcome")
              && !a.task.has("goalId")
              && !a.task.optBoolean("replying")
              && !a.task.has("originTaskId")
              && a.versions.changes().length() == 0;
    }

    boolean owns() {
      return thread.equals(a.thread)
          && taskId.equals(a.task.optString("taskId"))
          && generation == a.generation
          && a.agent == worker
          && !parked;
    }
  }

  String acceptedPlan() throws Exception {
    int source = a.task.optInt("executionPlanSeq");
    if (source == 0) {
      JSONObject link = new JSONObject(a.versions.get("workspace.link","{}"));
      if (!link.has("acceptedPlan") || !a.task.getString("taskId").equals(link.optString("recipient"))) return "";
      WorkspaceTransfer.active(link,a.thread,a.task.getString("taskId"),a.space.target().getString("path"));
      return link.getString("acceptedPlan");
    }
    if (source != a.task.getInt("historyEnd") || !a.thread.equals(a.task.getString("thread"))
        || !a.task.getString("targetId").equals(a.space.target().getString("id")))
      throw new IOException("Plan target changed");
    JSONObject plan = TurnStore.transcript(a.versions.db, a.thread, source, source).get(0);
    if (!"assistant".equals(plan.getString("role"))) throw new IOException("Missing plan");
    return plan.getString("text");
  }

  private String requestGoal() throws Exception {
    String request=a.task.optString("modelAssignment",a.task.getString("requirement"));
    String plan=acceptedPlan();
    return plan.isEmpty() ? request : request + "\n\n" + plan;
  }

  void start(Images.Attachment media, String observation, JSONArray extensions, boolean inspect) throws Exception {
    if (calls.containsKey(a.thread)) throw new IOException("Another request owns this chat");
    if (observation.length() > 16000) throw new IOException();
    JSONObject pending=a.sessions.creation(a.thread,a.task.getString("taskId"));
    if(pending!=null && !a.task.optBoolean("roomForeground")) {
      if(inspect || a.task.optBoolean("planMode") || a.task.optBoolean("readOnly") || a.task.optBoolean("draftQuestion"))
        throw new IOException("Workspace transfer requires the original access");
      a.busy=false;
      a.sessions.handoff(pending);
      return;
    }
    Call c = new Call(media,observation,requestGoal());
    c.tools=new NativeTools(a.access.automatic(),a.task.has("projectId"),
        inspect || a.task.optBoolean("readOnly") || a.task.optBoolean("draftQuestion"),
        a.task.optBoolean("planMode"),extensions);
    c.tools.noteOnly=c.tools.external && c.tools.checkout && !c.tools.planning &&
        !c.taskId.isEmpty() && c.taskId.equals(a.task.optString("localReviewJob"));
    if(a.task.has("roomOwner") && a.task.optBoolean("readOnly")) c.tools.restrictResearch();
    if(a.task.has("reviewPath")) c.tools.restrictReview(a.task.getString("reviewPath"));
    if(a.task.has("documentReply")) c.tools.documentReply();
    if(a.task.has("roomOwner")) c.tools.detachedWorkspace(a.task.optBoolean("roomForeground"));
    if(!a.task.has("roomOwner") || a.task.optBoolean("roomForeground")) c.tools.delegation(a.task.optBoolean("roomForeground"));
    if(a.task.optBoolean("roomForeground")){
      String owner=a.task.optString("roomOwner");
      TaskPreferences.describe(a,owner,c.tools.definitions);
      int slash=owner.indexOf('/');
      if(slash>0 && a.task.optString("roomReceipt").isEmpty() && !a.task.has("scheduledBy") &&
          !a.task.has("executionPlanSeq") && !a.task.optString("roomPersona").isEmpty() && a.skills.module(owner.substring(0,slash)) instanceof SideRoom room &&
          a.skills.module(room.getEntryMember()) instanceof RoomActionSource member){
        JSONObject spec=member.entryAction();
        if(member.getId().equals(spec.optString("member")) && member.getActions().contains(spec.optString("action")))
          c.tools.bindRoomAction(spec);
      }
    }
    if(c.tools.checkout && !c.tools.external)c.tools.gitReview=a.task.optJSONObject("gitReview");
    if(!a.task.has("projectId")) c.tools.buildContext=Delivery.describe(a,a.builder.capabilities(),null)
        .put("draftChanges",a.versions.changes().length()).toString();
    c.tools.installExcluded=InstallScope.held(a.task);
    c.tools.workspace=a.sessions.context();
    if(!a.access.full() || !c.tools.checkout || a.task.has("roomOwner"))c.tools.workspace.remove("brief");
    if(c.tools.external)c.tools.directory=c.tools.workspace.getString("root");
    if(a.task.has("roomOwner") && !a.task.optBoolean("roomForeground") && c.tools.external
        && c.tools.checkout && c.tools.workspace.optString("path").startsWith("/local/") && c.tools.directory.isEmpty()){
      RoomOrders.Order author=new RoomOrders(a.versions.db).byJob(c.taskId);
      if(author!=null && "accepted".equals(author.state) && new JSONObject(author.source).has("slot"))
        c.tools.offerReview();
    }
    String target=a.task.optString("targetId");
    if(target.startsWith(WorkspacePath.HOST+"/"))c.tools.directory=target.substring(WorkspacePath.HOST.length()+1);
    calls.put(c.thread, c);
    submit(c);
  }

  private void submit(Call c) {
    if (c.cancelled || calls.get(c.thread) != c || a.isDestroyed()) return;
    c.received = 0;
    c.attempts++;
    if (c.owns()) TaskActivity.request(a, c.attempts, c.goal.length(), SystemClock.elapsedRealtime());
    else c.detachedAttempt = SystemClock.elapsedRealtime();
    String goal = c.goal;
    NativeCodex current = engines.get(c.thread);
    if (current != null && (!current.task.equals(c.taskId) || !current.active()
        || current.tools.workspaceRead!=c.tools.workspaceRead || current.tools.checkout!=c.tools.checkout || current.tools.external!=c.tools.external
        || current.tools.researchOnly!=c.tools.researchOnly || current.tools.noteOnly!=c.tools.noteOnly || current.tools.planning!=c.tools.planning || !current.tools.directory.equals(c.tools.directory))) stopEngine(c.thread);
    NativeCodex core = engines.computeIfAbsent(c.thread, key -> new NativeCodex(a,c.taskId,waitId(),c.tools));
    protectTransfer();
    core.tools.installExcluded=c.tools.installExcluded;
    core.tools.buildContext=c.tools.buildContext;
    core.tools.gitReview=c.tools.gitReview;
    core.tools.workspace=c.tools.workspace;
    core.requireWait=c.reconnecting || (core!=current && c.migrated);
    if(c.reconnecting)core.takeReply(current);
    long queued=SystemClock.elapsedRealtime();
    pool.execute(
        () -> {
          if (c.cancelled) return;
          try {
            if (core.needsLaunch() && !c.preparedRuntime) {
              try { ComponentInputs.runtime(a); }
              catch (ComponentInputs.Missing missing) {
                a.runOnUiThread(() -> {
                  if (c.cancelled || calls.get(c.thread) != c || a.isDestroyed()) return;
                  c.preparedRuntime = true;
                  java.util.function.BooleanSupplier stillOwned = () -> !c.cancelled && calls.get(c.thread) == c
                      && !a.isDestroyed() && c.owns() && c.revision.equals(c.transport.modelRevision());
                  ComponentInstaller.request(a, app.vivy.components.ComponentCache.Role.RUNTIME, stillOwned, ok -> {
                    if (ok && stillOwned.getAsBoolean()) submit(c);
                    else receive(c, null, new ModelFailure("runtime_missing"));
                  });
                });
                return;
              }
            }
            core.launchStage("room_pool",queued);
            Gateway.Reply reply = core.turn(TaskPreferences.augment(a,c.thread,c.taskId,c.roomOwner,goal),c.receipt,c.draft,c.media,c.transport,c.revision,
                text -> a.runOnUiThread(() -> {
                  if (!c.cancelled && calls.get(c.thread)==c && c.owns()) TaskActivity.note(a,text);
                }), text -> a.runOnUiThread(() -> {
                  if (c.cancelled || calls.get(c.thread)!=c) return;
                  c.preview = text;
                  if (c.owns()) a.live.streaming(TurnStore.seq(a.task),text);
                }));
            a.runOnUiThread(() -> receive(c, reply, null));
          } catch (Exception error) {
            a.runOnUiThread(() -> {
              if(c.cancelled || calls.get(c.thread)!=c || a.isDestroyed())return;
              // Parked calls retain the original engine and proof. Only the
              // matching worker can check workspace ownership at delivery.
              receive(c,null,error);
            });
          }
        });
  }

  // A human step retains the same worker and model profile as an in-flight model call.
  void holdForUser() {
    if (!a.running || !a.busy || calls.containsKey(a.thread)) throw new IllegalStateException();
    Call c = new Call(null,"{}","");
    c.waitingForUser = true;
    calls.put(c.thread, c);
    a.sessions.changed();
  }

  boolean waitingForUser() {
    Call c = calls.get(a.thread);
    return c != null && c.waitingForUser && c.owns();
  }

  void releaseUserStep() {
    if (!waitingForUser()) throw new IllegalStateException();
    calls.remove(a.thread);
    a.sessions.changed();
  }

  // Saved instance state identifies one already checkpointed model wait.
  // No connection material, request body or tool arguments enter the Bundle.
  private String waitId() {
    try {
      // Preserve the original wait key, never substitute a new request for a
      // missing proof. NativeCodex also checks history and workspace revision.
      JSONArray identity = new JSONArray().put(a.task.optLong("waitBuild",a.versions.code))
          .put(a.task.optLong("waitBase",a.versions.id))
          .put(a.thread).put(a.task.getString("taskId"))
          .put(a.gateway.modelRevision());
      return Gateway.hash(identity.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    } catch (Exception invalid) { return ""; }
  }

  String recreation() {
    Call c=calls.get(a.thread);
    if (c==null || !c.owns() || !a.running || !a.busy || c.media!=null || c.waitingForUser
        || a.hasCandidate() || a.task.optBoolean("sentMedia") || a.task.optBoolean("manual")
        || a.task.has("distributionTarget") || a.task.has("inFlightOp")
        || !a.task.has("checkpoint")
        || !c.revision.equals(a.gateway.modelRevision()) || c.base!=a.versions.id) return null;
    return waitId();
  }

  boolean deliveryUnknown(String job) {
    if(job.isEmpty() || !job.equals(a.task.optString("taskId")) ||
        !"Interrupted".equals(a.task.optString("status")))return false;
    String token=waitId();
    return !token.isEmpty() && NativeCodex.pendingPost(a.getSharedPreferences("native_wait",0),token);
  }

  boolean restoring(String saved) {

    String token=waitId();
    var waits=a.getSharedPreferences("native_wait",0);
    if(token.isEmpty() || NativeCodex.pendingPost(waits,token))return false;
    String proof=waits.getString(token,"");
    if(proof.isEmpty() || proof.startsWith(SkillDelivery.PREFIX)) {
      try {
        JSONObject marker=proof.isEmpty() ? a.task.getJSONObject("skillCall").getJSONObject("outbox")
            : new JSONObject(proof.substring(SkillDelivery.PREFIX.length()));
        if(marker.has("application") ? !LocalApplications.confirms(a,marker,token)
            : !SkillDelivery.matches(a.task,marker,token,a.thread,a.access.epoch(),a.skills.getLibrary().bindings()))
          return false;
      } catch(Exception invalid) { return false; }
    }
    return (saved==null || saved.equals(token)) && "Interrupted".equals(a.task.optString("status"))
        && a.task.has("checkpoint") && !a.task.has("inFlightOp") && !a.task.optBoolean("userStopped")
        && !a.task.has("distributionTarget") && !a.task.optBoolean("sentMedia")
        && !a.task.optBoolean("manual");
  }

  // Keep the compiler service and one receipt attached to the original
  // worker. Never run a command bridge in another conversation.
  private void holdBuild(Call c) {
    c.building=true;
    c.ready=false;
    c.result=null;
    c.preview="";
    c.project=a.space.project(c.thread);
    calls.put(c.thread,c);
  }

  // Register only after the input has been frozen. While the service runs
  // it needs neither the visible conversation nor its workspace.
  final class DetachedCheck {
    private final Call owner = new Call(null,"{}","");
    DetachedCheck() { holdBuild(owner); }
    boolean active() {
      return !owner.cancelled && !a.isDestroyed() && calls.get(owner.thread)==owner;
    }
    void finish(Runnable receipt) { completeBuild(owner,receipt); }
  }

  DetachedCheck holdCheck() {
    return a.running && a.busy && !calls.containsKey(a.thread) ? new DetachedCheck() : null;
  }

  void holdCompilation() {
    Call c=new Call(null,"{}","");
    c.local=a.builder.device;
    c.checks=a.verification;
    holdBuild(c);
  }

  void compiled(String owner,LocalBuild device,int result,android.content.Intent response) {
    Call c=calls.get(owner);
    if(c!=null && c.local==device) completeBuild(c,()->c.local.result(result,response));
  }

  private void completeBuild(Call c,Runnable result) {
    if(c.cancelled || calls.get(c.thread)!=c || c.ready || a.isDestroyed())return;
    c.completion=result;
    c.ready=true;
    if(c.owns() && a.live.checked) deliver(c);
    else {
      a.sessions.changed();
      if(c.parked)Schedules.INSTANCE.resumePeers(a);
    }
    settleTransfer();
  }

  boolean buildReady(String thread) {
    Call c=calls.get(thread);
    return c!=null && c.building && c.parked && c.ready;
  }

  void saveBuild() throws Exception {
    Call c=calls.get(a.thread);
    if(c==null || !c.building || !c.owns())return;
    // Only the saved copy carries a recovery marker. Never replay a transfer
    // or installer callback, even when the same version is requested twice.
    JSONObject wait=new JSONObject().put("key",waitId()).put("project",c.project)
        .put("draft",a.versions.get("draft","")).put("base",c.base);
    a.versions.put("task",new JSONObject(a.task.toString()).put("buildWait",wait).toString());
    a.versions.db.execSQL("INSERT OR REPLACE INTO chat_state VALUES(?,'update.visit',?)",
        new Object[]{c.thread,c.taskId});
  }

  boolean recoverBuild() {
    JSONObject wait=a.task.optJSONObject("buildWait");
    if(wait==null || !"Interrupted".equals(a.task.optString("status")))return false;
    a.task.remove("buildWait");
    a.versions.put("task",a.task.toString());
    try {
      if(a.task.optBoolean("userStopped") || a.task.optBoolean("manual") || a.task.optBoolean("sentMedia")
          || !a.task.has("checkpoint") || !a.gateway.ready() || !a.access.automatic()
          || wait.optString("key").isEmpty() || !waitId().equals(wait.getString("key"))
          || wait.getLong("base")!=a.versions.id || !a.thread.equals(a.task.getString("thread"))
          || !a.space.project(a.thread).equals(wait.getString("project"))
          || !a.versions.get("draft","").equals(wait.getString("draft")))return false;
      if(a.task.has("distributionTarget")) {
        JSONObject paused=new JSONObject(a.task.toString()).put("status","Paused");
        if(!TurnStore.pausedUpdate(paused))return false;
        TurnStore.record(a.versions,a.thread,paused,a.versions.get("draft",""));
      }
      a.tasks.resumeTurn(a.task.getString("taskId"));
      return a.running;
    }catch(Exception stale){return false;}
  }

  boolean canPark() {
    Call c = calls.get(a.thread);
    return c != null
        && c.owns()
        && (c.media == null || c.media.consumed)
        && a.running
        && a.busy
        && !a.hasCandidate()
        && calls.size() <= MAX_PARKED;
  }

  // Called after the conversation transfer has committed, while the old
  // worker is still attached. Detached workers have no usable command bridge.
  void leave(String previous) {
    Call c = calls.get(previous);
    if (c == null || c.worker != a.agent) return;
    if(c.local!=null) {
      a.builder.device=new LocalBuild(a);
      a.verification=new Verification(a);
    }
    c.parked = true;
    a.bridge.authorization.cancel();
    a.agent = null;
    a.running = false;
    a.busy = false;
  }

  String state(String thread) {
    Call c = calls.get(thread);
    NativeCodex core=engines.get(thread);
    return c == null ? null : c.waitingForUser || (core!=null && core.question!=null) ? "Waiting" : c.ready ? "Ready" : "Running";
  }

  AgentWorker rejoin() throws Exception {
    Call c = calls.get(a.thread);
    if (c == null || !c.parked) return null;
    if (!c.taskId.equals(a.task.optString("taskId"))
        || c.base != a.versions.id
        || c.building && !c.project.equals(a.space.project(c.thread))
        || c.local!=null && !UpgradeJournal.digest(c.draft).equals(a.versions.draftDigest())
        || !c.revision.equals(c.transport.modelRevision())) {
      drop(a.thread);
      TurnStore.interrupted(a.versions, a.thread, a.task);
      return null;
    }
    if(c.building)a.task.remove("buildWait");
    if(c.local!=null) {
      a.versions.draft=c.draft;
      a.builder.device=c.local;
      a.verification=c.checks;
      c.local.rejoin();
    }
    a.gateway.join(c.transport);
    c.parked = false;
    c.generation = a.generation;
    a.running = a.busy = a.authorized = true;
    a.steps = a.task.optInt("steps");
    a.tasks.cache = c.profile;
    a.live.event("resumed", true);
    if(c.building) {
      a.live.event("building",true);
      return c.worker;
    }
    if (!c.ready) a.live.streaming(TurnStore.seq(a.task), c.preview);
    JSONObject last = TaskTrace.last(a.task.optJSONArray("activity"));
    if(c.detachedAttempt==0 && !c.ready && !c.waitingForUser && last!=null && "prepare".equals(last.optString("kind")))
      c.detachedAttempt=c.started;
    if (c.detachedAttempt != 0) {
      TaskActivity.request(a, c.attempts, c.goal.length(), c.detachedAttempt);
      c.detachedAttempt = 0;
    } else a.live.publishActivity();
    return c.worker;
  }

  boolean onScreenReady() {
    Call c = calls.get(a.thread);
    if (c == null || !c.owns()) return false;
    if (c.ready) deliver(c);
    return true;
  }

  private void receive(Call c, Gateway.Reply reply, Exception error) {
    if (c.cancelled || calls.get(c.thread) != c || a.isDestroyed()) return;
    c.received = SystemClock.elapsedRealtime();
    c.result = reply;
    c.error = error == null ? null : ModelFailure.classify(error);
    c.ready = true;
    settleTransfer();
    if (c.owns()) {
      if (a.live.checked) deliver(c);
      return;
    }
    if (!c.parked) return;
    // A final text answer can be appended atomically without replaying
    // application scripts in a different chat. All other decisions, including
    // tools and clarifications, wait for the original worker and screen.
    JSONObject action = reply == null ? null : reply.action;
    if (c.plain
        && action != null
        && (!action.has("workspaceEdits") || action.optJSONObject("workspaceEdits").length()==0)
        && action.optString("op").matches("answer|chat")
        && action.opt("text") instanceof String
        && !action.optString("text").trim().isEmpty()
        && !action.optBoolean("cancel")
        && !action.optBoolean("unrelated")
        && c.revision.equals(c.transport.modelRevision())
        && c.base == a.versions.id
        && a.sessions.finishDetached(c.thread, c.taskId, "Answered", action.optString("text"), reply.usage, reply.finalPlan)) {
      drop(c.thread);
    }
    a.sessions.changed();
  }

  private void report(Call c) throws JSONException {
    JSONObject report =
        new JSONObject()
            .put("code", c.error == null ? "ok" : c.error.code)
            .put("step", c.step)
            .put("attempts", c.attempts)
            .put("millis", SystemClock.elapsedRealtime() - c.started);
    if (c.error != null && c.error.http > 0) report.put("http", c.error.http);
    a.task.put("callReport", report);
  }

  // Run only in the foreground, after checkpointing. Use the same scoped,
  // revision-checked project transaction as an explicit project_edit.
  private void syncProject(Call c, JSONObject decision) throws Exception {
    JSONObject target=c.tools.workspace, current=a.space.target();
    if(!a.access.automatic() || c.tools.planning || c.cancelled || a.task.optBoolean("userStopped")
        || a.task.optBoolean("readOnly") || a.task.optBoolean("draftQuestion") || a.task.optBoolean("planMode")
        || !c.thread.equals(target.getString("session")) || current.optBoolean("unavailable")
        || !target.getString("id").equals(a.task.getString("targetId"))
        || !target.getString("id").equals(current.getString("id"))
        || !target.getString("path").equals(current.getString("path"))
        || !target.getString("revision").equals(current.getString("revision"))) throw new IOException();
    if(!decision.has("workspaceEdits"))return;
    boolean editing="project".equals(decision.optString("op")) && "edit".equals(decision.optString("action"));
    JSONArray changes=SourceTree.projectChanges(decision.getJSONObject("workspaceEdits"),
        c.tools.directory,editing ? decision.getJSONArray("changes") : null);
    JSONObject result=(JSONObject)a.bridge.call(false,new JSONObject().put("op","project")
        .put("action","edit").put("revision",target.getString("revision")).put("changes",changes));
    if(!result.optBoolean("saved"))throw new IOException();
    target.put("revision",result.getString("revision"));
    decision.remove("workspaceEdits");
    decision.put("checkoutRevision",result.getString("revision"));
  }

  private void deliver(Call c) {
    if (!c.owns() || !a.running || calls.get(c.thread) != c) return;
    if(c.building) {
      if(!c.ready || c.completion==null)return;
      calls.remove(c.thread);
      a.versions.put("task",a.task.toString());
      c.completion.run();
      return;
    }
    if (!c.revision.equals(c.transport.modelRevision()) || c.base != a.versions.id)
      c.error = new ModelFailure("changed");
    if(c.error!=null) {
      NativeCodex core=engines.get(c.thread);
      // One cold restart, only for a local handshake that never submitted user input.
      // A native wait instead requires the original request proof and its own recovery.
      boolean fresh=core!=null && core.retryBeforeInput() && "core_timeout".equals(c.error.code)
          && c.attempts==1 && c.step==1 && !c.migrated && !c.cancelled && !a.isDestroyed()
          && a.task.optBoolean("roomForeground") && RoomExecution.INSTANCE.resumable(a,a.task);
      if(core!=null && (fresh || (c.error.reconnectable() && core.canReconnect(waitId()))) && !c.reconnecting && c.media==null
          && !a.task.optBoolean("sentMedia") && !a.task.optBoolean("userStopped")
          && c.revision.equals(a.gateway.modelRevision())) {
        try {
          JSONObject here=a.sessions.context();
          if(here.optString("id").equals(c.tools.workspace.optString("id")) &&
              here.optString("revision").equals(c.tools.workspace.optString("revision"))) {
            c.transport=a.gateway.transport();
            c.preview="";
            c.ready=false;
            c.error=null;
            c.reconnecting=!fresh;
            if(fresh)SessionLog.of(a).event("dispatch","start","","core_timeout",0,c.attempts,0,0);
            a.live.streaming(TurnStore.seq(a.task),"");
            submit(c);
            return;
          }
        } catch(Exception unavailable){c.error=new ModelFailure("changed");}
      }
      if(core!=null)core.discardWait();
    }
    if(a.task.optBoolean("reviewInstalled")) {
      a.task.remove("reviewInstalled");
      a.task.remove("updateProvider");
    }
    if(c.error==null && !c.reviewed && !a.access.automatic()
        && "project".equals(c.result.action.optString("op")) && "edit".equals(c.result.action.optString("action"))) {
      if(c.waitingForUser)return;
      c.waitingForUser=true;
      a.access.review("Save changes to this project?",c.result.action.optString("changes"),
          ()->{
            c.waitingForUser=false;
            if(c.owns()){c.reviewed=true; deliver(c);}
          },()->{ if(c.owns() && calls.get(c.thread)==c)a.tasks.cancel(); });
      return;
    }
    try {
      JSONArray log = a.task.optJSONArray("activity");
      JSONObject last = log == null ? null : log.optJSONObject(log.length() - 1);
      if (last != null && "model".equals(last.optString("kind"))) {
        last.put("ms", Math.max(0, c.received - last.optLong("at", c.received)));
        if (c.error != null) last.put("reason", c.error.code);
      }
      report(c);

    } catch (JSONException invalid) {
      c.error = new ModelFailure("protocol");
    }
    if (c.error != null) retainPartial(c);
    calls.remove(c.thread);
    a.busy = false;
    if (c.error != null) {

      try {
        if("effort_unavailable".equals(c.error.code))
          a.sessions.clearStaleEffort(c.thread,a.task.optString("effortProfile"),a.task.optString("effort"));
        a.task.put("providerError",c.error.receipt());
      } catch(JSONException ignored){}
      a.tasks.finishTask("Provider failed");
      if (a.hasCandidate()) a.clearCandidate();
      a.live.event("failed", "");
      return;
    }
    try {
      try {
        c.profile.record(a, c.result.usage);
      } catch (Exception ignored) {
      }
      JSONObject decision = c.result.action;
      a.task.remove("finalPlanSeq");
      if (c.result.finalPlan) a.task.put("finalPlanSeq",a.sessions.count()+1);
      String op = decision.getString("op");
      if (!op.matches("[a-z][a-z0-9_]{0,47}")) throw new IOException();
      if (c.media != null && c.media.preview != null)
        a.outcomes.observed("attachment.send", c.media.source);
      if(op.equals("workspace_open")) {
        a.sessions.handoff(decision);
        return;
      }
      // Bind a follow-up delivery to this operation and the exact checkout shown to Core.
      a.task.remove("deliverySnapshot");
      if((op.equals("export_apk") || op.equals("install_update")) && c.draft==a.versions.draft
          && (!decision.has("workspaceEdits") || decision.getJSONObject("workspaceEdits").length()==0)
          && !a.task.has("projectId") && a.versions.changes().length()>0)
        a.task.put("deliverySnapshot", Distribution.revision(a)).put("snapshotOp",op);
      if(op.equals("install_update")) {
        a.task.put("updateCall",decision.remove("updateCall"));
        a.task.put("updateProvider",java.util.UUID.nameUUIDFromBytes(c.revision.getBytes("UTF-8")).toString());
      }
      a.task.getJSONArray("actions").put(op);
      String operation = op;
      if ("skill".equals(op) && decision.optString("namespace").matches("[a-z][a-z0-9_-]{0,47}")
          && decision.optString("action").matches("[a-z][a-z0-9_-]{0,47}"))
        operation += "." + decision.getString("namespace") + "." + decision.getString("action");
      a.task.put("inFlightOp", operation);
      TaskActivity.operation(a, operation.startsWith("skill.")
          ? operation : op, c.result.usage, decision);
      a.tasks.checkpoint(() -> {
        if(!c.owns() || !a.running || a.isDestroyed())return;
        a.busy = false;
        if(c.tools.external && c.tools.checkout) {
          try { syncProject(c,decision); }
          catch(Exception invalid) {
            stopEngine(c.thread);
            a.tasks.finishTask("Interrupted");
            boolean zh=a.task.optString("requirement").matches("(?s).*[\\u3400-\\u9fff].*");
            a.live.event("failed",zh ? "无法同步工作副本。请检查工程版本、文件范围和访问权限。"
                : "Could not sync the checkout. Check the revision, file scope and access.");
            return;
          }
        }
        if(op.equals("project") && decision.optString("action").matches("export|install")) {
          a.busy=true;
          java.util.function.Consumer<JSONObject> done=receipt->{
            if(!c.owns() || !a.running || a.isDestroyed())return;
            a.busy=false;
            try {
              receipt.put("revision",c.tools.workspace.optString("revision"));
              decision.put("receipt",receipt);
              a.agent.event("decision",decision);
            } catch(Exception invalid){a.tasks.finishTask("Interrupted");}
          };
          if("install".equals(decision.optString("action")) && InstallScope.held(a.task)) {
            done.accept(new JSONObject().put("error","Installation is on hold by user request. No installer invoked."));
            return;
          }
          boolean installing="install".equals(decision.optString("action"));
          if(!installing)holdBuild(c);
          java.util.function.Consumer<JSONObject> result=installing ? done :
              receipt->completeBuild(c,()->done.accept(receipt));
          try {a.space.deliverCurrent(c.tools.workspace,installing,result);}
          catch(Exception stale){result.accept(new JSONObject().put("error","Check project revision and access."));}
        } else a.agent.event("decision", decision);
      });
    } catch (Exception invalid) {
      a.tasks.finishTask("Interrupted");
      boolean zh = a.task.optString("requirement").matches("(?s).*[\\u3400-\\u9fff].*");
      a.live.event("failed", zh ? "无法提交本次模型操作。" : "The model action could not be delivered.");
    }
  }

  private void retainPartial(Call c) {
    if (c.preview.isBlank() || !c.owns()) return;
    TurnStore.publish(a,c.thread,TurnStore.seq(a.task),c.taskId,"partial-"+java.util.UUID.randomUUID(),c.preview);
    c.preview = "";
  }

  void cancelCurrent() {
    Call c = calls.get(a.thread);
    if (c != null && !c.parked) { retainPartial(c); drop(c.thread); }
  }

  void drop(String thread) {
    NativeCodex core=engines.get(thread);
    stopEngine(thread);
    if(core!=null)core.discardWait();
    Call c = calls.remove(thread);
    settleTransfer();
    if (c == null) return;
    if (c.waitingForUser) a.skills.abandon(thread);
    if(c.local!=null)c.local.clear();
    c.cancelled = true;
    c.transport.cancelled = true;
    if (c.parked) c.worker.destroy();
    HttpsURLConnection conn = c.transport.connection;
    if (conn != null) new Thread(conn::disconnect).start();
    a.sessions.changed();
  }

  void disconnect() {
    for (String thread:new ArrayList<>(calls.keySet())) {
      Call c=calls.get(thread);
      if (c.parked) {
        a.sessions.finishDetached(thread,c.taskId,"Interrupted",null);
        drop(thread);
      }
    }
    if (a.running && !a.task.optBoolean("manual")) {
      a.tasks.finishTask("Interrupted");
      a.tasks.cancel();
    }
  }

  void close() {
    for (String id : new ArrayList<>(calls.keySet())) drop(id);
    for (String id : new ArrayList<>(engines.keySet())) stopEngine(id);
    endTransfer();
    pool.shutdownNow();
  }
}
