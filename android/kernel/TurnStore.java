package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.json.*;

/** The user's original row owns the timeline. Only unfinished turns retain a continuation. */
final class TurnStore {
  private TurnStore() {}

  static void open(SQLiteDatabase db) {
    db.execSQL("CREATE INDEX IF NOT EXISTS update_visits ON chat_state(k) WHERE k='update.visit'");
    db.execSQL("CREATE TABLE IF NOT EXISTS turn_public(thread TEXT,seq INTEGER,job TEXT,item TEXT,body TEXT,UNIQUE(thread,job,item))");
    db.execSQL("CREATE INDEX IF NOT EXISTS public_sequence ON turn_public(thread,seq)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS turn_runs(thread TEXT,seq INTEGER,job TEXT,owner TEXT,"
            + "base INTEGER,status TEXT,activity TEXT,context TEXT,head TEXT,branch TEXT,"
            + "PRIMARY KEY(thread,seq),UNIQUE(thread,job))");
    db.execSQL(
        "CREATE INDEX IF NOT EXISTS turn_owner ON turn_runs(thread,owner) WHERE context IS NOT"
            + " NULL");
  }

  static java.util.List<String[]> publicPage(SQLiteDatabase db,String thread,int first,int last) {
    java.util.List<String[]> rows=new java.util.ArrayList<>();
    try(Cursor c=db.rawQuery("SELECT seq,job,item,body FROM turn_public WHERE thread=? AND seq BETWEEN ? AND ? ORDER BY rowid",
        new String[]{thread,String.valueOf(first),String.valueOf(last)})) {
      while(c.moveToNext())rows.add(new String[]{c.getString(0),c.getString(1)+"/"+c.getString(2),c.getString(3)});
    }
    return rows;
  }

  // Persist uncertainty before dispatch. A process death cannot silently restore the old goal.
  static boolean reserveSteer(SQLiteDatabase db,String thread,int seq,String job,String id,String text)
      throws JSONException {
    String body=new JSONObject().put("text",text).put("status","uncertain").toString();
    try (android.database.sqlite.SQLiteStatement insert=db.compileStatement(
        "INSERT OR IGNORE INTO turn_public(thread,seq,job,item,body) SELECT ?,?,?,?,? "
        + "WHERE EXISTS(SELECT 1 FROM turns u LEFT JOIN turn_runs r ON r.thread=u.thread AND r.seq=u.seq "
        + "WHERE u.thread=? AND u.seq=? AND u.role='user' AND COALESCE(r.job,u.startJob)=?)")) {
      String n=Integer.toString(seq);
      insert.bindAllArgsAsStrings(new String[]{thread,n,job,"steer:"+id,body,thread,n,job});
      return insert.executeInsert()!=-1;
    } catch (android.database.SQLException | IllegalStateException unavailable) {
      return false;
    }
  }

  // Read only the receipt status. The native transcript remains the source of user text.
  static boolean steeredResume(SQLiteDatabase db,String thread,int seq,String job,String project,
      String nativeThread) throws Exception {
    String sql = "SELECT p.body,a.project,a.nativeThread,EXISTS(SELECT 1 FROM turns t WHERE t.thread=p.thread AND t.seq>p.seq AND t.role='user') "
        + "FROM turn_public p LEFT JOIN trace_alias a ON a.rowid=(SELECT x.rowid FROM trace_alias x "
        + "WHERE x.thread=p.thread AND x.seq=p.seq AND x.job=p.job ORDER BY x.rowid DESC LIMIT 1) "
        + "WHERE p.thread=? AND p.seq=? AND p.job=? AND p.item GLOB 'steer:*' ORDER BY p.rowid";
    boolean accepted=false;
    try(Cursor c=db.rawQuery(sql,new String[]{thread,Integer.toString(seq),job})) {
      while(c.moveToNext()) {
        String status=new JSONObject(c.getString(0)).optString("status");
        if ("rejected".equals(status)) continue;
        if (!"accepted".equals(status) || !java.util.Objects.equals(project,c.getString(1))
            || !nativeThread.equals(c.getString(2)) || c.getInt(3)!=0)
          throw new ModelFailure("checkpoint_missing");
        accepted=true;
      }
    }
    return accepted;
  }

