package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.util.regex.Pattern;
import org.json.*;

// Persist independent jobs, never a reusable approval. A workspace is owned by
// one conversation and can only be mounted on the snapshot it was edited from.
final class TaskScheduler {
  private final Main a;

  TaskScheduler(Main host) {
    a = host;
  }

  void open() {
    a.versions.db.execSQL(
        "CREATE TABLE IF NOT EXISTS pending_work(thread TEXT,owner TEXT,base INTEGER,body TEXT NOT"
            + " NULL,PRIMARY KEY(thread,owner))");
  }

  private static final Pattern CONTINUE =
      Pattern.compile(
          "(?i)^(?:请|帮我|请帮我)?(?:继续|接着做|恢复|接着改)(?:之前|刚才|上次|上一个|上个|那个|取消|中断|未完成|的|任务|修改|工作|草稿|做|开发|测试|修复|验证|吧|并应用|并提交){0,9}$|^(?:please"
              + " )?(?:continue|resume|carry on|pick up where we left off)(?:"
              + " (?:it|with|the|my|last|previous|cancelled|canceled|unfinished|task|draft|work|change|please|and"
              + " apply)){0,9}$");
  private static final Pattern APPLY =
      Pattern.compile(
          "(?i)^(?:请|帮我|请帮我)?(?:继续并|直接|立即|现在)?(?:把|将)?(?:你|刚才|上次|已经|刚刚|改好|修改好|完成|的|东西|改动|变更|修改|工作|任务|草稿|代码){0,10}应用(?:到当前项目|到当前应用|到项目中|到应用中|更改|修改|草稿|吧)?$|^(?:please"
              + " )?(?:continue and )?apply(?:"
              + " (?:it|the|last|current|saved|draft|changes?|now|please)){0,7}$");
  // A request with extra instructions can still use the explicit resume tool
  // after inspection. Do not offer another task's goal on an ordinary turn.
  private static final Pattern FOLLOW_UP =
      Pattern.compile(
          "(?i)^(?:(?:请|帮我|请帮我)?(?:先?(?:查看|检查|看完|检查完|读完).{0,24}后[,，"
              + " ]?)?(?:继续|接着改|接着做|恢复草稿|继续处理)|(?:please )?(?:(?:inspect|read|check|review)"
              + " .{0,48}(?:then |and ))?(?:continue|resume|carry on)\\b)|(?:^|[，,。！!"
              + " ])(?:请|帮我)?(?:把|将).{0,26}(?:修改|东西|改动|草稿|变更)应用到当前(?:项目|应用)[。！! ]*$");
  private static final Pattern NEGATIVE =
      Pattern.compile(
          "(?i)不要继续|不用继续|先别|别再|暂停|停止|不需要继续|不要恢复|不要应用|不要修改|不再继续|\\b(?:don.t|not|cancel|stop|pause)\\b");

  private static String normalized(String text) {
    return text.trim().replaceAll("[。.!！\\s]+$", "").replaceAll("\\s+", " ");
  }

  boolean wantsApply(String text) {
    return APPLY.matcher(normalized(text)).matches();
  }

  boolean continues(String text) {
    return CONTINUE.matcher(normalized(text)).matches() || wantsApply(text);
  }

  private String owner() {
    return a.task.optString("originTaskId", a.task.optString("taskId"));
  }

  boolean hasDraft() {
    JSONObject cp = a.task.optJSONObject("checkpoint");
    return a.task.optLong("base") == a.versions.id
        && cp != null
        && !cp.optString("goal").isEmpty()
        && (a.task.has("mergeHead") || a.versions.changes().length() > 0);
  }

  JSONObject previousChecks() throws Exception {
    JSONObject run = a.task.optJSONObject("verification");
    if (run == null || "projectAudit".equals(run.optString("stage"))) return null;
    return new JSONObject()
        .put("stage", run.optString("stage"))
        .put("evidence", run.optString("evidence"))
        .put(
            "passed",
            run.optBoolean("passed") && a.valid && a.hasCandidate() && a.verification.coversPlan())
        .put("requiresInstall", run.optBoolean("requiresInstall"))
        .put("checks", a.task.optJSONArray("checks"))
        .put("selectors", a.task.optJSONArray("selectors"))
        .put("liveChecks", a.task.optJSONArray("requestLiveChecks"));
  }

