package app.vivy.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.nio.charset.StandardCharsets;
import java.util.TreeSet;
import java.util.UUID;
import org.json.*;

/** Private installation journal. Only the originating task may run the saved checks. */
final class UpgradeJournal {
  private static final String KEY = "upgrade";

  static JSONObject latest(Main a) {
    return InstallReceipts.read(a, null);
  }

  static JSONObject receipt(Main a, String taskId) {
    return taskId == null || taskId.isEmpty() ? null : InstallReceipts.read(a, taskId);
  }

  static JSONObject issue(Main a, String digest, long version) throws Exception {
    ProductContract.verifyHost(a.getPackageName());
    JSONObject ticket = new JSONObject()
        .put("id", UUID.randomUUID().toString())
        .put("target", a.getPackageName())
        .put("build", version)
        .put("source", digest);
    a.task.put("acceptance", AcceptanceLedger.create(a, ticket)).put("transfer", ticket);
    return ticket;
  }

  static void requested(Main a) throws Exception {
    JSONObject ticket = a.task.getJSONObject("transfer");
    if (!a.thread.equals(a.task.getString("thread"))
        || !a.getPackageName().equals(ticket.getString("target"))) throw new SecurityException();
    a.task.put("status", "Awaiting install");
    a.versions.db.beginTransaction();
    try {
      InstallReceipts.save(a.versions.db, a.task,
          ticket.getLong("build"), "requested", "Awaiting install", "");
      a.versions.put("task", a.task.toString());
      a.versions.db.setTransactionSuccessful();
    } finally {
      a.versions.db.endTransaction();
    }
  }

  static void blocked(Main a, String reason) {
    try {
      if (!a.thread.equals(a.task.getString("thread")) || a.task.optBoolean("exportOnly")) return;
      JSONObject ticket = a.task.optJSONObject("transfer");
      if (ticket != null && !a.getPackageName().equals(ticket.optString("target"))) return;
      InstallReceipts.save(a.versions.db, a.task,
          ticket == null ? 0 : ticket.optLong("build"), "blocked", "Paused", reason);
    } catch (Exception unavailable) {
      a.evidence = "Unable to save the installation receipt.";
    }
  }

  // The APK packer and the phone can serialize the same source map in different orders.
  static String digest(JSONObject source) throws Exception {
    TreeSet<String> paths = new TreeSet<>();
    source.keys().forEachRemaining(paths::add);
    JSONArray entries = new JSONArray();
    for (String path : paths) entries.put(path).put(source.getString(path));
    return Gateway.hash(entries.toString().getBytes(StandardCharsets.UTF_8));
  }

