package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.*;

// A local index of attempts, keyed by their originating user message. No
// duplicate transcript, command arguments, provider body, or reusable approval.
final class TaskHistory {
  static void open(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS task_history(thread TEXT,seq INTEGER,job TEXT,body TEXT NOT"
            + " NULL,PRIMARY KEY(thread,seq))");
    db.execSQL("CREATE INDEX IF NOT EXISTS task_history_job ON task_history(thread,job)");
  }

  static void record(SQLiteDatabase db, String thread, JSONObject task) throws JSONException {
    if (task.optBoolean("manual")
        || task.optBoolean("reviewOnly")
        || !thread.equals(task.optString("thread"))
        || !task.has("historyEnd")) return;
    int seq = task.optInt("historyEnd") + 1;
    JSONObject checkpoint = task.optJSONObject("checkpoint");
    JSONObject work = checkpoint == null ? null : checkpoint.optJSONObject("work");
    JSONObject followUp = work == null ? null : work.optJSONObject("followUp");
    JSONObject stop = checkpoint == null ? null : checkpoint.optJSONObject("stop");
    JSONObject pack = checkpoint == null ? null : checkpoint.optJSONObject("packing");
    JSONObject test = task.optJSONObject("verification");
    JSONObject item =
        new JSONObject()
            .put("seq", seq)
            .put("version", task.optLong("base"))
            .put("status", task.optString("status"))
            .put("decisions", task.optInt("steps"))
            .put("limit", task.optInt("limit"))
            .put("retries", task.optInt("modelRetries") + task.optInt("contextRetryCount"))
            .put("activity", TaskActivity.summary(task))
            .put("call", task.optJSONObject("callReport"))
            .put("recovered", task.optJSONObject("lastRecovery"));
    if (work != null)
      item.put(
              "phase",
              work.optString("phase").substring(0, Math.min(24, work.optString("phase").length())))
          .put("draftChanges", checkpoint.optInt("changed"));
    if (stop != null)
      item.put(
          "stop",
          stop.optString("cause").substring(0, Math.min(32, stop.optString("cause").length())));
    if (pack != null)
      item.put("compacted", pack.optBoolean("compact")).put("inputChars", pack.optInt("chars"));
    if (followUp != null) {
      for (String key : new String[] {"sourceSeq", "originSeq"}) {
        int line = followUp.optInt(key);
        if (line > 0 && line < seq) item.put(key, line);
      }
    }
    if (task.has("originTaskId")) {
      try (Cursor rows =
          db.rawQuery(
              "SELECT seq FROM task_history WHERE thread=? AND job=? AND seq<? ORDER BY seq DESC"
                  + " LIMIT 1",
              new String[] {thread, task.optString("originTaskId"), "" + seq})) {
        if (rows.moveToFirst()) item.put("resumesSeq", rows.getInt(0));
      }
    }
    if (test != null)
      item.put("testStage", test.optString("stage"))
          .put("checksPassed", test.optBoolean("passed"))
          .put("requiresInstall", test.optBoolean("requiresInstall"));
    JSONObject acceptance=task.optJSONObject("acceptance");
    if (acceptance!=null)
      item.put("acceptanceId",acceptance.optString("id"))
          .put("criteria",AcceptanceLedger.labels(acceptance));
    JSONArray ops = task.optJSONArray("actions");
    if (ops != null) item.put("actions", ops);
    db.execSQL(
        "INSERT OR REPLACE INTO task_history(thread,seq,job,body) SELECT thread,seq,?,? FROM turns"
            + " WHERE thread=? AND seq=? AND role='user'",
        new Object[] {task.optString("taskId"), item.toString(), thread, seq});
  }

  static JSONObject page(SQLiteDatabase db, String reader, int end, JSONObject request)
      throws JSONException {
    // Diagnostics are opt-in and belong to one prior turn in the current chat.
    // Never forward the stored activity array, which can contain work notes.
    if (request.has("seq")) {
      int seq = request.optInt("seq", 0);
      if (seq < 1 || seq > end) throw new IllegalArgumentException("Choose an earlier task");
      try (Cursor c = db.rawQuery(
          "SELECT activity FROM turn_runs WHERE thread=? AND seq=?",
          new String[] {reader, String.valueOf(seq)})) {
        if (!c.moveToFirst()) throw new IllegalArgumentException("No activity for this task");
        return new JSONObject().put("seq", seq)
            .put("trace", TaskActivity.export(new JSONArray(c.getString(0))));
      }
    }
    int limit = Math.min(20, Math.max(1, request.optInt("limit", 8)));
    int before = Math.max(1, Math.min(end + 1, request.optInt("before", end + 1)));
    JSONArray jobs = new JSONArray();
    JSONObject page = new JSONObject().put("tasks", jobs);
    int bytes = 0;
    try (Cursor c =
        db.rawQuery(
            "SELECT seq,body FROM task_history WHERE thread=? AND seq<? ORDER BY seq DESC LIMIT ?",
            new String[] {reader, "" + before, "" + (limit + 1)})) {
      while (c.moveToNext()) {
        String body = c.getString(1);
        if (jobs.length() == limit || (jobs.length() > 0 && bytes + body.length() > 32000))
          return page.put("before", c.getInt(0) + 1).put("more", true);
        bytes += body.length();
        jobs.put(new JSONObject(body));
      }
    }
    return page.put("more", false);
  }
}
