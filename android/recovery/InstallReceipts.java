package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.*;

/** Durable per-attempt facts. The single installer journal can be reused by the next chat. */
final class InstallReceipts {
  private InstallReceipts() {}

  static void open(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS install_receipts("
        + "thread TEXT NOT NULL,job TEXT NOT NULL,body TEXT NOT NULL,PRIMARY KEY(thread,job))");
  }

  static void save(SQLiteDatabase db, JSONObject task, long build,
      String state, String status, String detail) throws Exception {
    String id = task.getString("taskId"), thread = task.getString("thread");
    if (thread.isEmpty() || id.isEmpty()) throw new JSONException("Missing installation identity");
    JSONObject ticket = task.optJSONObject("transfer");
    boolean installed = state.matches("installed|checking|verified|awaitingEvidence|failedChecks");
    JSONObject item = new JSONObject()
        .put("taskId", id).put("seq", task.optInt("historyEnd", -1) + 1)
        .put("action", task.optString("distribution"))
        .put("apkSha256", task.optString("apkSha256"))
        .put("target", AppIdentity.VIVY).put("label", AppIdentity.LABEL).put("build", build)
        .put("state", state).put("status", status)
        .put("installed", installed).put("verified", "verified".equals(state))
        .put("retryable", state.matches("cancelled|interrupted|blocked|failed"))
        .put("detail", detail == null ? "" : detail.substring(0, Math.min(400, detail.length())))
        .put("updated", System.currentTimeMillis());
    if (ticket != null && AppIdentity.VIVY.equals(ticket.optString("target")) && build == ticket.optLong("build")
        && !ticket.optString("id").isEmpty())
      item.put("acceptanceId", ticket.getString("id"));
    // Preserve request order even if Android completes an earlier session late.
    db.execSQL("INSERT OR REPLACE INTO install_receipts(rowid,thread,job,body)"
            + " VALUES((SELECT rowid FROM install_receipts WHERE thread=? AND job=?),?,?,?)",
        new Object[] {thread, id, thread, id, item.toString()});
  }

  static void record(SQLiteDatabase db, JSONObject h, String status) throws Exception {
    JSONObject task = h.getJSONObject("task");
    if (!AppIdentity.VIVY.equals(h.optString("target"))
        || !task.getString("taskId").equals(h.getString("taskId"))) throw new SecurityException();
    save(db, task, h.getLong("version"),
        h.getString("state"), status, h.optString("detail"));
  }

  static JSONObject read(Main a, String id) {
    return read(a.versions.db,a.thread,id);
  }

  static JSONObject read(SQLiteDatabase db,String thread,String id) {
    try (Cursor row = db.rawQuery(
        "SELECT body FROM install_receipts WHERE thread=?"
            + (id == null ? " ORDER BY rowid DESC LIMIT 1" : " AND job=?"),
        id == null ? new String[] {thread} : new String[] {thread, id})) {
      if (!row.moveToFirst()) return null;
      JSONObject item = new JSONObject(row.getString(0));
      if (!AppIdentity.VIVY.equals(item.optString("target"))
          || id != null && !id.equals(item.getString("taskId"))) return null;
      if (!item.optBoolean("installed") || !item.has("acceptanceId")) return item;
      JSONObject run = AcceptanceLedger.find(db, thread, item.getString("acceptanceId"));
      if (item.optBoolean("verified"))
        item.put("verified", false).put("state", "awaitingEvidence").put("status", "Awaiting evidence");
      if (run == null || !item.getString("acceptanceId").equals(run.optString("id"))
          || !item.getString("target").equals(run.optString("package"))
          || item.getLong("build") != run.optLong("build")) return item;
      String stage = run.optString("stage");
      if ("built".equals(stage)) return item;
      boolean verified = "verified".equals(stage) && covered(run);
      boolean failed = "failedChecks".equals(stage);
      return item.put("verified", verified)
          .put("state", verified ? "verified" : failed ? "failedChecks" : "awaitingEvidence")
          .put("status", verified ? "Activated"
              : failed ? "Interrupted" : "Awaiting evidence");
    } catch (Exception unavailable) {
      return null;
    }
  }

  static void present(Main a, int seq, JSONObject turn) throws JSONException {
    present(a.versions.db,a.thread,seq,turn);
  }

  static void present(SQLiteDatabase db,String thread,int seq,JSONObject turn) throws JSONException {
    if (!turn.optString("status").matches("Awaiting install|Installing|Awaiting evidence|Checking update|Paused|Draft saved|Activated"))
      return;
    JSONObject item = read(db, thread, turn.getString("taskId"));
    if (item == null || seq != item.optInt("seq")) return;
    turn.put("status", item.getString("status")).put("installation", item);
  }

  static String display(JSONObject turn, String original) {
    JSONObject item = turn == null ? null : turn.optJSONObject("installation");
    if (item == null) return original;
    String target = item.optString("label") + " " + item.optLong("build");
    boolean zh = original.equals(Distribution.submitting(target, true));
    if (!zh && !original.equals(Distribution.submitting(target, false))) return original;
    if (item.optBoolean("verified"))
      return target + (zh ? " 已安装，首次启动检查通过。" : " installed. Startup checks passed.");
    if ("failedChecks".equals(item.optString("state")))
      return target + (zh ? " 已安装，启动检查未通过。" : " installed. Startup checks failed.");
    if (item.optBoolean("installed"))
      return target + (zh ? " 已安装，尚待完成启动检查。" : " installed. Startup checks pending.");
    if (item.optBoolean("retryable"))
      return target + (zh ? " 安装未完成，草稿已保留。" : " installation didn't finish. The draft was kept.");
    return original;
  }

  private static boolean covered(JSONObject run) {
    for (String key : new String[] {"pending", "unobserved", "gaps"}) {
      JSONArray missing = run.optJSONArray(key);
      if (missing != null && missing.length() > 0) return false;
    }
    JSONArray items = run.optJSONArray("items");
    if (items == null || items.length() == 0) return false;
    for (int i = 0; i < items.length(); i++) {
      JSONObject item = items.optJSONObject(i);
      if (item == null || !"covered".equals(item.optString("status"))) return false;
      JSONArray evidence = item.optJSONArray("evidence");
      if (evidence == null) return false;
      boolean passed = false;
      for (int j = 0; j < evidence.length(); j++) {
        JSONObject witness = evidence.optJSONObject(j);
        if (witness == null || "failed".equals(witness.optString("status"))) return false;
        passed |= "passed".equals(witness.optString("status"));
      }
      if (!passed) return false;
    }
    return true;
  }
}