  static void prepare(Main a, int session) throws Exception {
    Versions v = a.versions;
    if (a.task.optString("taskId").isEmpty()) a.task.put("taskId", UUID.randomUUID().toString());
    if (!a.thread.equals(a.task.optString("thread"))) throw new SecurityException();
    JSONObject ticket = a.task.getJSONObject("transfer");
    String target = a.getPackageName();
    long version = ticket.getLong("build");
    if (!target.equals(ticket.getString("target")) || version != LocalBuild.nextCode(a))
      throw new SecurityException("Target changed");
    String source = digest(v.draft);
    if (!ticket.getString("source").equals(source)) throw new SecurityException("Workspace changed");
    JSONObject brief = a.task.getJSONObject("acceptance");
    if (!ticket.getString("id").equals(brief.getString("id"))
        || !target.equals(brief.getString("package")) || version != brief.getLong("build")
        || !source.equals(brief.getString("source"))) throw new SecurityException();
    JSONObject saved = new JSONObject(a.task.toString())
        .put("installedCriteria", AcceptanceLedger.labels(brief))
        .put("acceptanceId", brief.getString("id"))
        .put("liveChecks", a.task.optJSONArray("requestLiveChecks"));
    JSONObject journal =
        new JSONObject()
            .put("previousBuild",v.code)
            .put("session", session)
            .put("apkSha256", a.task.getString("apkSha256"))
            .put("base", v.id)
            .put("target", target)
            .put("state", session < 0 ? "permission" : "submitted")
            .put("taskId", a.task.getString("taskId"))
            .put("task", saved)
            .put("source", source)
            .put("version", version)
            .put("created", System.currentTimeMillis());
    {
      PackageInfo candidate = a.getPackageManager().getPackageArchiveInfo(
          a.builder.ready.toString(), PackageManager.GET_SIGNING_CERTIFICATES);
      if (candidate == null || !target.equals(candidate.packageName)
          || candidate.getLongVersionCode() != version) throw new SecurityException("Wrong APK");
      PackageInfo installed = Updates.installed(a);
      String signer = Updates.certificate(candidate);
      if (!DeviceSigner.owns(a,a.builder.ready)) throw new SecurityException("Unapproved signing identity");
      AppIdentity.requireUpdate(installed.packageName, candidate.packageName,
          installed.getLongVersionCode(), version, Updates.certificate(installed), signer);
      journal.put("signer", signer);
    }
    v.db.beginTransaction();
    try {
      JSONObject active = read(v.db, KEY);
      // Permission -> submission is a continuation of the same ticket only.
      if (active.optString("state").matches("permission|submitted|approval|confirming|installed|checking")
          && active.optLong("version") >= v.code
          && !(session >= 0 && "permission".equals(active.optString("state"))
              && ticket.getString("id").equals(active.getJSONObject("task").getJSONObject("transfer").optString("id"))
              && a.thread.equals(active.getJSONObject("task").getString("thread"))
              && a.task.getString("taskId").equals(active.optString("taskId"))))
        throw new IllegalStateException("An installation is already pending");
      AcceptanceLedger.save(v.db, a.thread, brief);
      v.put(KEY, journal.toString());
      a.task.put("status", "Installing");
      v.put("task", a.task.toString());
      InstallReceipts.record(v.db, journal, "Installing");
      TaskHistory.record(v.db, a.thread, a.task);
      TurnStore.status(v.db, a.thread, a.task.getString("taskId"), "Installing");
      // Preserve a resumable local draft if Android rejects the installation.
      if (a.task.has("checkpoint") && !a.task.has("skillImport"))
        v.put(
            "unfinished",
            new JSONObject()
                .put("base", v.id)
                .put("thread", a.thread)
                .put("checkpoint", a.task.getJSONObject("checkpoint"))
                .put("draft", v.draft)
                .toString());
      v.db.setTransactionSuccessful();
    } finally {
      v.db.endTransaction();
    }
    SessionLog.of(a).event("install","waiting",ticket.getString("id"),
        session<0?"source_permission_required":"android_confirmation",0,0,0,0);
  }

  static void declined(Main a) {
    SessionLog.of(a).event("install","cancelled","","source_permission_not_granted",0,0,0,0);
    a.evidence = "Android installation permission was declined.";
    if (status(a, -1, "cancelled", a.evidence) && !a.task.has("skillImport")) {
      a.tasks.finishTask("Paused");
      Updates.stopped(a);
      return;
    }
    // Creator's terminal receipt and draft were committed together. Do not
    // overwrite them with a second generic pause on returning from Settings.
    refresh(a);
  }

  // A result may arrive after the old activity or process has gone away. Never accept a
  // late callback from another session or demote a task already verified on the successor.
  static boolean status(Context context, int session, String state) {
    return status(context, session, state, "");
  }