  // Public Core messages only. They do not increment the transcript or enter another prompt.
  static void publish(Main a,String thread,int seq,String job,String item,String body) {
    if(seq<=0||job==null||job.isEmpty()||item.isEmpty()||body.trim().isEmpty())return;
    SQLiteDatabase db=a.versions.db;
    a.workspace.execute(()->{
      if(!db.isOpen())return;
      // Check ownership inside each write. Ordinary chats have only startJob until
      // checkpointed. A retained partial is queued by cancelCurrent before stopping.
      // A user steering receipt may be queued just before the turn finishes.
      // It still belongs to that exact job, even after a final answer or error.
      String owner = "EXISTS (SELECT 1 FROM turns u LEFT JOIN turn_runs r"
          + " ON r.thread=u.thread AND r.seq=u.seq WHERE u.thread=? AND u.seq=?"
          + " AND u.role='user' AND COALESCE(r.job,u.startJob)=?"
          + ((item.startsWith("partial-") || item.startsWith("steer:")) ? ")" : " AND (r.seq IS NULL OR r.status='Running'))");
      String sequence = Integer.toString(seq);
      if (item.startsWith("steer:") || item.startsWith("extension:") || item.equals("render")) {
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("body",body);
        if (db.update("turn_public",values,"thread=? AND seq=? AND job=? AND item=? AND "+owner,
            new String[]{thread,sequence,job,item,thread,sequence,job})>0) {
          renderPublic(a,thread,seq,job,item,body);
          return;
        }
      }
      // A replay, a deleted owner or a conflicting sequence must not create a
      // transient UI-only row after SQLite declined the insert.
      try (android.database.sqlite.SQLiteStatement insert=db.compileStatement(
          "INSERT OR IGNORE INTO turn_public(thread,seq,job,item,body) SELECT ?,?,?,?,? WHERE "+owner)) {
        insert.bindAllArgsAsStrings(new String[]{thread,sequence,job,item,body,thread,sequence,job});
        if(insert.executeInsert()!=-1)renderPublic(a,thread,seq,job,item,body);
      }
    });
  }

  // The task may finish before the workspace queue drains. Replace only the
  // original pending card, never a newer receipt or a different task's row.
  static void finishQuestion(Main a,String thread,int seq,String job,String item,String shown,String body) {
    SQLiteDatabase db=a.versions.db;
    a.workspace.execute(()->{
      if(!db.isOpen())return;
      android.content.ContentValues values=new android.content.ContentValues();
      values.put("body",body);
      String sequence=Integer.toString(seq);
      String target="thread=? AND seq=? AND job=? AND item=? AND body=? AND item LIKE 'ask:%' "
          + "AND EXISTS (SELECT 1 FROM turns u LEFT JOIN turn_runs r ON r.thread=u.thread AND r.seq=u.seq "
          + "WHERE u.thread=? AND u.seq=? AND u.role='user' AND COALESCE(r.job,u.startJob)=?)";
      if(db.update("turn_public",values,target,new String[]{thread,sequence,job,item,shown,thread,sequence,job})==1)
        renderPublic(a,thread,seq,job,item,body);
    });
  }

  private static void renderPublic(Main a,String thread,int seq,String job,String item,String body) {
    a.runOnUiThread(()->{
      if(!a.isDestroyed() && thread.equals(a.thread) && a.live!=null)
        a.live.publicItem(seq,job+"/"+item,body);
    });
  }

  static void status(SQLiteDatabase db, String thread, String job, String status) {
    db.execSQL(
        "UPDATE turn_runs SET status=? WHERE thread=? AND job=?",
        new Object[] {status, thread, job});
  }

  private static String owner(JSONObject t) {
    return t.optString("originTaskId", t.optString("taskId"));
  }

  static int seq(JSONObject t) {
    return t.optInt("historyEnd", -1) + 1;
  }

  private static boolean matches(SQLiteDatabase db, String thread, JSONObject t) {
    if (seq(t) <= 0
        || !thread.equals(t.optString("thread"))
        || t.optString("taskId").isEmpty()
        || t.optBoolean("reviewOnly")
        || t.has("reviewOf")) return false;
    try (Cursor c =
        db.rawQuery(
            "SELECT body FROM turns WHERE thread=? AND seq=? AND role='user'",
            new String[] {thread, "" + seq(t)})) {
      return c.moveToFirst() && c.getString(0).equals(t.optString("requirement"));
    }
  }

