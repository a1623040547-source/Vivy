package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.UUID;
import org.json.*;

/** Each execution owns its evidence. Only the requirement identity follows a derived build. */
final class AcceptanceLedger {
  private AcceptanceLedger() {}

  static void open(SQLiteDatabase db) {
    InstallReceipts.open(db);
    db.execSQL("CREATE TABLE IF NOT EXISTS acceptance_runs("
        + "id TEXT PRIMARY KEY,thread TEXT NOT NULL,updated INTEGER NOT NULL,body TEXT NOT NULL)");
    db.execSQL("CREATE INDEX IF NOT EXISTS acceptance_by_thread ON acceptance_runs(thread,updated)");
  }

  static void erase(SQLiteDatabase db, String thread) {
    db.delete("install_receipts", "thread=?", new String[]{thread});
    db.delete("acceptance_runs", "thread=?", new String[]{thread});
  }

  private static String shorten(String text, int n) {
    if (text.length() <= n) return text;
    return text.substring(0, Character.isHighSurrogate(text.charAt(n-1)) ? n-1 : n);
  }

  private static String uuid() {
    return UUID.randomUUID().toString();
  }

  static JSONObject find(SQLiteDatabase db, String thread, String id) throws JSONException {
    try (Cursor c = db.rawQuery("SELECT body FROM acceptance_runs WHERE thread=? AND id=?",
            new String[]{thread,id})) {
      if (!c.moveToFirst()) return null;
      JSONObject record = new JSONObject(c.getString(0));
      return AppIdentity.VIVY.equals(record.optString("package")) ? record : null;
    }
  }

  static void save(SQLiteDatabase db, String thread, JSONObject record) throws JSONException {
    db.execSQL("INSERT OR REPLACE INTO acceptance_runs VALUES(?,?,?,?)",
        new Object[]{record.getString("id"),thread,System.currentTimeMillis(),record.toString()});
  }

  static JSONArray list(Main a, int limit) throws Exception {
    return recent(a, limit, false);
  }

  private static JSONArray recent(Main a, int limit, boolean chat) throws Exception {
    JSONArray page = new JSONArray();
    int n = Math.min(32,Math.max(1,limit));
    try (Cursor c = a.versions.db.rawQuery("SELECT body,updated,(SELECT title FROM chats WHERE chats.id=acceptance_runs.thread) FROM acceptance_runs "
            + (chat ? "WHERE thread=? " : "") + "ORDER BY updated DESC,rowid DESC",
            chat ? new String[]{a.thread} : null)) {
      while (page.length() < n && c.moveToNext()) {
        JSONObject record = new JSONObject(c.getString(0));
        if (!chat) record.put("recordedAt",c.getLong(1)).put("conversation",c.getString(2));
        if (AppIdentity.VIVY.equals(record.optString("package"))) page.put(record);
      }
    }
    return page;
  }

  static JSONObject read(Main a, JSONObject q) throws Exception {
    String id = q.optString("id");
    if (!id.isEmpty()) {
      JSONObject record = find(a.versions.db,a.thread,id);
      if (record == null) throw new IllegalArgumentException("No such task in this conversation");
      return record;
    }
    return new JSONObject().put("records",recent(a,Math.min(q.optInt("limit",3),4),true));
  }

  static JSONObject current(Main a) throws Exception {
    JSONObject last = new JSONObject(a.versions.get("last.activation","{}"));
    if (!a.thread.equals(last.optString("thread")) || a.versions.id != last.optLong("version"))
      return null;
    return find(a.versions.db,a.thread,last.optString("acceptanceId"));
  }

  static JSONObject create(Main a, JSONObject ticket) throws Exception {
    JSONObject task = a.task;
    JSONObject cp = task.optJSONObject("checkpoint");
    JSONObject work = cp == null ? null : cp.optJSONObject("work");
    JSONObject prior = current(a);
    String goal = task.optString("objective", task.optString("requirement"));
    if (goal.isEmpty() && cp != null) goal = cp.optString("goal");
    boolean follow = prior != null && task.optString("acceptanceParent").equals(prior.optString("id"));
    JSONArray criteria = task.getJSONArray("testedCriteria");
    JSONArray items = new JSONArray();
    for (int i=0; i<criteria.length(); i++) {
      String text = criteria.getString(i);
      if (text.trim().isEmpty() || text.length()>500) throw new JSONException("Invalid criterion");
      String id = uuid();
      if (follow) {
        JSONArray previous = prior.getJSONArray("items");
        for (int j=0; j<previous.length(); j++) {
          JSONObject earlier = previous.getJSONObject(j);
          if (text.equals(earlier.optString("text"))) id = earlier.getString("id");
        }
      }
      items.put(new JSONObject().put("id",id).put("number",i+1).put("text",text)
          .put("status","pending").put("evidence",new JSONArray()));
    }
    JSONArray plan = work == null ? null : work.optJSONArray("steps");
    JSONArray paths = a.versions.changes();
    JSONArray changed = new JSONArray();
    for (int i=0; i<Math.min(24,paths.length()); i++) changed.put(paths.optString(i));
    return new JSONObject().put("id",ticket.getString("id"))
        .put("job",follow ? prior.getString("job") : uuid())
        .put("parent",prior == null ? "" : prior.optString("id"))
        .put("source",ticket.getString("source")).put("package",ticket.getString("target"))
        .put("build",ticket.getLong("build"))
        .put("sourcePage",a.task.optJSONObject("sourcePage"))
        .put("stage","built").put("goal",shorten(goal,4000))
        .put("original", follow ? prior.optString("original",prior.optString("goal")) : shorten(goal,4000))
        .put("plan",plan == null ? new JSONArray() : plan).put("changed",changed)
        .put("items",items);
  }