  static boolean status(Context context, int session, String state, String detail) {
    try (SQLiteDatabase db = context.openOrCreateDatabase("versions", Context.MODE_PRIVATE, null)) {
      db.beginTransaction();
      try {
        JSONObject journal = read(db, KEY);
        if (!context.getPackageName().equals(journal.optString("target"))
            || !AppIdentity.acceptsInstallResult(journal.getInt("session"), session,
                journal.getString("state"), state)) return false;
        if (session < 0 && (!(context instanceof Main owner)
            || !journal.getString("taskId").equals(owner.task.optString("taskId"))
            || !journal.getJSONObject("task").getString("thread").equals(owner.thread))) return false;
        journal.put("state", state).put("detail", detail);
        db.execSQL("UPDATE kv SET v=? WHERE k=?", new Object[] {journal.toString(), KEY});
        String status = state.matches("cancelled|failed|interrupted") ? "Paused" : "Installing";
        String thread = journal.getJSONObject("task").getString("thread");
        JSONObject stopped = null;
        if ("Paused".equals(status)) {
          JSONObject task = ownerTask(db, thread);
          if (task.optString("taskId").equals(journal.getString("taskId"))
              && thread.equals(task.optString("thread"))
              && "Installing".equals(task.optString("status"))) {
            if (retainImport(db, task)) status = "Draft saved";
            task.put("status", status)
                .put("result", "Android installation " + state)
                .put("summary", "Android installation " + state);
            if (thread.equals(dbThread(db))) {
              db.execSQL("UPDATE kv SET v=? WHERE k='task'", new Object[] {task.toString()});
            } else {
              db.execSQL("UPDATE chat_state SET v=? WHERE thread=? AND k='task'", new Object[] {task.toString(), thread});
              db.execSQL("INSERT OR REPLACE INTO chat_state VALUES(?,'chat.status',?)", new Object[] {thread, status});
            }
            stopped = task;
          }
        }
        InstallReceipts.record(db, journal, status);
        TurnStore.status(db,thread,journal.getString("taskId"),status);
        if (stopped != null) {
          TurnStore.retainPausedUpdate(db,thread,stopped);
          TaskHistory.record(db,thread,stopped);
        }
        db.setTransactionSuccessful();
        return true;
      } finally {
        db.endTransaction();
      }
    } catch (Exception ignored) {
      return false;
    }
  }

  // Same transaction as the terminal receipt, including callbacks after process death.
  private static boolean retainImport(SQLiteDatabase db, JSONObject task) throws Exception {
    if (!task.has("skillImport")) return false;
    JSONObject job;
    String origin = task.getString("thread");
    try (Cursor row = db.rawQuery("SELECT CASE WHEN COALESCE((SELECT v FROM kv WHERE k='context.id'),'initial')=? THEN (SELECT v FROM kv WHERE k='draft') ELSE (SELECT v FROM chat_state WHERE thread=? AND k='draft') END, (SELECT v FROM kv WHERE k='active')",
        new String[] {origin, origin})) {
      if (!row.moveToFirst() || row.isNull(0)) return false;
      job = DraftExport.stoppedImport(task, row.getString(0), row.getLong(1));
    }
    if (job == null) return false;
    String thread = job.getString("thread"), owner = job.getString("taskId");
    db.execSQL("INSERT OR REPLACE INTO pending_work VALUES(?,?,?,?)",
        new Object[]{thread,owner,job.getLong("base"),job.toString()});
    db.execSQL("INSERT OR REPLACE INTO work_refs VALUES(?,?,?)",
        new Object[]{thread,owner,job.getString("revision")});
    return true;
  }

  // Session switches move the mounted task between kv and chat_state atomically.
  private static JSONObject ownerTask(SQLiteDatabase db, String thread) throws Exception {
    try (Cursor row = db.rawQuery("SELECT CASE WHEN COALESCE((SELECT v FROM kv WHERE k='context.id'),'initial')=? THEN (SELECT v FROM kv WHERE k='task') ELSE (SELECT v FROM chat_state WHERE thread=? AND k='task') END",
        new String[] {thread, thread})) {
      return row.moveToFirst() && !row.isNull(0) ? new JSONObject(row.getString(0)) : new JSONObject();
    }
  }

  private static String dbThread(SQLiteDatabase db) {
    try (Cursor row = db.rawQuery("SELECT v FROM kv WHERE k='context.id'", null)) {
      return row.moveToFirst() ? row.getString(0) : "initial";
    }
  }

  private static JSONObject read(SQLiteDatabase db, String key) throws Exception {
    try (Cursor row = db.rawQuery("SELECT v FROM kv WHERE k=?", new String[] {key})) {
      return new JSONObject(row.moveToFirst() ? row.getString(0) : "{}");
    }
  }

