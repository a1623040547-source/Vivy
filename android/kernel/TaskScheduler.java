package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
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
    if (!status.matches("Failed|Paused|Provider failed|Interrupted|Cancelled|Review required|Draft saved")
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

  // Read-only offer. Mount only on a verified resume tool request.
  JSONObject reference() throws Exception {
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
    if (job.optBoolean("cancelled") || job.optLong("base") != a.versions.id
        || (!job.optBoolean("planning") && !job.has("revision") && job.optJSONObject("draft")==null))
      return null;
    return job;
  }

  JSONObject mount(JSONObject job) throws Exception {
    if (job.optLong("base") != a.versions.id || !a.thread.equals(job.optString("thread")))
      throw new IOException("Draft belongs to a different version or conversation");
    WorkspaceLedger.inherit(a.task, job);
    JSONObject cp = job.getJSONObject("checkpoint");
    String request = a.task.optString("requirement");
    String objective = job.optString("objective", cp.optString("goal"));
    if (!request.equals(objective)) objective += "\n" + request;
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
    JSONObject saved = offered.isEmpty() ? null : reference();
    if (saved == null || saved.optBoolean("cancelled") || !offered.equals(saved.optString("taskId")))
      throw new IOException("No compatible draft");
    a.task.put("startedOnDraft",true);
    JSONObject cp = mount(WorkspaceLedger.rebase(a.versions, saved));
    a.versions.put("task", a.task.toString());
    return cp;
  }
}