  static boolean pausedUpdate(JSONObject t) {
    return "Paused".equals(t.optString("status")) && !t.optBoolean("manual")
        && !t.optBoolean("exportOnly") && !t.has("projectId") && !t.optBoolean("sentMedia")
        && t.optBoolean("deliveryStarted") && t.has("deliveryRevision")
        && AppIdentity.VIVY.equals(t.optString("distributionTarget")) && t.has("distributionPin");
  }

  private static boolean recoverable(JSONObject t) {
    if (pausedUpdate(t)) return true;
    if (t.optBoolean("manual")
        || t.has("transfer")
        || t.has("distributionTarget")
        || t.has("distributionPin")
        || t.has("deliveryStarted")
        || t.has("saveApk")) return false;
    String status = t.optString("status");
    return status.matches("Interrupted|Provider failed|Paused|Failed")
        || ("Cancelled".equals(status) && t.optBoolean("userStopped"));
  }

  private static JSONObject continuation(JSONObject task) throws Exception {
    JSONObject out = new JSONObject();
    // Never copy authorization, intents, decisions, response bodies or candidate handles.
    for (String key :
        new String[] {
          "thread",
          "taskId",
          "installedReceipt",
          "readOnly",
          "waitBuild",
          "waitBase",
          "targetId",
          "planMode",
          "executionPlanSeq",
          "effort",
          "effortProfile",
          "skillBindings",
          "skillCall",
          "scheduledRoutine",
          "originTaskId",
          "historyEnd",
          "requirement",
          "modelAssignment",
          "localReviewJob",
          "roomForeground",
          "roomReceipt",
          "reviewPath",
          "roomOwner",
          "roomOrigin",
          "roomTarget",
          "roomEpoch",
          "roomProfile",
          "objective",
          "base",
          "status",
          "userStopped",
          "deliveryUnattempted",
          "projectId",
          "pending",
          "replying",
          "contracts",
          "sentMedia",
          "draftQuestion",
          "sideQuestion",
          "startedOnDraft",
          "inheritedDraft",
          "installExcluded",
          "selectedDraft",
          "goalId",
          "goalText",
          "goalKind",
          "acceptanceParent",
          "checkpoint",
          "inFlightOp",
          "verification",
          "checks",
          "selectors",
          "requestLiveChecks",
          "turnDialogue",
          "turnProposal",
          "offeredDraft"
        }) {
      if (task.has(key)) out.put(key, task.get(key));
    }
    // RoomExecution checks the original application, thread, origin, job and profile on restore.
    if (task.optBoolean("roomForeground") && !task.has("roomReceipt") && task.has("roomPersona"))
      out.put("roomPersona", task.getString("roomPersona"));
    // Resume only the pinned draft. A fresh build and Android confirmation are required.
    if (pausedUpdate(task)) {
      for (String k : new String[]{"deliveryRevision","deliveryStarted","distributionTarget","distributionPin"})
        out.put(k,task.get(k));
      // Correlate the verified receipt with the original tool call only.
      // UpgradeJournal still checks the provider, transaction and installed source.
      if (task.has("updateCall") && task.has("updateProvider"))
        out.put("updateCall",task.getString("updateCall"))
            .put("updateProvider",task.getString("updateProvider"));
    }
    WorkspaceLedger.inherit(out, task);
    return out;
  }

  static void retainPausedUpdate(SQLiteDatabase db, String thread, JSONObject task) throws Exception {
    if (!pausedUpdate(task) || !matches(db,thread,task)) return;
    db.execSQL("UPDATE turn_runs SET context=? WHERE thread=? AND job=? AND status='Paused' AND base=?",
        new Object[]{continuation(task).toString(),thread,task.getString("taskId"),task.getLong("base")});
  }

  static void record(Versions v, String thread, JSONObject task, String draft) throws Exception {
    SQLiteDatabase db = v.db;
    if (!matches(db, thread, task)) return;
    JSONArray log = task.optJSONArray("activity");
    if (log == null) log = new JSONArray();
    JSONObject last = log.optJSONObject(log.length() - 1);
    if (last != null && !last.has("ms")) last.put("ms", 0);
    boolean keep = recoverable(task) && task.optLong("base", -1) == v.id;
    String head = keep && draft.startsWith(EnvironmentStore.PREFIX) ? draft.substring(4) : null;
    String branch = keep && task.has("mergeHead") ? task.getString("mergeHead") : null;
    db.execSQL(
        "INSERT OR REPLACE INTO turn_runs VALUES(?,?,?,?,?,?,?,?,?,?)",
        new Object[] {
          thread,
          seq(task),
          task.getString("taskId"),
          owner(task),
          task.optLong("base"),
          task.optString("status"),
          log.toString(),
          keep ? continuation(task).toString() : null,
          head,
          branch
        });
  }