  // The installer can finish before the activity resumes, after it resumes, or after process death.
  static void refresh(Main a) {
    refresh(a, -1, false);
  }

  static void refresh(Main a, int expectedSession, boolean missing) {
    if (a.task == null || a.pending != null || a.isFinishing() || a.isDestroyed()) return;
    if ("Awaiting install".equals(a.task.optString("status")) && a.builder.ready == null) {
      a.evidence = "Installation was interrupted before submission.";
      blocked(a, a.evidence);
      a.tasks.finishTask("Paused");
      Updates.stopped(a);
      return;
    }
    if (!"Installing".equals(a.task.optString("status"))) return;
    Versions v = a.versions;
    try {
      JSONObject h = read(v.db, KEY);
      if (expectedSession >= 0 && h.getInt("session") != expectedSession) return;
      if (!a.getPackageName().equals(h.optString("target"))
          || !a.task.optString("taskId").equals(h.getString("taskId"))
          || !a.thread.equals(h.getJSONObject("task").getString("thread")))
        throw new SecurityException("Installation no longer matches this task");
      String state = h.getString("state");
      if (state.matches("submitted|approval|confirming|permission")) {
        if (v.code >= h.getLong("version")) return; // resume() verifies the installed source.
        int session = h.getInt("session");
        boolean pending = Updates.inProgress(a, session, "approval".equals(state));
        // A terminal broadcast may already be queued when Android removes the session.
        // Never infer a timeout from a sealed session or repeat a confirmation.
        boolean observe = state.equals("submitted") || state.equals("confirming");
        if (pending || (observe && !missing)) {
          a.busy = true;
          if (expectedSession < 0) Updates.progress(a, false);
          if (observe) Updates.follow(a, session, !pending);
          return;
        }
        if (!status(a, session, "interrupted", "Installation was interrupted.")) return;
        state = "interrupted";
      }
      if (!state.matches("cancelled|failed|interrupted")) return;
      JSONObject saved = ownerTask(v.db, a.thread);
      if (!a.task.getString("taskId").equals(saved.getString("taskId"))) return;
      a.task = saved;
      a.busy = false;
      a.clearCandidate();
      // A cancelled session now has a saved continuation. Reload the row, including
      // its resumable flag, rather than just replacing the installation receipt.
      int seq = TurnStore.seq(saved);
      if (a.live != null && seq > 0) a.live.loadActivities(seq,seq);
      a.sessions.changed();
      Updates.stopped(a);
    } catch (Exception unavailable) {
      a.busy = false;
      a.evidence = "Unable to recover the installation status.";
      a.tasks.finishTask("Paused");
      Updates.stopped(a);
    }
  }

  // A user can install the exact exported APK while the source prompt is open.
  // Only reconcile an unconsumed request during packaged seed activation.
  static void reconcileInstalled(Context c,Versions v,JSONObject incoming) throws Exception {
    JSONObject h=read(v.db,KEY);
    if(!"permission".equals(h.optString("state")) || h.optLong("version")!=v.code
        || !Updates.matchesInstalled(c,h) || !digest(incoming).equals(h.optString("source"))
        || !Updates.apkDigest(new java.io.File(c.getApplicationInfo().sourceDir)).equals(h.optString("apkSha256")))return;
    JSONObject t=ownerTask(v.db,h.getJSONObject("task").getString("thread"));
    if("Installing".equals(t.optString("status")) && !t.optBoolean("userStopped")
        && h.getString("taskId").equals(t.optString("taskId"))
        && h.getJSONObject("task").getString("thread").equals(t.optString("thread")))
      v.put(KEY,h.put("state","installed").toString());
  }

  static boolean matches(Versions v, JSONObject incoming) {
    try {
      JSONObject h = read(v.db, KEY);
      return AppIdentity.VIVY.equals(h.optString("target"))
          && AppIdentity.canResume(h.getString("state"), h.getLong("version"), v.code,
              h.getString("source"), digest(incoming));
    } catch (Exception ignored) {
      return false;
    }
  }

