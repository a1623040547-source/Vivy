package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import androidx.compose.runtime.MutableState;
import androidx.compose.runtime.SnapshotStateKt;
import java.util.UUID;
import org.json.*;

// The transcript is independent of application snapshots, agent checkpoints and preview data.
// Only the selected chat's work is mounted in the existing worker/installer keyspace.
final class Sessions {
  private static final String LOCAL =
      "('task','draft','unfinished','journal','dialogue','last.activation','composer','skills.attached','editing','goal.open')";
  private final Main a;
  private SQLiteDatabase db;
  private int size;
  private final MutableState<Integer> revision =
      SnapshotStateKt.mutableStateOf(0, SnapshotStateKt.structuralEqualityPolicy());

  int observe() {
    return revision.getValue();
  }

  void changed() {
    revision.setValue(revision.getValue() + 1);
  }

  Sessions(Main host) {
    a = host;
  }

  void restore() throws Exception {
    Versions v = a.versions;
    db = v.db;
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS chats(id TEXT PRIMARY KEY,title TEXT NOT NULL,updated INTEGER"
            + " NOT NULL,n INTEGER NOT NULL)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS turns(thread TEXT,seq INTEGER,role TEXT NOT NULL,body TEXT NOT"
            + " NULL,PRIMARY KEY(thread,seq))");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS chat_state(thread TEXT,k TEXT,v TEXT,PRIMARY KEY(thread,k))");
    ConversationHistory.open(db);
    AcceptanceLedger.open(db);
    a.thread = v.get("context.id", "initial");
    a.task = new JSONObject(v.get("task", "{}"));
    if (!a.thread.equals(a.task.optString("thread", a.thread))) a.task = new JSONObject();
    if (a.gateway != null
        && "Running".equals(a.task.optString("status"))
        && a.requests.state(a.thread) == null) {
      TurnStore.interrupted(v, a.thread, a.task);
    }
    size = length(a.thread);
    // Build 17 persisted the last question as a summary, but no transcript.
    // Recover only a complete, attributable exchange. Do not fabricate missing turns.
    if (size == 0
        && "Waiting".equals(a.task.optString("status"))
        && a.thread.equals(a.task.optString("thread"))
        && !a.task.optBoolean("manual")
        && v.get("dialogue", "").isEmpty()
        && !a.task.optString("requirement").isEmpty()
        && a.task.optString("summary").length() > 0
        && a.task.optString("summary").length() < 160) {
      db.beginTransaction();
      try {
        insert(1, "user", a.task.getString("requirement"));
        insert(2, "assistant", a.task.getString("summary"));
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      size = 2;
    }
    a.conversation = window(size);
  }

  private int length(String thread) {
    try (Cursor c = db.rawQuery("SELECT n FROM chats WHERE id=?", new String[] {thread})) {
      return c.moveToFirst() ? c.getInt(0) : 0;
    }
  }

  boolean matchesAnswer(int seq, String text) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM turns WHERE thread=? AND seq=? AND role='assistant' AND body=?",
            new String[] {a.thread, "" + seq, text})) {
      return c.moveToFirst();
    }
  }

  int count() {
    return size;
  }

  private boolean exists(String id) {
    try (Cursor c = db.rawQuery("SELECT 1 FROM chats WHERE id=?", new String[] {id})) {
      return c.moveToFirst();
    }
  }

  private String outgoingRun() {
    JSONObject ticket = a.task.optJSONObject("transfer");
    return ticket != null && a.getPackageName().equals(ticket.optString("from"))
        ? ticket.optString("id") : "";
  }

  private String status(String id, String saved, String run) throws Exception {
    String status = a.requests.state(id);
    if (status != null) return status;
    String value = a.thread.equals(id) ? a.task.optString("status") : saved == null ? "" : saved;
    if ("Awaiting evidence".equals(value)) {
      if (a.thread.equals(id)) run = outgoingRun();
      if (run != null && !run.isEmpty()) {
        JSONObject receipt = AcceptanceLedger.find(db, id, run);
        if (receipt != null && receipt.optBoolean("peerReported")) {
          if ("verified".equals(receipt.optString("stage"))) return "Peer verified";
          if ("failedChecks".equals(receipt.optString("stage"))) return "Peer failed";
        }
      }
    }
    return "Running".equals(value) && !a.thread.equals(id) ? "Interrupted" : value;
  }

  void rename(String id, String name) {
    String next = name.trim().replaceAll("\\s+", " ");
    if (next.isEmpty() || next.codePointCount(0, next.length()) > 60 || !exists(id)) return;
    db.execSQL("UPDATE chats SET title=? WHERE id=?", new Object[] {next, id});
    changed();
  }

  JSONArray list() throws Exception {
    JSONArray items = new JSONArray();
    try (Cursor c =
        db.rawQuery(
            "SELECT id,title,updated,n,cs.v,cr.v,sc.project FROM chats LEFT JOIN space_context sc ON sc.thread=chats.id LEFT JOIN chat_state cs ON"
                + " cs.thread=chats.id AND cs.k='chat.status' LEFT JOIN chat_state cr ON"
                + " cr.thread=chats.id AND cr.k='chat.receipt' ORDER BY updated DESC,chats.rowid"
                + " DESC",
            null)) {
      while (c.moveToNext())
        items.put(
            new JSONObject()
                .put("id", c.getString(0))
                .put("title", c.getString(1))
                .put("directory", c.isNull(6) ? "" : WorkspacePath.resolve(c.getString(6)).path)
                .put("updated", c.getLong(2))
                .put("status", status(c.getString(0), c.getString(4), c.getString(5)))
                .put("count", c.getInt(3)));
    }
    return items;
  }

  JSONArray older(int offset, int limit) throws Exception {
    int last = size - Math.max(0, offset);
    JSONArray rows = new JSONArray();
    if (last <= 0) return rows;
    try (Cursor c =
        db.rawQuery(
            "SELECT role,body FROM turns WHERE thread=? AND seq>? AND seq<=? ORDER BY seq",
            new String[] {
              a.thread, "" + Math.max(0, last - Math.min(60, Math.max(1, limit))), "" + last
            })) {
      while (c.moveToNext())
        rows.put(
            new JSONObject()
                .put("role", "notice".equals(c.getString(0)) ? "assistant" : c.getString(0))
                .put("text", c.getString(1)));
    }
    return rows;
  }

  JSONObject history(JSONObject q) throws Exception {
    if (!a.thread.equals(a.task.optString("thread"))) throw new IllegalStateException();
    return new ConversationHistory(db, a.thread, Math.min(size, a.task.optInt("historyEnd")))
        .query(q);
  }

  JSONArray contextWindow(int end) throws Exception {
    return new ConversationHistory(db, a.thread, Math.min(size, end)).window();
  }

  int referenceState(String source) {
    return ConversationHistory.state(db, a.thread, source);
  }

  void reference(String source, boolean allow) {
    ConversationHistory.reference(db, a.thread, source, allow);
    changed();
  }

  JSONArray window(int end) throws Exception {
    JSONArray rows = older(Math.max(0, size - end), 60);
    while (rows.length() > 1 && rows.toString().length() > 90000) rows.remove(0);
    return rows;
  }

  private static String title(String text) {
    String line = text.trim().replaceAll("\\s+", " ");
    int n = line.codePointCount(0, line.length());
    return n <= 60 ? line : line.substring(0, line.offsetByCodePoints(0, 60)) + "…";
  }

  private void insert(int seq, String role, String text) {
    insert(a.thread, seq, role, text);
  }

  private void insert(String thread, int seq, String role, String text) {
    long now = System.currentTimeMillis();
    if (seq == 1) {
      String heading = thread.equals(a.thread) && !"user".equals(role)
              && a.task.optBoolean("reviewOnly") && a.task.has("transfer")
          ? text.split("\\n", 2)[0] : text;
      db.execSQL(
          "INSERT OR REPLACE INTO chats(id,title,updated,n) VALUES(?,?,?,0)",
          new Object[] {thread, title(heading), now});
    }
    db.execSQL(
        "INSERT INTO turns(thread,seq,role,body) VALUES(?,?,?,?)",
        new Object[] {thread, seq, role, text});
    db.execSQL("UPDATE chats SET updated=?,n=? WHERE id=?", new Object[] {now, seq, thread});
  }

  boolean finishDetached(String thread, String taskId, String status, String answer) {
    return finishDetached(thread, taskId, status, answer, null);
  }

  boolean finishDetached(String thread, String taskId, String status, String answer, JSONObject usage) {
    if (thread.equals(a.thread) || !exists(thread)) return false;
    db.beginTransaction();
    try (Cursor row =
        db.rawQuery(
            "SELECT v FROM chat_state WHERE thread=? AND k='task'", new String[] {thread})) {
      if (!row.moveToFirst()) return false;
      JSONObject task = new JSONObject(row.getString(0));
      if (!taskId.equals(task.optString("taskId"))
          || !"Running".equals(task.optString("status"))
          || !thread.equals(task.optString("thread"))) return false;
      if (answer != null) {
        int count = length(thread);
        if (task.optInt("historyEnd", -2) + 1 != count) return false;
        String text = answer.substring(0, Math.min(16000, answer.length()));
        insert(thread, count + 1, "assistant", text);
        task.put("summary", text.substring(0, Math.min(160, text.length())));
        task.getJSONArray("actions").put("answer");
      }
      task.put("status", status);
      TaskActivity.detached(task, status, usage);
      TurnStore.record(a.versions,thread,task,TurnStore.draft(db,thread));
      TaskHistory.record(db, thread, task);
      db.execSQL(
          "INSERT OR REPLACE INTO chat_state(thread,k,v) VALUES(?,'chat.status',?)",
          new Object[] {thread, status});
      db.execSQL(
          "UPDATE chat_state SET v=? WHERE thread=? AND k='task'",
          new Object[] {task.toString(), thread});
      db.setTransactionSuccessful();
      return true;
    } catch (Exception error) {
      return false;
    } finally {
      db.endTransaction();
      changed();
    }
  }

  void append(String role, String text) {
    db.beginTransaction();
    try {
      insert(size + 1, role, text);
      if ("user".equals(role)) {
        a.attachments.record(size + 1);
        if (a.running && a.thread.equals(a.task.optString("thread")) &&
            TurnStore.seq(a.task)==size+1 && text.equals(a.task.optString("requirement"))) {
          TurnStore.start(a);
          a.versions.put("task",a.task.toString());
        }
      }
      if ("user".equals(role)) db.execSQL("DELETE FROM kv WHERE k='composer'");
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    size++;
    changed();
  }

  void saveInput() {
    if (db == null || !db.isOpen() || a.live == null) return;
    if (size == 0) {
      String input = a.live.getDraft().trim();
      boolean skills = !"[]".equals(a.versions.get("skills.attached", "[]"));
      if (input.isEmpty() && !a.attachments.hasPending() && !skills) {
        db.delete("chats", "id=? AND n=0", new String[] {a.thread});
        db.execSQL("DELETE FROM kv WHERE k='composer'");
        return;
      }
      boolean zh = a.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh");
      String fallback = a.attachments.hasPending()
          ? (zh ? "附件草稿" : "Attachment draft")
          : (zh ? "已选择技能" : "Skills selected");
      db.execSQL(
          "INSERT OR IGNORE INTO chats(id,title,updated,n) VALUES(?,?,?,0)",
          new Object[] {
            a.thread, input.isEmpty() ? fallback : title(input), System.currentTimeMillis()
          });
    }
    a.versions.put("composer", a.live.getDraft());
  }

  private boolean switchable() {
    return
        (!a.running && !a.busy || a.requests.canPark())
            && !a.workspaces.busy()
            && !a.hasCandidate()
            && a.pending == null
            && a.live != null
            && !a.live.pending()
            && a.live.checked
            && a.agent.checked
            && !"Installing".equals(a.task.optString("status"));
  }

  // A tap between a worker decision and its next request must not be lost.
  // Keep only the most recent navigation and never move it across a thread change.
  private int navigation;
  private interface Destination { void open() throws Exception; }

  private void navigate(Destination destination) {
    int ticket = ++navigation;
    String source=a.thread;
    Runnable move = new Runnable() {
      public void run() {
        if (ticket!=navigation || !source.equals(a.thread) || a.isFinishing() || a.isDestroyed()) return;
        if (!switchable()) {
          if (a.running || a.live!=null && a.live.pending()) {
            a.frame.postDelayed(this,100);
            return;
          }
          available();
          return;
        }
        try { destination.open(); }
        catch (Exception error) { a.message("Could not open the conversation."); }
      }
    };
    if (a.running && !switchable())
      a.message(a.outcomes.chinese() ? "当前步骤结束后切换会话" : "Switching after this step");
    move.run();
  }

  boolean available() {
    boolean ok = switchable();
    if (!ok)
      a.message(
          a.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh")
              ? "请等当前操作完成或先停止任务。"
              : "Wait for this step or stop the task before switching chats.");
    return ok;
  }

  private void erase(String id) {
    ExportedBuild.forget(a,id);
    a.attachments.erase(id);
    ConversationHistory.forget(db, id);
    AcceptanceLedger.erase(db, id);
    db.delete("space_context", "thread=?", new String[] {id});
    db.delete("space_chats", "thread=?", new String[] {id});
    db.delete("previews", "thread=?", new String[] {id});
    db.delete("turns", "thread=?", new String[] {id});
    db.delete("chats", "id=?", new String[] {id});
    db.delete("pending_work", "thread=?", new String[] {id});
    db.delete("chat_state", "thread=?", new String[] {id});
  }

  private void switchTo(String id, boolean eraseCurrent) throws Exception {
    Versions v = a.versions;
    navigation++;
    String prior = a.thread;
    db.beginTransaction();
    try {
      if (eraseCurrent) {
        erase(a.thread);
        JSONObject handoff = new JSONObject(v.get("upgrade", "{}"));
        if (handoff.has("task")
            && a.thread.equals(handoff.optJSONObject("task").optString("thread")))
          db.execSQL("DELETE FROM kv WHERE k='upgrade'");
      } else {
        saveInput();
        if (size > 0 || exists(prior)) {
          db.execSQL(
              "INSERT OR REPLACE INTO chat_state(thread,k,v) VALUES(?,'chat.status',?)",
              new Object[] {prior, a.task.optString("status")});
          String run = outgoingRun();
          if (!run.isEmpty())
            db.execSQL(
                "INSERT OR REPLACE INTO chat_state(thread,k,v) VALUES(?,'chat.receipt',?)",
                new Object[] {prior, run});
          if (v.changes().length() == 0) db.execSQL("DELETE FROM kv WHERE k='draft'");
          db.execSQL(
              "INSERT OR REPLACE INTO chat_state(thread,k,v) SELECT ?,k,v FROM kv WHERE k IN "
                  + LOCAL,
              new Object[] {a.thread});
        } else ConversationHistory.forget(db, prior);
      }
      db.execSQL("DELETE FROM kv WHERE k IN " + LOCAL);
      db.execSQL(
          "INSERT INTO kv(k,v) SELECT k,v FROM chat_state WHERE thread=? AND k IN " + LOCAL,
          new Object[] {id});
      db.delete("chat_state", "thread=?", new String[] {id});
      v.put("context.id", id);
      JSONObject task = new JSONObject(v.get("task", "{}"));
      if (task.optLong("base", -1) != v.id) {
        WorkspaceLedger.preserve(v, id);
        db.execSQL("DELETE FROM kv WHERE k='draft'");
      }
      if (eraseCurrent) v.store.collect();
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    if (eraseCurrent) {
      a.requests.drop(prior);
      a.running = false;
      a.busy = false;
    } else a.requests.leave(prior);
    if (!a.space.project(prior).equals(a.space.project(id))) a.authorized = false;
    a.tasks.changeThread();
    a.generation++;
    v.load();
    restore();
    changed();
  }

  void upgradeThread() throws Exception {
    // Never mount an incoming build over a draft or a third-party project's chat.
    switchTo(UUID.randomUUID().toString(), false);
  }

  void fresh() throws Exception {
    fresh(a.space.inheritProject());
  }

  void fresh(String project) throws Exception {
    navigate(() -> {
      String thread = UUID.randomUUID().toString();
      if (!project.isEmpty()) a.space.bind(thread, project);
      switchTo(thread, false);
      a.restart();
      a.live.created();
    });
  }

  void open(String id) {
    if (id.equals(a.thread)) { navigation++; return; }
    navigate(() -> {
      if (!exists(id)) return;
      switchTo(id, false);
      a.restart();
    });
  }

  void delete(String id) {
    if (!exists(id) || id.equals(a.thread) && !available()) return;
    try {
      if (id.equals(a.thread)) {
        switchTo(UUID.randomUUID().toString(), true);
        a.restart();
        a.live.created();
      } else {
        db.beginTransaction();
        try {
          erase(id);
          a.versions.store.collect();
          db.setTransactionSuccessful();
        } finally {
          db.endTransaction();
        }
      }
      a.requests.drop(id);
      changed();
    } catch (Exception e) {
      a.message("Could not delete the conversation.");
    }
  }

  // Optional runtime history tools can explicitly reopen a transcript. Keep
  // the original chat intact, including any pending question and draft.
  void importTranscript(JSONArray rows) throws Exception {
    importTranscript(rows, a.space.inheritProject());
  }

  void importTranscript(JSONArray rows, String project) throws Exception {
    if (!switchable()) throw new IllegalStateException();
    String thread = UUID.randomUUID().toString();
    if (!project.isEmpty()) a.space.bind(thread, project);
    switchTo(thread, false);
    db.beginTransaction();
    try {
      for (int i = 0; i < rows.length(); i++) {
        JSONObject row = rows.getJSONObject(i);
        String role = row.getString("role");
        if ("assistant".equals(role) && "notice".equals(row.optString("kind"))) role = "notice";
        insert(i + 1, role, row.getString("text"));
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    size = rows.length();
  }
}