  static String draft(SQLiteDatabase db, String thread) {
    try (Cursor c =
        db.rawQuery(
            "SELECT v FROM chat_state WHERE thread=? AND k='draft'", new String[] {thread})) {
      return c.moveToFirst() ? c.getString(0) : "";
    }
  }

  static void interrupted(Versions v, String thread, JSONObject task) throws Exception {
    if (!"Running".equals(task.optString("status"))) return;
    task.put("status", "Interrupted");
    v.db.beginTransaction();
    try {
      record(v, thread, task, v.get("draft", ""));
      TaskHistory.record(v.db, thread, task);
      v.put("task", task.toString());
      v.db.setTransactionSuccessful();
    } finally {
      v.db.endTransaction();
    }
  }

  static void start(Main a) {
    JSONObject t = a.task;
    if (t.optBoolean("draftQuestion") || !a.thread.equals(t.optString("thread"))) return;
    a.versions.db.execSQL(
        "UPDATE turn_runs SET context=NULL,head=NULL,branch=NULL WHERE thread=? AND owner=?"
            + " AND context IS NOT NULL",
        new Object[] {a.thread, owner(t)});
    // Sessions.append owns the transaction. A source binding must be observable
    // while the first provider call is still pending, not only on completion.
    if (t.optBoolean("roomForeground") || t.has("scheduledBy")) {
      try {
        record(a.versions, a.thread, new JSONObject(t.toString()), "");
      } catch (Exception failure) {
        throw new IllegalStateException("Could not bind the active turn",failure);
      }
    }
  }

  static JSONObject presentation(JSONObject t) throws JSONException {
    // Closed rows are append-only. Only the active tail and cumulative counters
    // can change after publication. Never expose either mutable object to Compose.
    JSONArray log = t.optJSONArray("activity"), rows = new JSONArray();
    if (log != null) for (int i=0; i<log.length(); i++) {
      JSONObject row = log.getJSONObject(i);
      rows.put(i+1 == log.length() ? new JSONObject(row.toString()) : row);
    }
    return new JSONObject()
        .put("taskId", t.getString("taskId"))
        .put("status", t.getString("status"))
        .put("activity", rows);
  }

  static java.util.List<JSONObject> transcript(SQLiteDatabase db,String thread,int first,int last) throws JSONException {
    var rows = new java.util.ArrayList<JSONObject>();
    try (Cursor c=db.rawQuery("SELECT role,body FROM turns WHERE thread=? AND seq BETWEEN ? AND ? ORDER BY seq",
        new String[]{thread,""+first,""+last})) {
      while (c.moveToNext()) rows.add(new JSONObject().put("role",c.getString(0)).put("text",c.getString(1)));
    }
    return rows;
  }