  // Called only after both the installed view and worker are healthy. No model requests,
  // system intents or paid operations are replayed here. Only the isolated checks run.
  static boolean resume(Main a) {
    if (a.running || a.busy || a.preview != null) return false;
    if (!a.task.optString("status").matches("Installing|Checking update|Cancelled")) return false;
    Versions v = a.versions;
    try {
      JSONObject h = read(v.db, KEY);
      if (!a.getPackageName().equals(h.optString("target"))
          || !h.optString("state").matches("submitted|confirming|installed|checking|permission|approval")
          || !h.getString("taskId").equals(a.task.optString("taskId"))) return false;
      if ("Cancelled".equals(a.task.optString("status"))) {
        v.put(KEY, h.put("state", "cancelled").toString());
        return false;
      }
      if (!a.task.optString("status").matches("Installing|Checking update")
          || v.code < h.getLong("version")) return false;
      JSONObject task = h.getJSONObject("task");
      JSONObject brief = AcceptanceLedger.find(v.db, a.thread, task.optString("acceptanceId"));
      if (!Updates.matchesInstalled(a, h)
          || brief == null || brief.optLong("build") != v.code
          || !brief.optString("source").equals(h.optString("source"))
          || !AcceptanceLedger.labels(brief).toString().equals(String.valueOf(task.optJSONArray("installedCriteria")))
          || !h.getString("taskId").equals(task.optString("taskId"))
          || !matches(v, v.live)
          || !matches(v, new JSONObject(v.seed))
          || !task.optString("thread").equals(a.thread)
          || v.changes().length() != 0) {
        v.put(KEY, h.put("state", "conflict").toString());
        a.evidence = "The active source or conversation differs from the approved task.";
        InstallReceipts.record(v.db, h.put("detail", a.evidence), "Paused");
        a.tasks.finishTask("Paused");
        a.message("This version differs from the approved update. Checks were paused.");
        return true;
      }
      a.task = new JSONObject(task.toString()).put("base", v.id).put("status", "Checking update");
      // /build forced a native build on the previous version. Only run checks now.
      a.task.remove("distribute");
      a.steps = task.optInt("steps", 0);
      a.task.remove("verification");
      v.put(KEY, h.put("state", "checking").toString());
      InstallReceipts.record(v.db, h, "Checking update");
      v.put("task", a.task.toString());
      a.running = true;
      int generation = ++a.generation;
      a.live.event("resumed", true);
      a.frame.postDelayed(
          () -> {
            if (generation == a.generation && a.running && checking(a)) {
              a.valid = false;
              a.evidence = "The installed version timed out during verification.";
              tested(a);
            }
          },
          60000);
      JSONArray selectors = a.task.optJSONArray("selectors");
      a.verification.start(
          selectors == null ? new JSONArray() : selectors,
          a.task.optJSONArray("checks"),
          a.task.optJSONArray("liveChecks"));
      return true;
    } catch (Exception problem) {
      if (checking(a)) {
        a.valid = false;
        a.evidence = "The installed checks could not start.";
        tested(a);
        return true;
      }
      return false;
    }
  }

