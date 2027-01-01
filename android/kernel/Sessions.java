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
  static final String LOCAL =
      "('task','draft','unfinished','journal','dialogue','last.activation','composer','editing','goal.open','workspace.link','plan.mode','effort')";
  private final Main a;
  private SQLiteDatabase db;
  private int size;
  PeerSummary peerSummary; // UI thread only. No durable draft or model history.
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

  private final MutableState<Boolean> plan =
      SnapshotStateKt.mutableStateOf(false, SnapshotStateKt.structuralEqualityPolicy());

  boolean planning() { return plan.getValue(); }

  void setPlanning(boolean enabled) {
    if(a.running)return;
    plan.setValue(enabled);
    preference("plan.mode",Boolean.toString(enabled));
  }

  private final MutableState<String> effort =
      SnapshotStateKt.mutableStateOf("",SnapshotStateKt.structuralEqualityPolicy());

  String effort() {
    String stored=effort.getValue();
    return !stored.isEmpty() && stored.startsWith(a.gateway.profileKey()+"/")
        ? stored.substring(stored.indexOf('/')+1) : "";
  }

  void selectEffort(String profile,String level) {
    if(a.running || !a.gateway.profileKey().equals(profile))return;
    String stored=level.isEmpty()?"":profile+"/"+level;
    effort.setValue(stored);
    preference("effort",stored);
  }

  // An authoritative check may complete after the user switches chats or profiles.
  void clearStaleEffort(String owner,String profile,String level) {
    if(!owner.equals(a.thread) || level.isEmpty() || !profile.equals(a.gateway.profileKey()) || !level.equals(effort()))return;
    effort.setValue("");
    preference("effort","");
  }

  private void preference(String key,String value) {
    String chat=a.thread;
    a.workspace.execute(() -> {
      if(chat.equals(a.versions.get("context.id","initial")))
        a.versions.put(key,value);
      else db.execSQL("INSERT OR REPLACE INTO chat_state(thread,k,v) SELECT ?,?,? WHERE EXISTS (SELECT 1 FROM chat_state WHERE thread=?)",
          new Object[]{chat,key,value,chat});
    });
  }

  // One initial screen snapshot, consumed when its restored chat mounts.
  boolean repairChat;
  private String composer;
  private java.util.Map<Integer,JSONObject> initialTurns;
  String takeComposer() {
    String text = composer;
    composer = null;
    return text != null ? text : a.versions.get("composer", "");
  }

  java.util.Map<Integer,JSONObject> takeTurns() throws JSONException {
    var rows = initialTurns;
    initialTurns = null;
    // Startup can finalize the interrupted turn after prefetch, before
    // there is a live screen to receive finishTask's incremental update.
    if (rows != null && a.task != null && !a.running) {
      int seq = TurnStore.seq(a.task);
      JSONObject cached = rows.get(seq);
      if (cached != null && "Running".equals(cached.optString("status"))
          && "Interrupted".equals(a.task.optString("status"))
          && a.thread.equals(a.task.optString("thread"))
          && cached.optString("taskId").equals(a.task.optString("taskId"))) {
        rows.putAll(TurnStore.page(a,seq,seq));
      }
    }
    return rows;
  }

  void restore() throws Exception {
    Versions v = a.versions;
    db = v.db;
    db.execSQL("CREATE TABLE IF NOT EXISTS room_seen(job TEXT PRIMARY KEY,status TEXT NOT NULL)");
    db.execSQL("CREATE TABLE IF NOT EXISTS room_agents(scope TEXT PRIMARY KEY,thread TEXT UNIQUE NOT NULL)");
    db.execSQL("CREATE TABLE IF NOT EXISTS room_openings(scope TEXT NOT NULL,evidence TEXT NOT NULL,uid TEXT UNIQUE NOT NULL,published INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(scope,evidence))");
    db.execSQL("CREATE TABLE IF NOT EXISTS room_turns(scope TEXT,origin TEXT,thread TEXT,job TEXT UNIQUE,seq INTEGER,PRIMARY KEY(scope,origin))");
    RoomWindow.openDisplay(db);
    new RoomOrders(db);
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS chats(id TEXT PRIMARY KEY,title TEXT NOT NULL,updated INTEGER"
            + " NOT NULL,n INTEGER NOT NULL)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS turns(thread TEXT,seq INTEGER,role TEXT NOT NULL,body TEXT NOT"
            + " NULL,PRIMARY KEY(thread,seq))");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS chat_state(thread TEXT,k TEXT,v TEXT,PRIMARY KEY(thread,k))");
    db.execSQL("CREATE TABLE IF NOT EXISTS workspace_creations(thread TEXT,task TEXT,receipt TEXT NOT NULL,"
        +"PRIMARY KEY(thread,task))");
    TraceLinks.open(db);
    db.execSQL("CREATE TABLE IF NOT EXISTS room_comparisons(scope TEXT NOT NULL,id TEXT NOT NULL,origin TEXT NOT NULL,"
        +"thread TEXT NOT NULL,seq INTEGER NOT NULL,job TEXT NOT NULL,target TEXT NOT NULL,source TEXT NOT NULL,"
        +"digestA TEXT NOT NULL,digestB TEXT NOT NULL,PRIMARY KEY(scope,id),UNIQUE(scope,origin),UNIQUE(thread,seq))");
    db.execSQL("CREATE TRIGGER IF NOT EXISTS clear_room_comparison AFTER DELETE ON turns BEGIN "
        +"DELETE FROM room_comparisons WHERE thread=OLD.thread AND seq=OLD.seq; END");
    db.execSQL("CREATE TRIGGER IF NOT EXISTS clear_turn_public AFTER DELETE ON turns BEGIN DELETE FROM turn_public WHERE thread=OLD.thread AND seq=OLD.seq; END");
    db.execSQL("CREATE INDEX IF NOT EXISTS chats_recent ON chats(updated)");
    db.execSQL("CREATE INDEX IF NOT EXISTS chat_pins ON chat_state(thread) WHERE k='pin'");
    db.execSQL("CREATE INDEX IF NOT EXISTS chat_handoffs ON chat_state(thread) WHERE k='workspace.link'");
    ConversationHistory.open(db);
    AcceptanceLedger.open(db);
    restoreSelection();
  }

  private void restoreSelection() throws Exception {
    peerSummary = null;
    Versions v = a.versions;
    a.thread = v.get("context.id", "initial");
    if(a.thread.equals("initial")&&!exists("initial") && v.get("task","{}").equals("{}")){
      a.thread=UUID.randomUUID().toString();
      v.put("context.id",a.thread);
    }
    repairChat=!TraceLinks.failure(db,a.thread).isEmpty();
    a.task = new JSONObject(v.get("task", "{}"));
    if (!a.thread.equals(a.task.optString("thread", a.thread))) a.task = new JSONObject();
    if (a.gateway != null
        && "Running".equals(a.task.optString("status"))
        && a.requests.state(a.thread) == null) {
      TurnStore.interrupted(v, a.thread, a.task);
    }
    if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
      for (var entry : a.getSharedPreferences("reading",0).getAll().entrySet()) {
        String[] parts = String.valueOf(entry.getValue()).split(" ",2);
        if (parts.length == 2) try {
          readingPositions.put(entry.getKey(),new Reading(parts[1],Integer.parseInt(parts[0])));
        } catch (NumberFormatException ignored) {}
      }
    }
    size = length(a.thread);
    a.conversation = window(size);
    effort.setValue(v.get("effort",""));
    plan.setValue(Boolean.parseBoolean(v.get("plan.mode","false")));
    composer = v.get("composer", "");
    int first = size - a.conversation.length() + 1;
    initialTurns = TurnStore.page(a, first, size);
  }

  private int length(String thread) {
    try (Cursor c = db.rawQuery("SELECT n FROM chats WHERE id=?", new String[] {thread})) {
      return c.moveToFirst() ? c.getInt(0) : 0;
    }
  }

  int count() {
    return size;
  }

  String titleForChat(String id) {
    try (Cursor c = db.rawQuery("SELECT title FROM chats WHERE id=?", new String[] {id})) {
      return c.moveToFirst() ? c.getString(0) : "";
    }
  }

  // For an explicit foreground preview, never search for a fallback in older messages.
  String peerText(String thread, int seq, String expected) {
    if (seq <= 0 || expected.isEmpty()) return "";
    try (Cursor c = db.rawQuery(
        "SELECT seq,body FROM turns WHERE thread=? AND role='user' ORDER BY seq DESC LIMIT 1",
        new String[] {thread})) {
      return c.moveToFirst() && c.getInt(0)==seq && expected.equals(c.getString(1)) ? expected : "";
    }
  }

  // Read the visible request, never the expanded instructions sent to a worker.
  String requestTitle(String thread, int seq) {
    if (seq <= 0) return "";
    try (Cursor c = db.rawQuery(
        "SELECT substr(body,1,256) FROM turns WHERE thread=? AND seq=? AND role='user'",
        new String[] {thread, Integer.toString(seq)})) {
      return c.moveToFirst() ? title(c.getString(0)) : "";
    }
  }

  boolean exists(String id) {
    try (Cursor c = db.rawQuery("SELECT 1 FROM chats WHERE id=?", new String[] {id})) {
      return c.moveToFirst();
    }
  }

  String status(String id, String saved) {
    if(a.recovering(id))return "Running";
    String status = a.requests.state(id);
    if (status != null) return status;
    String value = a.thread.equals(id) ? a.task.optString("status") : saved == null ? "" : saved;
    return "Running".equals(value) && !a.thread.equals(id) ? "Interrupted" : value;
  }

  void rename(String id, String name) {
    String next = name.trim().replaceAll("\\s+", " ");
    if (next.isEmpty() || next.codePointCount(0, next.length()) > 60 || !exists(id)) return;
    db.execSQL("UPDATE chats SET title=? WHERE id=?", new Object[] {next, id});
    changed();
  }

  // Navigation preferences belong to the chat even while its task is mounted.
  void pin(String id, boolean enabled) {
    if(enabled) db.execSQL("INSERT OR REPLACE INTO chat_state SELECT id,'pin','1' FROM chats WHERE id=?",new Object[]{id});
    else db.delete("chat_state","thread=? AND k='pin'",new String[]{id});
  }

  // Position is keyed by transcript sequence and row identity, never by a transient list index.
  record Reading(String key, int offset) {}
  private final java.util.Map<String,Reading> readingPositions = new java.util.concurrent.ConcurrentHashMap<>();
  Reading reading(String id) { return readingPositions.get(id); }
  void rememberReading(String id, String key, int offset) {
    Reading next = key == null ? null : new Reading(key,offset);
    Reading old = next == null ? readingPositions.remove(id) : readingPositions.put(id,next);
    if (java.util.Objects.equals(old,next)) return;
    a.workspace.execute(() -> {
      var edit = a.getSharedPreferences("reading",0).edit();
      if (next == null) edit.remove(id); else edit.putString(id,offset+" "+key);
      edit.apply();
    });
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

  // Read backwards and stop at the serialized window budget. Never repeatedly
  // serialize the entire transcript (or materialize the discarded prefix).
  private JSONArray window(int end) throws JSONException {
    java.util.ArrayList<JSONObject> kept = new java.util.ArrayList<>();
    int length = 2;
    try (Cursor c=db.rawQuery("SELECT role,body FROM turns WHERE thread=? AND seq<=? ORDER BY seq DESC LIMIT 60",
        new String[]{a.thread, Integer.toString(end)})) {
      while (c.moveToNext()) {
        JSONObject row=new JSONObject().put("role",c.getString(0)).put("text",c.getString(1));
        length+=row.toString().length()+(kept.isEmpty()?0:1);
        if (!kept.isEmpty() && length>90000) break;
        kept.add(row);
      }
    }
    java.util.Collections.reverse(kept);
    return new JSONArray(kept);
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
      db.execSQL(
          "INSERT OR REPLACE INTO chats(id,title,updated,n) VALUES(?,?,?,0)",
          new Object[] {thread, title(text), now});
    }
    db.execSQL(
        "INSERT INTO turns(thread,seq,role,body,recordedAt) VALUES(?,?,?,?,?)",
        new Object[] {thread, seq, role, text, RoomWindow.recorded(now)});
    db.execSQL("UPDATE chats SET updated=?,n=? WHERE id=?", new Object[] {now, seq, thread});
  }

  boolean finishDetached(String thread, String taskId, String status, String answer) {
    return finishDetached(thread, taskId, status, answer, null, false);
  }

  boolean finishDetached(String thread, String taskId, String status, String answer, JSONObject usage, boolean finalPlan) {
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
        if (finalPlan) task.put("finalPlanSeq",count+1);
        bindAnswer(thread,count+1,task);
        task.put("summary", text.substring(0, Math.min(160, text.length())));
        task.getJSONArray("actions").put("answer");
      }
      task.put("status", status);
      Schedules.INSTANCE.result(db,task,status);
      SessionLog scope=SessionLog.forTask(a,thread,task);
      TaskActivity.detached(task, status, usage,scope);
      TurnStore.record(a.versions,thread,task,TurnStore.draft(db,thread));
      TaskHistory.record(db, thread, task);
      db.execSQL(
          "INSERT OR REPLACE INTO chat_state(thread,k,v) VALUES(?,'chat.status',?)",
          new Object[] {thread, status});
      db.execSQL(
          "UPDATE chat_state SET v=? WHERE thread=? AND k='task'",
          new Object[] {task.toString(), thread});
      db.setTransactionSuccessful();
      TaskActivity.terminal(scope,status,null,task.optInt("steps"));
      TaskNotifications.afterSave(a,thread,task,status);
      TaskWidget.refresh(a);
      return true;
    } catch (Exception error) {
      return false;
    } finally {
      db.endTransaction();
      changed();
    }
  }

  // Called inside the first user-turn transaction. Restarts see either a pending
  // request or a recipient bound to that exact task, never an unclaimed replay.
  private void claimTransfer(String text) {
    try {
      JSONObject link=new JSONObject(a.versions.get("workspace.link","{}"));
      if(!link.has("request") || !text.equals(link.getString("request")))return;
      link.remove("request");
      if(link.has("progress"))link.put("recipient",a.task.getString("taskId"));
      a.versions.put("workspace.link",link.toString());
    } catch(JSONException invalid){throw new IllegalStateException(invalid);}
  }

  // A resumed turn can finish after newer user and assistant messages.
  private void bindAnswer(String thread,int seq,JSONObject task) {
    // The marker lives beside the actual assistant message, with no duplicate plan body.
    if(PlanHandoff.document(task,thread,seq))
      db.execSQL("INSERT OR IGNORE INTO turn_public(thread,seq,job,item,body) VALUES(?,?,?,'plan-document','1')",
          new Object[]{thread,seq,task.optString("taskId")});
    if(task==null || !thread.equals(task.optString("thread")) || !task.optBoolean("roomForeground"))return;
    db.execSQL("UPDATE turns SET replyJob=? WHERE thread=? AND seq=? AND role='assistant' AND EXISTS "+
        "(SELECT 1 FROM room_turns WHERE thread=? AND job=? AND seq=?)",
        new Object[]{task.optString("taskId"),thread,seq,thread,task.optString("taskId"),TurnStore.seq(task)});
  }

  void append(String role, String text) {
    if ("user".equals(role)) peerSummary = null;
    db.beginTransaction();
    try {
      insert(size + 1, role, text);
      if("assistant".equals(role))bindAnswer(a.thread,size+1,a.task);
      if ("user".equals(role)) {
        if (a.tasks.queue.sending()) a.tasks.queue.claim(size + 1);
        else a.attachments.record(size + 1);
        if (a.running && a.thread.equals(a.task.optString("thread")) &&
            TurnStore.seq(a.task)==size+1 && text.equals(a.task.optString("requirement"))) {
          if(size==0)claimTransfer(text);
          TraceLinks.start(db,a.thread,size+1,a.task);
          TurnStore.start(a);
          if(a.task.optBoolean("roomForeground")) {
            if(!a.thread.equals(a.recoveryThread) || !a.agentScope.equals(a.task.optString("roomOwner")))
              throw new IllegalStateException("Unbound agent");
            if(a.agentDelivery!=null)
              db.execSQL("UPDATE turns SET deliveryReply=? WHERE thread=? AND seq=? AND role='user' AND startJob=?",
                  new Object[]{a.agentDelivery,a.thread,size+1,a.task.optString("taskId")});
            OrderContext.recordReceipt(db,a.thread,a.task.optString("taskId"),a.task.optString("roomReceipt"));
            db.execSQL("INSERT INTO room_turns VALUES(?,?,?,?,?)",new Object[]{
                a.agentScope,a.task.optString("roomOrigin"),a.thread,a.task.optString("taskId"),size+1});
          }
          if (a.task.has("executionPlanSeq")) a.versions.put("plan.mode","false");
          a.versions.put("task",a.task.toString());
        }
      }
      if (a.recoveryThread==null && "user".equals(role) && !a.tasks.queue.sending()) db.execSQL("DELETE FROM kv WHERE k='composer'");
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    if ("user".equals(role)) {
      if (a.task.has("executionPlanSeq")) plan.setValue(false);
      a.tasks.queue.committed();
      a.attachments.committed();
    }
    size++;
    if ("assistant".equals(role) && PlanHandoff.document(a.task,a.thread,size) && a.live!=null && a.live.current())
      a.live.publicItem(size,a.task.optString("taskId")+"/plan-document","1");
    changed();
  }

  // Invalidate an empty composer snapshot queued before the import committed.
  private volatile long composerEpoch;

  // Only a foreground, explicitly reviewed transfer may write the empty composer.
  // Receipts stay local. No caller-supplied thread, project or execution parameters.
  // One locally approved exchange per project and chat. Never route using a remote path.
  boolean changePeerLink(String owner,String path,String expected,String next) throws Exception {
    String slot=PeerDraft.slot(owner,path);
    db.beginTransactionNonExclusive();
    try {
      if (!owner.equals(a.versions.get("context.id","initial"))
          || !path.equals(WorkspacePath.resolve(a.space.currentProject()).path)
          || !expected.equals(a.versions.get(slot,""))) return false;
      a.versions.put(slot,next);
      db.setTransactionSuccessful();
      return true;
    } finally { db.endTransaction(); }
  }

  String importPeerDraft(String owner, String path, int count, PeerDraft.Note note) throws Exception {
    if (a.live == null || a.live.trial || !a.live.current() || !a.visible() || a.recoveryThread != null
        || a.busy || a.running || a.live.getWorking() || a.live.getRevisingPlan() || !owner.equals(a.thread) || count != size
        || !a.live.getDraft().isEmpty() || a.attachments.selecting() || a.attachments.hasDraft()
        || a.tasks.queue.getSaving() || !a.tasks.queue.entries().isEmpty() || a.tasks.queue.sending()
        || !note.equals(PeerDraft.parse(note.wire()))) return "blocked";
    String key="peer.accepted:"+note.id();
    db.beginTransactionNonExclusive();
    try {
      if (!a.versions.get(key,"").isEmpty()) return note.replyTo()==null ? "duplicate" : "blocked";
      if (!owner.equals(a.versions.get("context.id","initial")) || length(owner)!=count
          || !a.versions.get("composer","").isEmpty()
          || !path.equals(WorkspacePath.resolve(a.space.currentProject()).path)) return "blocked";
      String slot=PeerDraft.slot(owner,path);
      if (note.request()) {
        if (!a.versions.get(slot,"").isEmpty()) return "blocked";
        a.versions.put(slot,"reply:"+note.id());
      } else if (note.result()) {
        if (!a.versions.get(slot,"").equals("wait:"+note.replyTo())) return "blocked";
        a.versions.put(slot,"");
      }
      saveInput(owner,count,note.text(),false);
      a.versions.put(key,owner);
      composerEpoch++;
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
    a.live.setDraft(note.text());
    if(count==0) changed();
    return "saved";
  }

  void consumeSteeredInput(String thread, String sent) {
    // Earlier snapshots run first. The turn may have grown by the time its receipt arrives.
    a.workspace.execute(() -> db.execSQL(
        "DELETE FROM kv WHERE k='composer' AND v=? AND EXISTS(SELECT 1 FROM kv WHERE k='context.id' AND v=?)",
        new Object[]{sent,thread}));
  }

  void queueInput() {
    long epoch=composerEpoch;
    String thread=a.thread, draft=a.live.getDraft();
    int count=size;
    boolean pending=a.attachments.hasDraft();
    a.workspace.execute(() -> {
      db.beginTransactionNonExclusive();
      try {
        if (epoch==composerEpoch && thread.equals(a.versions.get("context.id","initial")) && length(thread)==count)
          saveInput(thread,count,draft,pending);
        db.setTransactionSuccessful();
      } finally { db.endTransaction(); }
      if (count==0) a.runOnUiThread(this::changed);
    });
  }

  private void saveInput(String thread, int size, String draft, boolean pending) {
    if (size == 0) {
      String input = draft.trim();
      if (input.isEmpty() && !pending) {
        // A queued text snapshot can predate a completed picker import.
        db.delete("chats", "id=? AND n=0 AND NOT EXISTS(SELECT 1 FROM draft_files WHERE thread=?)",
            new String[] {thread,thread});
        db.execSQL("DELETE FROM kv WHERE k='composer'");
        return;
      }
      boolean zh = a.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh");
      String fallback = zh ? "附件草稿" : "Attachment draft";
      db.execSQL(
          "INSERT OR IGNORE INTO chats(id,title,updated,n) VALUES(?,?,?,0)",
          new Object[] {
            thread, input.isEmpty() ? fallback : title(input), System.currentTimeMillis()
          });
    }
    a.versions.put("composer", draft);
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
            && a.agent.checked()
            && !"Installing".equals(a.task.optString("status"));
  }

  // A tap between a worker decision and its next request must not be lost.
  // Keep only the most recent navigation and never move it across a thread change.
  private int navigation;
  void cancelPendingNavigation() { navigation++; }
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
    // A delegated job can still be running in a different Android worker.
    new RoomOrders(db);
    if(android.database.DatabaseUtils.longForQuery(db,
        "SELECT EXISTS(SELECT 1 FROM room_orders o JOIN turn_runs r ON r.thread=o.thread "
        +"AND r.seq=1 AND r.job=o.job WHERE o.thread=? AND o.state='accepted' AND r.status='Running')",
        new String[]{id})!=0)throw new IllegalStateException("Active delegated work");
    db.execSQL("DELETE FROM room_reads WHERE job IN (SELECT job FROM room_orders WHERE thread=?)",new Object[]{id});
    db.execSQL("DELETE FROM room_seen WHERE job IN (SELECT job FROM room_orders WHERE thread=?)",new Object[]{id});
    db.execSQL("UPDATE room_orders SET state='forgotten',goal='',source='' WHERE thread=? AND state='accepted'",new Object[]{id});
    ExportedBuild.forget(a,id);
    rememberReading(id,null,0);
    a.tasks.queue.erase(id);
    a.attachments.erase(id);
    ConversationHistory.forget(db, id);
    AcceptanceLedger.erase(db, id);
    db.delete("workspace_creations","thread=?",new String[]{id});
    db.delete("space_context", "thread=?", new String[] {id});
    db.delete("space_chats", "thread=?", new String[] {id});
    db.delete("previews", "thread=?", new String[] {id});
    db.delete("turns", "thread=?", new String[] {id});
    db.delete("chats", "id=?", new String[] {id});
    db.delete("pending_work", "thread=?", new String[] {id});
    String prefix=PeerDraft.slot(id,"");
    db.execSQL("DELETE FROM kv WHERE substr(k,1,length(?))=?",new String[]{prefix,prefix});
    db.execSQL("UPDATE kv SET v='deleted' WHERE k GLOB 'peer.accepted:*' AND v=?",new String[]{id});
    db.delete("chat_state", "thread=?", new String[] {id});
  }

  // A scheduled visit has no navigation authority. Persist the original chat in
  // the same transaction that stores its composer and mounts the destination.
  private String scheduledReturn;
  boolean bindRoom(RoomOrders.Order order) throws Exception {
    if (a.thread.equals(order.thread) || exists(order.thread)) return false;
    String path=new JSONObject(order.target).getString("path");
    db.beginTransactionNonExclusive();
    try {
      // Never adopt an old mount or history, even when they have no messages.
      if (android.database.DatabaseUtils.longForQuery(db,
          "SELECT EXISTS(SELECT 1 FROM chat_state WHERE thread=?) OR EXISTS(SELECT 1 FROM turns WHERE thread=?)"
          +" OR EXISTS(SELECT 1 FROM turn_runs WHERE thread=?)",new String[]{order.thread,order.thread,order.thread})!=0) return false;
      String bound=a.space.project(order.thread);
      if(bound.isEmpty())a.space.bind(order.thread,path);
      else if(!bound.equals(WorkspacePath.resolve(path).stored()))return false;
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
    return true;
  }

  boolean visit(String id) throws Exception {
    if (!exists(id) || !switchable() || !a.versions.get("job.return","").isEmpty())return false;
    return mountVisit(id);
  }

  private boolean mountVisit(String id) throws Exception {
    scheduledReturn=a.thread;
    try {switchTo(id,false);} finally {scheduledReturn=null;}
    a.restart();
    return true;
  }

  boolean restoreVisit() {
    if(db==null || !db.isOpen())return false;
    String prior=a.versions.get("job.return","");
    if(prior.isEmpty() || !switchable())return false;
    try {
      switchTo(prior,false);
      a.restart();
      return true;
    } catch(Exception unavailable){return false;}
  }

  private void switchTo(String id, boolean eraseCurrent) throws Exception {
    switchTo(id,eraseCurrent,null);
  }

  private void switchTo(String id, boolean eraseCurrent,JSONObject move) throws Exception {
    if(a.recoveryThread!=null || a.recovering(id))throw new IllegalStateException();
    Versions v = a.versions;
    navigation++;
    String prior = a.thread;
    db.beginTransaction();
    try {
      // The side application owns its foreground chat across process restarts.
      if(android.database.DatabaseUtils.longForQuery(db,
          "SELECT EXISTS(SELECT 1 FROM room_agents WHERE thread=?)",new String[]{id})!=0)
        throw new IllegalStateException("Reserved conversation");
      if(move!=null)commitTransfer(move);
      if (eraseCurrent) {
        erase(a.thread);
        JSONObject handoff = new JSONObject(v.get("upgrade", "{}"));
        if (handoff.has("task")
            && a.thread.equals(handoff.optJSONObject("task").optString("thread")))
          db.execSQL("DELETE FROM kv WHERE k='upgrade'");
      } else {
        if (a.live != null) saveInput(prior,size,a.live.getDraft(),a.attachments.hasDraft());
        if (size > 0 || exists(prior)) {
          db.execSQL(
              "INSERT OR REPLACE INTO chat_state(thread,k,v) VALUES(?,'chat.status',?)",
              new Object[] {prior, a.task.optString("status")});
          if (v.changes().length() == 0) db.execSQL("DELETE FROM kv WHERE k='draft'");
          a.requests.saveBuild();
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
      db.delete("chat_state", "thread=? AND k NOT IN ('pin','media.setup')", new String[] {id});
      v.put("context.id", id);
      if(scheduledReturn!=null)v.put("job.return",scheduledReturn);
      else db.delete("kv","k='job.return'",null);
      JSONObject task = new JSONObject(v.get("task", "{}"));
      if (task.optLong("base", -1) != v.id) {
        WorkspaceLedger.preserve(v, id);
        db.execSQL("DELETE FROM kv WHERE k='draft'");
      }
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
    // This transaction only changed the selected chat. Schema checks and
    // migrations belong to opening the database, not every drawer selection.
    if (db == v.db) restoreSelection();
    else restore();
    changed();
  }

  // Use the same folder binding as the workspace picker. Opening a Skill never grants its tools.
  String latest(String path,String scope) throws Exception {
    String stored=WorkspacePath.resolve(path).stored();
    try(Cursor row=db.rawQuery("SELECT id,coalesce(project,'') FROM chats LEFT JOIN space_context ON thread=id "
        +"WHERE coalesce(project,'') IN (?,?) AND coalesce(scope,?)=? "
        +"AND NOT EXISTS(SELECT 1 FROM room_agents a WHERE a.thread=chats.id) "
        +"ORDER BY updated DESC,chats.rowid DESC LIMIT 2",
        new String[]{stored,a.space.previousPath(stored),WorkspacePath.HOST,scope})) {
      while(row.moveToNext()) if(stored.equals(a.space.chatPath(row.getString(0),row.getString(1))))
        return row.getString(0);
      return "";
    }
  }

  JSONObject context() throws Exception {
    JSONObject link=new JSONObject(a.versions.get("workspace.link","{}"));
    JSONObject result=a.space.target().put("session",a.thread);
    if(link.has("from"))result.put("from",link.getString("from")).put("fromPath",link.getString("path"))
        .put("originTask",link.getString("task"));
    result.put("brief",WorkspaceTransfer.accepted(link,a.thread,a.task.optString("taskId"),result.getString("path")));
    result.put("progress",WorkspaceTransfer.active(link,a.thread,a.task.optString("taskId"),result.getString("path")));
    return result;
  }

  JSONObject creation(String thread,String task) throws Exception {
    try(Cursor row=db.rawQuery("SELECT receipt FROM workspace_creations WHERE thread=? AND task=?",
        new String[]{thread,task})){
      return row.moveToFirst()?new JSONObject(row.getString(0)):null;
    }
  }

  // switchTo moves LOCAL between kv and chat_state atomically. Read both the
  // owner and its link on that same transaction snapshot, never the visible chat.
  private JSONObject sourceState(String thread,String key) throws Exception {
    try(Cursor row=db.rawQuery("SELECT v FROM kv WHERE k=? AND coalesce((SELECT v FROM kv WHERE k='context.id'),'initial')=? "
        +"UNION ALL SELECT v FROM chat_state WHERE thread=? AND k=?",new String[]{key,thread,thread,key})){
      return row.moveToFirst()?new JSONObject(row.getString(0)):new JSONObject();
    }
  }

  boolean steerDelivery(String thread,String task,String text) throws Exception {
    boolean mounted=thread.equals(a.thread);
    JSONObject owner=mounted?a.task:sourceState(thread,"task");
    if(!task.equals(owner.optString("taskId")) || !"Running".equals(owner.optString("status")))return true;
    boolean held=InstallScope.held(owner), next=InstallScope.apply(held,text,owner.has("projectId"));
    if(held==next)return next;
    owner.put("installExcluded",next);
    if(mounted)a.versions.put("task",owner.toString());
    else db.execSQL("UPDATE chat_state SET v=? WHERE thread=? AND k='task'",new Object[]{owner.toString(),thread});
    return next;
  }

  private void checkSource(NativeCodex core,String thread,String task,JSONObject target,WorkspaceTransfer.Operation operation) throws Exception {
    WorkspaceTransfer.requireOwner(sourceState(thread,"task"),thread,task,a.versions.id,target,
        WorkspacePath.resolve(a.space.project(thread)).path,core.active() && !a.isDestroyed() && !a.isFinishing(),
        (operation==WorkspaceTransfer.Operation.READ_SOURCE ? core.tools.workspaceRead : core.tools.checkout)
            && a.access.full(),operation);
  }

  JSONObject reference(NativeCodex core,String thread,String task,JSONObject target,JSONObject args) throws Exception {
    JSONObject result;
    checkSource(core,thread,task,target,WorkspaceTransfer.Operation.READ_SOURCE);
    result=a.space.reference(args);
    checkSource(core,thread,task,target,WorkspaceTransfer.Operation.READ_SOURCE);
    return result;
  }

  // Creation and its idempotency receipt commit together. A parked call
  // returns this receipt to the source worker, without navigating another chat.
  JSONObject createAndroid(NativeCodex core,String thread,String task,JSONObject target,JSONObject args) throws Exception {
    db.beginTransactionNonExclusive();
    try {
      checkSource(core,thread,task,target,WorkspaceTransfer.Operation.CREATE_PROJECT);
      JSONObject move=creation(thread,task);
      if(move==null) {
        JSONObject progress=WorkspaceTransfer.active(sourceState(thread,"workspace.link"),
            thread,task,target.getString("path"));
        move=WorkspaceTransfer.creation(thread,task,args,progress);
        a.space.createLocal(args.getString("name"),args.getString("packageId"));
        db.execSQL("INSERT INTO workspace_creations VALUES(?,?,?)",new Object[]{thread,task,move.toString()});
      }
      checkSource(core,thread,task,target,WorkspaceTransfer.Operation.CREATE_PROJECT);
      db.setTransactionSuccessful();
      return move;
    } finally { db.endTransaction(); }
  }

  void handoff(JSONObject move) throws Exception {
    String id=move.getString("session");
    if(!a.thread.equals(move.getString("from")) || !a.running || !a.access.automatic() || a.hasCandidate()
        || !a.task.getString("taskId").equals(move.getString("sourceTask"))
        || a.attachments.hasPending() || a.pending!=null || a.requests.state(id)!=null)throw new IllegalStateException();
    switchTo(id,false,move);
    a.restart();
    if("create".equals(move.getString("mode")))a.live.created();
  }

  // Bind, record the terminal source turn, and mount the target as a single transaction.
  private void commitTransfer(JSONObject move) throws Exception {
    String path=move.getString("path"),id=move.getString("session"),task=a.task.getString("taskId");
    JSONObject pending=creation(a.thread,task);
    if(pending!=null) {
      if(!id.equals(pending.getString("session")) || !path.equals(pending.getString("path")))throw new IllegalStateException();
      move=pending;
    } else if(move.has("created"))throw new IllegalStateException();
    if("create".equals(move.getString("mode"))) {
      if(exists(id))throw new IllegalStateException();
      JSONObject here=context();
      String source=here.getString("path");
      JSONObject progress=WorkspaceTransfer.advance(here.optJSONObject("progress"),task,source,move);
      a.space.bind(id,path);
      JSONObject link=new JSONObject().put("from",a.thread).put("path",source).put("progress",progress)
          .put("task",task).put("request",a.task.getString("requirement"));
      link.put("brief",move.optJSONObject("brief"));
      link.put("installExcluded",InstallScope.held(a.task));
      String plan=a.requests.acceptedPlan();
      if(!plan.isEmpty())link.put("acceptedPlan",plan);
      db.execSQL("INSERT INTO chat_state VALUES(?,'workspace.link',?)",new Object[]{id,link.toString()});
    } else if(!exists(id)||!WorkspacePath.resolve(a.space.project(id)).path.equals(path))throw new IllegalStateException();
    a.task.put("destination",id).put("destinationPath",path);
    a.tasks.finishTask("Transferred");
    JSONObject saved=new JSONObject(a.versions.get("task","{}"));
    if(!task.equals(saved.optString("taskId")) || !id.equals(saved.optString("destination"))
        || !"Transferred".equals(saved.optString("status")))throw new IllegalStateException();
  }

  void develop(String path) {
    String owner=a.thread;
    a.workspace.execute(() -> {
      String previous;
      try { previous=latest(path,WorkspacePath.HOST); }
      catch(Exception missing){return;}
      a.runOnUiThread(() -> {
        if(!owner.equals(a.thread)||a.isDestroyed()||a.isFinishing())return;
        try {
          if(!previous.isEmpty())open(previous);
          else if(!path.equals(a.space.currentProject()))fresh(path);
        } catch(Exception unavailable) { a.message("Workspace unavailable"); }
      });
    });
  }

  void repair(String source,String job,long through) {
    navigate(()->{
      if(!source.equals(a.thread)||repairChat)return;
      int seq;
      String reader;
      try(android.database.Cursor c=db.rawQuery("SELECT r.seq,l.reader FROM turn_runs r LEFT JOIN repair_link l ON l.source=r.thread AND l.seq=r.seq AND l.job=r.job WHERE r.thread=? AND r.job=? AND r.status IN ('Failed','Provider failed','Interrupted')",new String[]{source,job})){
        if(!c.moveToFirst()){a.message("Failure record unavailable");return;}
        seq=c.getInt(0);reader=c.getString(1);
      }
      if(reader!=null && exists(reader)){open(reader);return;}
      if(reader==null){
        reader=UUID.randomUUID().toString();
        db.execSQL("INSERT INTO repair_link(source,seq,job,reader,through,base,project,nativeThread,nativeTurn) SELECT r.thread,r.seq,r.job,?,?,COALESCE(t.startBase,r.base),COALESCE(t.startProject,a.project),a.nativeThread,a.nativeTurn FROM turn_runs r JOIN turns t ON t.thread=r.thread AND t.seq=r.seq LEFT JOIN trace_alias a ON a.thread=r.thread AND a.seq=r.seq AND a.job=r.job WHERE r.thread=? AND r.seq=? AND r.job=? ORDER BY a.rowid DESC LIMIT 1",new Object[]{reader,through,source,seq,job});
      }
      switchTo(reader,false);
      a.restart();
      a.live.created();
      a.tasks.begin(a.outcomes.chinese()
          ?"请根据这次故障日志修复 Vivy 并验证，保留原会话，不重跑原任务。"
          :"Diagnose this failure and verify a fix in Vivy. Keep the original conversation intact and do not repeat its task.");
    });
  }

  // One independent conversation per shared workspace and output. It grants no permissions.
  boolean mediaScopeMatches(String thread,String scope) {
    try (Cursor c=db.rawQuery("SELECT v FROM chat_state WHERE thread=? AND k='media.setup'",new String[]{thread})) {
      return !c.moveToFirst() || c.getString(0).startsWith(scope+"/");
    }
  }

  String mediaChat(String scope,String kind) {
    try (Cursor c=db.rawQuery("SELECT m.thread,s.v FROM chat_state m JOIN chats c ON c.id=m.thread "
        +"LEFT JOIN chat_state s ON s.thread=m.thread AND s.k='chat.status' "
        +"WHERE m.k='media.setup' AND m.v=? ORDER BY m.rowid DESC LIMIT 1",new String[]{scope+"/"+kind})) {
      if (!c.moveToFirst()) return "";
      if ("Cancelled".equals(status(c.getString(0),c.getString(1)))) return "cancelled";
      return c.getString(0);
    }
  }

  private String setupThread,setupSource,setupKind,setupScope;

  void mediaSetup(String scope,String kind,String summary,String goal) throws Exception {
    if (!available()) return;
    if (scope.isEmpty() || !scope.equals(a.space.routineScope()) || !kind.matches("image|audio|video|3d"))
      throw new IllegalStateException();
    String prior=a.thread;
    String id=mediaChat(scope,kind);
    boolean create=id.isEmpty() || id.equals("cancelled");
    if (create) id=UUID.randomUUID().toString();
    if (!id.equals(prior)) {
      switchTo(id,false);
      a.restart();
    } else a.pages.clear();
    setupThread=id;
    if (setupSource==null) setupSource=prior;
    setupScope=scope;
    setupKind=kind;
    if (create) {
      db.execSQL("INSERT OR REPLACE INTO chat_state VALUES(?,'media.setup',?)",new Object[]{id,scope+"/"+kind});
      a.live.created();
      a.tasks.beginSetup(summary,goal);
    }
  }

  // Cover the setup chat first. Remount the source only on leaving Connection,
  // so an unrelated conversation never appears during the return transition.
  boolean returnFromMedia() {
    if (setupThread==null || !setupThread.equals(a.thread)) return false;
    setupThread=null;
    if (setupScope.equals(a.space.routineScope())) a.connections.showMedia(setupKind);
    else { setupSource=null; a.connections.show(null); }
    return true;
  }

  String mediaOrigin() { return setupSource; }

  void restoreMediaOrigin(String source) {
    setupSource=source!=null && !source.isEmpty() && exists(source) ? source : null;
  }

  void leaveMedia() {
    String source=setupSource;
    setupSource=null;
    if (source!=null && !source.equals(a.thread) && exists(source)) open(source);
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

  void follow(String id) {
    if (!exists(id)) {
      a.message(a.outcomes.chinese() ? "会话已删除" : "Chat deleted");
      return;
    }
    if (available()) open(id);
  }

  WidgetRoute.Target openingWidget;

  void openWidget(WidgetRoute.Target target) {
    String id=target.thread();
    if (!TaskWidget.valid(a,target) || a.recovering(id)) {
      a.message(a.getString(R.string.vi_task_gone));
      TaskWidget.refresh(a);
      return;
    }
    if (id.equals(a.thread)) {
      navigation++;
      a.pages.clear();
      a.live.focusWidget(target);
      return;
    }
    navigate(() -> {
      if (!a.visible() || !TaskWidget.valid(a,target) || a.recovering(id)) return;
      switchTo(id,false);
      openingWidget=target;
      try { a.restart(); } finally { openingWidget=null; }
    });
  }

  void open(String id) {
    if(a.recovering(id)){
      navigation++;
      a.viewRecovery(id);
      return;
    }
    if (id.equals(a.thread)) { navigation++; return; }
    navigate(() -> {
      if (!exists(id)) return;
      switchTo(id, false);
      a.restart();
    });
  }

  void delete(String id) {
    if(a.recovering(id))return;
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
          db.setTransactionSuccessful();
        } finally {
          db.endTransaction();
        }
      }
      a.requests.drop(id);
      NativeCodex.forget(a,id);
      TaskNotifications.forget(a,id);
      RoutineProgress.Companion.forget(a,id);
      TaskWidget.refresh(a);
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