  static Map<Integer, JSONObject> activityPage(SQLiteDatabase db,String thread,long base,int first,int last) throws JSONException {
    Map<Integer, JSONObject> rows = new HashMap<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT seq,job,status,activity,context IS NOT NULL AND base=? FROM turn_runs"
                + " WHERE thread=? AND seq BETWEEN ? AND ?",
            new String[] {"" + base, thread, "" + first, "" + last})) {
      while (c.moveToNext())
        rows.put(
            c.getInt(0),
            new JSONObject()
                .put("taskId", c.getString(1))
                .put("status", c.getString(2))
                .put("activity", new JSONArray(c.getString(3)))
                .put("resumable", c.getInt(4) != 0));
    }
    return rows;
  }

  static Map<Integer, JSONObject> page(Main a, int first, int last) throws JSONException {
    Map<Integer,JSONObject> rows = activityPage(a.versions.db,a.thread,a.versions.id,first,last);
    JSONObject t = a.task;
    int seq = seq(t);
    if (seq >= first
        && seq <= last
        && (a.running || !rows.containsKey(seq))
        && matches(a.versions.db, a.thread, t)) rows.put(seq, presentation(t));
    for (Map.Entry<Integer, JSONObject> row : rows.entrySet())
      InstallReceipts.present(a, row.getKey(), row.getValue());
    return rows;
  }

  // An APK update invalidates source proofs. Rebind only intact, draft-free
  // interrupted conversations. Edited branches stay in Workspace for merging.
  static void rebind(Versions v) {
    try (Cursor c=v.db.rawQuery("SELECT thread,job,base,head,context FROM turn_runs WHERE context IS NOT NULL AND base<>? AND branch IS NULL",
        new String[]{""+v.id})) {
      while (c.moveToNext()) {
        try {
          JSONObject t = new JSONObject(c.getString(4));
          if (!matches(v.db,c.getString(0),t) || !recoverable(t) || t.has("projectId")
              || t.has("skillCall") || t.has("merge") || t.has("goalId")
              || t.optLong("base")!=c.getLong(2) || t.optBoolean("selectedDraft")
              || t.optBoolean("sentMedia") || !t.optString("inFlightOp").isEmpty()
              || !c.isNull(3) && !v.store.ref(c.getLong(2)).equals(c.getString(3))) continue;
          JSONObject cp=t.optJSONObject("checkpoint");
          if (cp!=null && (cp.optInt("changed")!=0 || cp.optInt("revision")!=0)) continue;
          for(String k:new String[]{"verification","checks","selectors","requestLiveChecks","turnProposal","offeredDraft","contracts","deliveryUnattempted"}) t.remove(k);
          JSONObject fresh=new JSONObject().put("goal",t.getString("requirement"));
          if(cp!=null && cp.has("turn")) fresh.put("turn",cp.getJSONObject("turn"));
          t.put("base",v.id).put("checkpoint",fresh);
          v.db.execSQL("UPDATE turn_runs SET base=?,context=?,head=NULL WHERE thread=? AND job=? AND base=?",
              new Object[]{v.id,t.toString(),c.getString(0),c.getString(1),c.getLong(2)});
          // A detached chat can still have its old, unedited checkout mounted.
          // An absent draft follows every new base. Drop only the redundant pointer, never a revision.
          if (!c.isNull(3)) {
            String thread=c.getString(0);
            try (Cursor row=v.db.rawQuery("SELECT v FROM chat_state WHERE thread=? AND k='task'",
                new String[]{thread})) {
              if (row.moveToFirst()) {
                JSONObject mounted=new JSONObject(row.getString(0));
                if (c.getString(1).equals(mounted.optString("taskId")) &&
                    thread.equals(mounted.optString("thread")) && mounted.optLong("base")==c.getLong(2))
                  v.db.delete("chat_state","thread=? AND k='draft' AND v=?",
                      new String[]{thread,EnvironmentStore.PREFIX+c.getString(3)});
              }
            }
          }
        } catch(Exception stale) { /* keep the original, inaccessible checkpoint */ }
      }
    }
  }

  // Called in the seed transaction. The installer owns kv.task. Other chats are
  // parked in chat_state and have no turn_runs continuation until interrupted.
  static void upgradePeers(Versions v, long oldBase) throws Exception {
    JSONObject h = new JSONObject(v.get("upgrade","{}"));
    String owner = h.getJSONObject("task").getString("thread");
    if (!owner.equals(v.get("context.id","initial")) || oldBase != h.optLong("base")) return;
    carrySessions(v,oldBase,h.getLong("previousBuild"),owner);
  }

  // External replacements have no installer receipt. Retain the original
  // wait identity only. Resume still requires NativeCodex's persisted proof.
  static void externalUpdate(Versions v,long oldBase,long previous) throws Exception {
    String current=v.get("context.id","initial");
    if(v.get("draft","").isEmpty()) {
      try {
        JSONObject t=new JSONObject(v.get("task","{}"));
        if(canCarry(t,oldBase) && matches(v.db,current,t)) {
          migrateWait(t,oldBase,previous,v.id);
          v.put("task",t.toString());
        }
      } catch(JSONException invalid) { /* Leave unreadable tasks untouched. */ }
    }
    carrySessions(v,oldBase,previous,current);
  }

  private static void migrateWait(JSONObject t,long oldBase,long previous,long active) throws JSONException {
    t.getJSONObject("checkpoint").remove("results");
    t.put("waitBuild",t.optLong("waitBuild",previous))
        .put("waitBase",t.optLong("waitBase",oldBase)).put("base",active);
    for (String key : new String[]{"verification","checks","selectors","requestLiveChecks","turnProposal","offeredDraft","contracts"}) t.remove(key);
  }

  private static void carrySessions(Versions v,long oldBase,long previous,String owner) throws Exception {
    Map<String,JSONObject> waiting = new HashMap<>();
    try (Cursor rows = v.db.rawQuery(
        "SELECT t.thread,t.v FROM chat_state t JOIN chat_state s ON s.thread=t.thread AND s.k='chat.status' AND s.v='Running' WHERE t.k='task' AND t.thread<>? AND NOT EXISTS(SELECT 1 FROM chat_state d WHERE d.thread=t.thread AND d.k='draft')",
        new String[]{owner})) {
      while (rows.moveToNext()) {
        String chat = rows.getString(0);
        try {
          JSONObject t = new JSONObject(rows.getString(1));
          if (!canCarry(t,oldBase) || !matches(v.db,chat,t)) continue;
          migrateWait(t,oldBase,previous,v.id);
          waiting.put(chat,t);
        } catch (JSONException invalid) { /* Keep a malformed peer isolated from the installer. */ }
      }
    }
    for (var entry : waiting.entrySet()) {
      v.db.execSQL("UPDATE chat_state SET v=? WHERE thread=? AND k='task'",
          new Object[]{entry.getValue().toString(),entry.getKey()});
      v.db.execSQL("INSERT OR REPLACE INTO chat_state VALUES(?,'update.visit',?)",
          new Object[]{entry.getKey(),entry.getValue().getString("taskId")});
    }
    // A detached response can finish immediately before replacement. Do not
    // resubmit its turn. TaskQueue checks predecessor, profile and directory.
    v.db.execSQL("INSERT OR REPLACE INTO chat_state SELECT s.thread,'update.visit',q.predecessor FROM chat_state s JOIN task_queue q ON q.thread=s.thread WHERE s.k='chat.status' AND s.v IN ('Completed','Answered','Draft saved','Activated','Exported') AND s.thread<>?",new Object[]{owner});
  }

  private static boolean canCarry(JSONObject t,long base) {
    JSONObject cp=t.optJSONObject("checkpoint");
    return "Running".equals(t.optString("status")) && t.optLong("base")==base
        && cp!=null && (t.has("projectId") || (cp.optInt("changed")==0 && cp.optInt("revision")==0))
        && !t.optBoolean("manual") && !t.optBoolean("userStopped") && !t.optBoolean("sentMedia")
        && !t.optBoolean("selectedDraft") && !t.has("transfer") && !t.has("distributionTarget")
        && !t.has("deliveryStarted") && !t.has("distributionPin") && !t.has("saveApk")
        && !t.has("inFlightOp") && !t.has("mergeHead") && !t.has("reviewInstalled");
  }

  static JSONObject restore(Main a, String job, String project) throws Exception {
    Versions v = a.versions;
    try (Cursor c =
        v.db.rawQuery(
            "SELECT seq,context,activity,head,EXISTS(SELECT 1 FROM chat_attachments m"
                + " WHERE m.thread=r.thread AND m.seq=r.seq) FROM turn_runs r"
                + " WHERE thread=? AND job=? AND context IS NOT NULL AND base=?",
            new String[] {a.thread, job, "" + v.id})) {
      if (!c.moveToFirst()) throw new IOException();
      JSONObject t = new JSONObject(c.getString(1));
      if (!job.equals(t.optString("taskId"))
          || c.getInt(0) != seq(t)
          || !matches(v.db, a.thread, t)
          || (t.has("roomOrigin") && !RoomExecution.INSTANCE.resumable(a,t))
          || !project.equals(t.optString("projectId"))
          || !recoverable(t)
          || t.optLong("base") != v.id) throw new IOException();
      // Local files also have attachment rows. A pinned update already passed
      // the media guard and resumes the exact draft without sending any input.
      if (c.getInt(4) != 0 && !pausedUpdate(t)) t.put("sentMedia", true);
      t.put("activity", new JSONArray(c.getString(2)));
      String ref = EnvironmentStore.PREFIX + (c.isNull(3) ? v.store.ref(v.id) : c.getString(3));
      if (!pausedUpdate(t) && !ref.equals(v.get("draft", ""))) {
        if (a.workspaces.editing() != null || v.changes().length() > 0) throw new IOException();
        JSONObject restored = v.store.read(ref.substring(4));
        v.put("draft", ref);
        v.draft = restored;
      }
      return t;
    }
  }
}