  // Consume only a verified transaction for the active task and unchanged model connection.
  static boolean claim(Main a)throws Exception {
    JSONObject t=a.task;
    if(t==null)return false;
    if(t.optBoolean("reviewInstalled")) {
      JSONObject receipt=t.optJSONObject("installedReceipt"),journal=read(a.versions.db,KEY);
      return !t.optString("status").matches("Cancelled|Declined|Paused|Failed")
          && !journal.has("reviewStarted")
          && journal.optString("state").matches("verified|awaitingEvidence|failedChecks")
          && journal.optLong("version")==a.versions.code && receipt!=null
          && journal.getString("source").equals(receipt.optString("sourceDigest"))
          && journal.getString("apkSha256").equals(receipt.optString("apkSha256"))
          && receipt.optBoolean("installed") && receipt.optLong("to")==a.versions.code
          && (receipt.getString("transaction")+"/"+a.versions.code).equals(journal.optString("reviewClaim"))
          && t.getString("taskId").equals(journal.optString("taskId")) && a.thread.equals(t.optString("thread"))
          && !t.optBoolean("userStopped") && a.space.projectInfo().length()==0 && a.versions.changes().length()==0
          && UUID.nameUUIDFromBytes(a.gateway.modelRevision().getBytes(StandardCharsets.UTF_8)).toString().equals(t.optString("updateProvider"));
    }
    if(!t.has("updateCall")||t.has("projectId")||t.optBoolean("manual")||t.optBoolean("userStopped")
        || !t.optString("status").matches("Activated|Awaiting evidence|Interrupted")
        || !a.thread.equals(t.optString("thread")) || a.space.projectInfo().length()!=0
        || !UUID.nameUUIDFromBytes(a.gateway.modelRevision().getBytes(StandardCharsets.UTF_8)).toString().equals(t.optString("updateProvider")))return false;
    Versions v=a.versions;
    JSONObject h=read(v.db,KEY);
    if(!h.optString("state").matches("verified|awaitingEvidence|failedChecks")
        || h.optLong("version")!=v.code || !t.optString("taskId").equals(h.optString("taskId"))
        || !h.getJSONObject("task").getString("thread").equals(a.thread))return false;
    String tx=t.getJSONObject("transfer").getString("id");
    if(!tx.equals(h.getJSONObject("task").getJSONObject("transfer").getString("id"))
        || h.has("reviewClaim") || v.changes().length()!=0)return false;
    JSONObject receipt=new JSONObject().put("transaction",tx).put("callId",t.getString("updateCall"))
        .put("from",h.getLong("previousBuild")).put("to",v.code).put("installed",true)
        .put("state",h.getString("state")).put("sourceDigest",h.getString("source"))
        .put("apkSha256",h.getString("apkSha256")).put("goal",t.getString("requirement"))
        .put("checksPassed",h.getJSONObject("verification").optBoolean("passed"))
        .put("externalEffectsTested",false).put("sourcePage",t.optJSONObject("sourcePage"))
        .put("diagnostic",h.getJSONObject("verification").optString("evidence").substring(0,
            Math.min(1600,h.getJSONObject("verification").optString("evidence").length())));
    JSONObject next=new JSONObject(t.toString()).put("installedReceipt",receipt).put("reviewInstalled",true);
    for(String key:new String[]{"updateCall","distribution","distributionPin","distributionTarget",
        "exportOnly","deliveryRevision","deliveryStarted","lastDelivery","distribute","transfer","acceptance",
        "inFlightOp","candidate","checkpoint","writtenRevision","goalId","goalKind","goalTarget","goalInstall",
        "acceptanceId","deliveryUnattempted","repairIntent","previous","failedBuildRevision"})next.remove(key);
    v.db.beginTransaction();
    try {
      v.put(KEY,h.put("reviewClaim",tx+"/"+v.code).toString());
      v.put("task",next.toString());
      v.db.setTransactionSuccessful();
    }finally{v.db.endTransaction();}
    a.task=next;
    SessionLog.of(a).event("install","ok",tx,"",0,0,0,0);
    return true;
  }

  // Called by the native proxy only after the resumable provider wait is durable.
  static void reviewStarted(Versions v,String task,String transaction) throws Exception {
    v.db.beginTransaction();
    try {
      JSONObject h=read(v.db,KEY);
      String key=transaction+"/"+v.code;
      if(!task.equals(h.optString("taskId")) || !key.equals(h.optString("reviewClaim")))
        throw new IllegalStateException("Installation review changed");
      if(!h.has("reviewStarted"))v.put(KEY,h.put("reviewStarted",key).toString());
      v.db.setTransactionSuccessful();
    } finally {v.db.endTransaction();}
  }

  static boolean checking(Main a) {
    return "Checking update".equals(a.task.optString("status"));
  }