  private void store(JSONObject job) throws Exception {
    SQLiteDatabase db = a.versions.db;
    db.beginTransaction();
    try {
      if (owner().equals(job.optString("taskId"))) WorkspaceLedger.inherit(job, a.task);
      db.delete(
          "pending_work", "thread=? AND owner=?", new String[] {a.thread, job.getString("taskId")});
      WorkspaceLedger.pin(a.versions, job);
      db.execSQL(
          "INSERT INTO pending_work VALUES(?,?,?,?)",
          new Object[] {a.thread, job.getString("taskId"), job.getLong("base"), job.toString()});
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  void closeReviewed() {
    String head = a.task.optString("reviewOf");
    if (head.isEmpty()) return;
    a.versions.db.delete(
        "pending_work",
        "thread=? AND owner=? AND EXISTS (SELECT 1 FROM work_refs WHERE thread=? AND owner=? AND"
            + " head=?)",
        new String[] {a.thread, owner(), a.thread, owner(), head});
  }

  void finish(String status) throws Exception {
    if (a.task.has("reviewOf")) {
      if (status.matches("Activated|Awaiting evidence")) closeReviewed();
      return;
    }
    if (a.task.optBoolean("manual")
        || (a.task.has("goalId") && !"development".equals(a.task.optString("goalKind")) && !hasDraft())
        || a.task.optBoolean("sideQuestion")
        || owner().isEmpty()
        || !a.thread.equals(a.task.optString("thread"))) return;
    Versions v = a.versions;
    if (status.matches("Closed|Completed|Answered|Activated|Declined|Waiting|Awaiting evidence")) {
      v.db.delete("pending_work", "thread=? AND owner=?", new String[] {a.thread, owner()});
      return;
    }
    if (!status.matches("Failed|Paused|Provider failed|Interrupted|Cancelled|Review required")
        || a.task.optLong("base") != v.id) return;
    JSONObject cp = a.task.optJSONObject("checkpoint");
    JSONObject work = cp == null ? null : cp.optJSONObject("work");
    boolean draft = hasDraft();
    // A new development task can stop before the first edit. Save its own
    // context so that a later continuation never silently resumes an older job.
    if (!draft && (work == null || !work.optBoolean("active") || cp.optString("goal").isEmpty())) {
      if (a.task.has("originTaskId"))
        v.db.delete("pending_work", "thread=? AND owner=?", new String[] {a.thread, owner()});
      return;
    }
    store(
        new JSONObject()
            .put("taskId", owner())
            .put("thread", a.thread)
            .put("base", v.id)
            .put("cancelled", "Cancelled".equals(status))
            .put("objective", a.task.optString("objective", a.task.optString("requirement")))
            .put("contracts", a.task.optJSONArray("contracts"))
            .put("checkpoint", cp)
            .put("planning", !draft)
            .put("previousChecks", draft ? previousChecks() : null)
            .put("draft", draft ? v.draft : null));
    // A native installation handoff may also have written the old single slot.
    v.put("unfinished", "");
  }

  private JSONObject lastJob(String request) throws Exception {
    String text = normalized(request);
    if (!continues(text) && (NEGATIVE.matcher(text).find() || !FOLLOW_UP.matcher(text).find()))
      return null;
    Versions v = a.versions;
    JSONObject job;
    try (Cursor c =
        v.db.rawQuery(
            "SELECT body FROM pending_work WHERE thread=? ORDER BY rowid DESC LIMIT 1",
            new String[] {a.thread})) {
      boolean legacy = !c.moveToFirst();
      String raw = legacy ? v.get("unfinished", "") : c.getString(0);
      if (raw.isEmpty()) return null;
      job = new JSONObject(raw);
      if (!a.thread.equals(job.optString("thread")) || job.optJSONObject("checkpoint") == null)
        return null;
      if (legacy) {
        if (job.optString("taskId").isEmpty())
          job.put("taskId", java.util.UUID.randomUUID().toString());
        store(job);
      }
      if (!v.get("unfinished", "").isEmpty()) v.put("unfinished", "");
    }
    if (job.optBoolean("cancelled") && !CONTINUE.matcher(text).matches()) return null;
    return job;
  }

  JSONObject retryFailed() throws Exception {
    JSONObject job = latest("continue");
    return job != null
            && !job.optBoolean("cancelled")
            && owner().equals(job.optString("taskId"))
            && job.optLong("base") == a.versions.id
        ? job
        : null;
  }

  JSONObject latest(String request) throws Exception {
    JSONObject job = lastJob(request);
    if (job == null
        || (!job.optBoolean("planning")
            && !job.has("revision")
            && job.optJSONObject("draft") == null)) return null;
    return WorkspaceLedger.rebase(a.versions, job);
  }

  // A change in another chat or a new APK invalidates all old code and tests.
  // Recover only the goal and last diagnostic, never a previous approval.
  JSONObject stale(String request) throws Exception {
    if (!continues(request) || a.task.optLong("base") == a.versions.id) return null;
    JSONObject job = lastJob(request);
    if (job == null || job.optLong("base") == a.versions.id) return null;
    JSONObject cp = job.getJSONObject("checkpoint");
    JSONObject error = cp.optJSONObject("failure");
    return new JSONObject()
        .put("goal", cp.getString("goal"))
        .put("stale", true)
        .put("taskId", job.getString("taskId"))
        .put("work", new JSONObject().put("active", true))
        .put(
            "question",
            "The app changed. Reinspect the current version and rebuild from the goal. "
                + (error == null ? "" : error.optString("reason")));
  }

  JSONObject mount(JSONObject job) throws Exception {
    if (job.optLong("base") != a.versions.id || !a.thread.equals(job.optString("thread")))
      throw new IOException("Draft belongs to a different version or conversation");
    WorkspaceLedger.inherit(a.task, job);
    JSONObject cp = job.getJSONObject("checkpoint");
    String request = a.task.optString("requirement");
    String objective = job.optString("objective", cp.optString("goal"));
    if (!continues(request) && !request.equals(objective)) objective += "\n" + request;
    a.task
        .put("originTaskId", job.getString("taskId"))
        .put("checkpoint", cp)
        .put("contracts", job.optJSONArray("contracts"))
        .put("objective", objective);
    JSONObject source = job.optBoolean("planning") ? a.versions.live : job.getJSONObject("draft");
    a.versions.put("draft", source.toString());
    a.versions.load();
    return cp;
  }

  JSONObject reference() throws Exception {
    try (Cursor c = a.versions.db.rawQuery(
        "SELECT body FROM pending_work WHERE thread=? ORDER BY rowid DESC LIMIT 1",
        new String[]{a.thread})) {
      if (!c.moveToFirst()) return null;
      JSONObject job = new JSONObject(c.getString(0));
      if (job.optBoolean("cancelled") || !a.thread.equals(job.optString("thread"))
          || job.optLong("base") != a.versions.id || !job.has("checkpoint")) return null;
      return job;
    }
  }

  JSONObject resume() throws Exception {
    JSONArray actions = a.task.getJSONArray("actions");
    int last = actions.length() - 1;
    if (a.task.optBoolean("replying")
        || a.task.has("originTaskId")
        || a.versions.changes().length() != 0
        || !"resume".equals(actions.optString(last)))
      throw new IOException("Cannot replace this workspace");
    for (int i = 0; i < last; i++)
      if (!actions
          .getString(i)
          .matches(
              "read|list|info|state|verify|history|outline|ui_inspect|search|inspect|find|grep|tree|stat|observe|snapshot"))
        throw new IOException("Only inspection may precede resume");
    String offered = a.task.optString("offeredDraft");
    JSONObject saved = offered.isEmpty() ? null : latest("continue");
    if (saved == null || saved.optBoolean("cancelled") || !offered.equals(saved.optString("taskId")))
      throw new IOException("No compatible draft");
    a.task.put("startedOnDraft",true);
    JSONObject cp = mount(saved);
    a.versions.put("task", a.task.toString());
    return cp;
  }
}