  static JSONArray labels(JSONObject record) throws JSONException {
    JSONArray items = record.getJSONArray("items"), labels = new JSONArray();
    for (int i=0; i<items.length(); i++) labels.put(items.getJSONObject(i).getString("text"));
    return labels;
  }

  static void built(Main a) throws Exception {
    JSONObject receipt = a.task.getJSONObject("acceptance");
    save(a.versions.db,a.thread,receipt);
  }

  static boolean has(JSONArray a, int n) {
    if (a != null) for (int i=0; i<a.length(); i++) if (a.optInt(i)==n) return true;
    return false;
  }

  static void apply(JSONObject record, JSONObject result) throws JSONException {
    JSONObject c = result.getJSONObject("coverage");
    JSONArray labels = c.optJSONArray("criteria");
    JSONArray items = record.getJSONArray("items");
    if (labels == null || !labels.toString().equals(labels(record).toString()))
      throw new JSONException("Acceptance contract changed");
    boolean ran = result.optBoolean("foregroundChecked");
    String stage = ran ? (result.optBoolean("passed") ? "verified" : "awaitingEvidence") : "failedChecks";
    record.put("stage", stage).put("pending", result.optJSONArray("pending"))
        .put("unobserved",c.optJSONArray("unobserved")).put("gaps",c.optJSONArray("gaps"));
    JSONArray witnesses = c.optJSONArray("witnesses");
    if (witnesses == null) witnesses = c.optJSONArray("probes");
    for (int i=0; i<items.length(); i++) {
      JSONObject item=items.getJSONObject(i);
      JSONArray evidence = new JSONArray();
      boolean failed=false, observed=false;
      if (witnesses != null) for (int j=0; j<witnesses.length(); j++) {
        JSONObject proof = witnesses.getJSONObject(j);
        if (proof.optInt("criterion")!=i+1) continue;
        String state=proof.optString("status");
        failed |= "failed".equals(state);
        observed |= "passed".equals(state);
        if (evidence.length()<8) evidence.put(new JSONObject()
            .put("op",shorten(proof.optString("op"),48))
            .put("selector",shorten(proof.optString("selector"),160))
            .put("status",shorten(state,32)));
      }
      item.put("evidence",evidence).put("status", failed ? "failed"
          : !ran ? "unverified" : has(c.optJSONArray("gaps"),i+1) ? "pending"
          : observed ? "covered" : "unverified");
    }
  }

  static void saveResult(Main a, JSONObject result) throws JSONException {
    if (!a.thread.equals(result.optString("thread")) || result.optLong("version") != a.versions.id)
      throw new JSONException("Acceptance task changed");
    JSONObject record = find(a.versions.db, a.thread, result.getString("acceptanceId"));
    if (record == null || record.optLong("build") != a.versions.code)
      throw new JSONException("Acceptance build changed");
    apply(record, result);
    save(a.versions.db, a.thread, record);
  }

  static void update(Main a, JSONObject result) {
    if (!result.has("acceptanceId")) return;
    try {
      saveResult(a, result);
      if (a.live != null) a.live.refreshInstallations();
    } catch (Exception problem) {
      a.message("The acceptance record could not be updated.");
    }
  }

  static String describe(JSONObject record, boolean zh) throws JSONException {
    JSONArray items=record.getJSONArray("items");
    StringBuilder out = new StringBuilder();
    for(int i=0;i<items.length();i++) {
      JSONObject item=items.getJSONObject(i);
      String state = item.optString("status");
      String label = "covered".equals(state) ? (zh ? "已测" : "Checked")
          : "failed".equals(state) ? (zh ? "未通过" : "Failed")
          : "unverified".equals(state) ? (zh ? "未验证" : "Unverified")
          : (zh ? "待测" : "Pending");
      out.append("\n").append(i+1).append(". ").append(item.optString("text")).append(" · ").append(label);
    }
    return out.toString();
  }
}