  static boolean tested(Main a) {
    if (!checking(a)) return false;
    boolean pending = a.valid && !a.outcomes.notice().isEmpty();
    boolean verified = a.valid && !pending;
    String state = !a.valid ? "failedChecks" : pending ? "awaitingEvidence" : "verified";
    boolean zh = a.outcomes.chinese();
    if (pending) a.evidence = "Installed. " + a.outcomes.notice();
    boolean foreground = a.valid;
    a.clearCandidate();
    a.busy = false;
    try {
      JSONObject h = read(a.versions.db, KEY);
      if (!a.getPackageName().equals(h.optString("target"))
          || !h.getString("taskId").equals(a.task.getString("taskId"))
          || !a.thread.equals(h.getJSONObject("task").getString("thread"))
          || h.getLong("version") != a.versions.code || !"checking".equals(h.optString("state")))
        throw new SecurityException();
      JSONObject result =
          new JSONObject()
              .put("passed", verified)
              .put("thread", a.thread)
              .put("version", a.versions.id)
              .put("pending", a.task.optJSONArray("pendingExternal"))
              .put("targets", a.task.optJSONObject("externalTargets"))
              .put("externalEffectsTested", false)
              .put("stage", pending ? "awaitingEvidence" : "installedTarget")
              .put("acceptanceId",a.task.optString("acceptanceId",null))
              .put("coverage", a.verification.details(foreground))
              .put("foregroundChecked", foreground)
              .put("targetTested", foreground)
              .put("evidence", a.evidence)
              .put("build", a.versions.code);
      a.task.put("verification", result);
      JSONObject checkpoint = a.task.optJSONObject("checkpoint");
      if (checkpoint != null) checkpoint.put("results", new JSONArray().put(result));
      a.versions.db.beginTransaction();
      try {
        a.versions.put(KEY, h.put("state", state).put("verification", result).toString());
        a.versions.put("last.activation", result.toString());
        a.task.put("candidate", a.versions.id);
        // finishTask reads the receipt back for the live conversation.
        AcceptanceLedger.saveResult(a, result);
        String status = pending ? "Awaiting evidence" : verified ? "Activated" : "Interrupted";
        InstallReceipts.record(a.versions.db, h.put("detail", verified ? "" : a.evidence), status);
        a.tasks.finishTask(status);
        a.versions.db.setTransactionSuccessful();
      } finally {
        a.versions.db.endTransaction();
      }
    } catch (Exception problem) {
      a.tasks.finishTask("Interrupted");
      a.live.event("failed", "The update is installed. I couldn't save the check results.");
      return true;
    }
    // Installation proves the binary and recorded checks, not the user's experience.
    JSONObject recorded=receipt(a,a.task.optString("taskId"));
    String technical=recorded!=null && recorded.optBoolean("verified")?"verified":!a.valid?"failed":"pending";
    SessionLog.of(a).event("assessment","end","",technical,0,0,0,0);
    String notice = verified
            ? (zh ? "已安装，保存的检查均已通过。" : "Installed. Saved checks passed.")
            : pending
                ? (zh ? "已安装并启动。" : "Installed and running. ") + a.outcomes.notice()
                : (zh
                        ? "已安装，但实测未通过。可从历史源码修复后重新构建。"
                        : "Installed, but a check failed. Rebuild from source history to recover. ")
                    + a.evidence;
    try {
      JSONObject brief=AcceptanceLedger.current(a);
      if (brief!=null) {
        notice=(zh ? "本次更新 · " : "Update · ")+brief.getString("goal")+"\n"+notice
            +AcceptanceLedger.describe(brief,zh);
      }
    } catch (Exception ignored) {}
    if(a.task.has("updateCall") && !a.task.optBoolean("manual") && a.gateway.ready()
        && UUID.nameUUIDFromBytes(a.gateway.modelRevision().getBytes(StandardCharsets.UTF_8)).toString().equals(a.task.optString("updateProvider"))) {
      a.frame.post(()->{if(!a.isDestroyed()&&!a.isFinishing())a.tasks.ready();});
      return true;
    }
    a.live.event(foreground ? "status" : "failed", notice);
    if (!foreground)
      a.frame.post(
          () -> {
            if (!a.isFinishing() && !a.isDestroyed()) a.tasks.ready();
          });
    return true;
  }
}
