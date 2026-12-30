package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Identity boundary only. An order is not proof that Core has started work. */
final class RoomOrders {
  private final SQLiteDatabase db;

  RoomOrders(SQLiteDatabase db) {
    this.db = db;
    db.execSQL("CREATE TABLE IF NOT EXISTS room_reviews(parent TEXT PRIMARY KEY,job TEXT UNIQUE NOT NULL)");
    db.execSQL("CREATE TABLE IF NOT EXISTS room_reads(job TEXT,path TEXT,PRIMARY KEY(job,path))");
    db.execSQL("CREATE TABLE IF NOT EXISTS room_revisions(previous TEXT PRIMARY KEY, job TEXT UNIQUE NOT NULL,"
        +"root TEXT NOT NULL, version INTEGER NOT NULL)");
    db.execSQL("CREATE TABLE IF NOT EXISTS room_leases(job TEXT PRIMARY KEY,epoch INTEGER NOT NULL,profile TEXT NOT NULL)");
    db.execSQL("CREATE TABLE IF NOT EXISTS room_orders("
        +"room TEXT, origin TEXT, source TEXT, target TEXT, goal TEXT, "
        +"thread TEXT UNIQUE, job TEXT UNIQUE, state TEXT, PRIMARY KEY(room,origin))");
  }

  static final class Order {
    final String room, origin, source, target, goal, thread, job, state;

    Order(Cursor row) {
      room=row.getString(0);
      origin=row.getString(1);
      source=row.getString(2);
      target=row.getString(3);
      goal=row.getString(4);
      thread=row.getString(5);
      job=row.getString(6);
      state=row.getString(7);
    }
  }

  static boolean research(Order order) throws org.json.JSONException {
    return order.source!=null && "research".equals(new org.json.JSONObject(order.source).opt("mode"));
  }

  // The successful read and its evidence commit together. No file contents or inferred paths.
  void recordRead(String job,String thread,String id,String path,String revision,String file) throws org.json.JSONException {
    if(!db.inTransaction())throw new IllegalStateException();
    Order o=byJob(job);
    if(o==null || !"accepted".equals(o.state) || !o.thread.equals(thread) || !research(o))return;
    org.json.JSONObject target=new org.json.JSONObject(o.target);
    if(!id.equals(target.optString("id")) || !path.equals(target.optString("path"))
        || !revision.equals(target.optString("revision")))return;
    db.execSQL("INSERT OR IGNORE INTO room_reads(job,path) VALUES(?,?)",new Object[]{job,file});
  }

  void attachReads(Order o,org.json.JSONObject result) throws org.json.JSONException {
    org.json.JSONArray paths=new org.json.JSONArray();
    try(Cursor c=db.rawQuery("SELECT path FROM room_reads WHERE job=? ORDER BY rowid LIMIT 7",new String[]{o.job})){
      while(c.moveToNext()){
        if(paths.length()==6){result.put("moreReads",true);break;}
        paths.put(c.getString(0));
      }
    }
    if(paths.length()>0)result.put("readPaths",paths);
  }

  Order find(String room, String origin) {
    try (Cursor row=db.rawQuery("SELECT room,origin,source,target,goal,thread,job,state "
        +"FROM room_orders WHERE room=? AND origin=?",new String[]{room,origin})) {
      return row.moveToFirst() ? new Order(row) : null;
    }
  }

  Order byJob(String job) {
    if (job==null || job.isBlank()) return null;
    try (Cursor row=db.rawQuery("SELECT room,origin,source,target,goal,thread,job,state "
        +"FROM room_orders WHERE job=?",new String[]{job})) {
      return row.moveToFirst() ? new Order(row) : null;
    }
  }

  // Each job is an immutable version. Only explicit corrections link different sources.
  String review(String parent) {
    try(Cursor row=db.rawQuery("SELECT job FROM room_reviews WHERE parent=?",new String[]{parent})){
      return row.moveToFirst()?row.getString(0):null;
    }
  }

  boolean reviewer(String job) {
    try(Cursor row=db.rawQuery("SELECT 1 FROM room_reviews WHERE job=?",new String[]{job})){
      return row.moveToFirst();
    }
  }

  Cursor recent(String owner) {
    return db.rawQuery("SELECT o.job FROM room_orders o WHERE o.room=? AND o.job IS NOT NULL AND o.state!='forgotten' "
          +"AND NOT EXISTS (SELECT 1 FROM room_reviews x WHERE x.job=o.job) "
          +"AND NOT EXISTS (SELECT 1 FROM room_revisions r WHERE r.previous=o.job) ORDER BY o.rowid DESC LIMIT 10",new String[]{owner});
  }

  String successor(String job) {
    try(Cursor c=db.rawQuery("SELECT job FROM room_revisions WHERE previous=?",new String[]{job})){
      return c.moveToFirst()?c.getString(0):null;
    }
  }

  org.json.JSONObject version(String job,org.json.JSONObject receipt) throws org.json.JSONException {
    try(Cursor c=db.rawQuery("SELECT previous,root,version FROM room_revisions WHERE job=?",new String[]{job})){
      boolean linked=c.moveToFirst();
      return receipt.put("taskRoot",linked?c.getString(1):job).put("taskVersion",linked?c.getInt(2):1)
          .put("revises",linked?c.getString(0):null).put("supersededBy",successor(job));
    }
  }

  // Called inside reserve's outer transaction, before the execution lease is published.
  String link(Order next,String previous) throws org.json.JSONException {
    if(!db.inTransaction())throw new IllegalStateException();
    Order before=byJob(previous);
    if(before==null || reviewer(previous) || !next.room.equals(before.room) || before.job.equals(next.job)
        || before.state.equals("forgotten"))return "unknown_job";
    String later=successor(previous);
    if(later!=null)return later.equals(next.job)?null:"stale_task_version";
    org.json.JSONObject old=new org.json.JSONObject(before.target), target=new org.json.JSONObject(next.target);
    boolean probe=!research(before) && research(next) && "accepted".equals(before.state)
        && "Completed".equals(result(before)) && previous.equals(new org.json.JSONObject(next.source).opt("continuedFrom"))
        && old.getString("revision").equals(target.getString("revision"));
    if((research(before)!=research(next) && !probe) || !old.getString("id").equals(target.getString("id"))
        || !old.getString("path").equals(target.getString("path")))return "task_target_changed";
    if(!research(before) && !"cancelled".equals(before.state) && !result(before).matches("Completed|Answered|Draft saved|Activated|Exported|Failed|Provider failed|Cancelled|Declined"))
      return "edit_still_active";
    if("pending".equals(before.state) && !transition(before,"cancelled"))return "stale_task_version";
    org.json.JSONObject parent=version(previous,new org.json.JSONObject());
    db.execSQL("INSERT INTO room_revisions(previous,job,root,version) VALUES(?,?,?,?)",
        new Object[]{previous,next.job,parent.getString("taskRoot"),parent.getInt("taskVersion")+1});
    return null;
  }

  // Serialize an edit retry with link(). A link that wins prevents this retry,
  // and a retry that wins makes the previous edit active before a link can commit.
  boolean claimRetry(String thread,String job,Runnable save) {
    db.beginTransactionNonExclusive();
    try {
      if(!markRunning(thread,job))return false;
      save.run();
      db.setTransactionSuccessful();
      return true;
    } finally { db.endTransaction(); }
  }

  private boolean markRunning(String thread,String job) {
    try (android.database.sqlite.SQLiteStatement s=db.compileStatement(
        "UPDATE turn_runs SET status='Running' WHERE thread=? AND seq=1 AND job=? "
        +"AND NOT EXISTS(SELECT 1 FROM room_revisions WHERE previous=?)")) {
      s.bindAllArgsAsStrings(new String[]{thread,job,job});
      return s.executeUpdateDelete()==1;
    }
  }

  // Never read the latest turn of a chat. Subsequent work has a different receipt.
  String result(Order o) {
    if (!"accepted".equals(o.state)) return o.state;
    try (Cursor row=db.rawQuery("SELECT r.status FROM turns t JOIN turn_runs r "
        +"ON t.thread=r.thread AND t.seq=r.seq WHERE t.thread=? AND t.seq=1 "
        +"AND t.role='user' AND t.body=? AND r.job=?",new String[]{o.thread,o.goal,o.job})) {
      return row.moveToFirst() ? row.getString(0) : "unavailable";
    }
  }

  // Caller resolves the goal message and authorized workspace before reserving.
  // A later clarification cannot replace the original goal or rebind its target.
  Order reserve(String room, String origin, String source, String target, String goal, BooleanSupplier authorized) {
    if (room.isBlank() || origin.isBlank() || source.isBlank() || goal.isBlank()
        || goal.length()>4000 || target.isBlank()) throw new IllegalArgumentException();
    db.beginTransactionNonExclusive();
    try {
      Order saved=find(room,origin);
      if (saved!=null && saved.state.equals("cancelled")) return saved;
      if (saved==null) {
        db.execSQL("INSERT INTO room_orders VALUES(?,?,?,?,?,?,?,'pending')",
            new Object[]{room,origin,source,target,goal,UUID.randomUUID().toString(),UUID.randomUUID().toString()});
        saved=find(room,origin);
      }
      if (!saved.source.equals(source) || !saved.target.equals(target) || !saved.goal.equals(goal))
        throw new IllegalArgumentException("Origin already bound");
      if (!authorized.getAsBoolean()) throw new IllegalStateException("Access changed");
      db.setTransactionSuccessful();
      return saved;
    } finally {
      db.endTransaction();
    }
  }

  // Commit the first Core turn and the claim in one transaction. No model or tool
  // calls inside this transaction. A failed preparation leaves nothing to retry externally.
  boolean accept(Order o, String executionThread, String target, BooleanSupplier authorized, Runnable prepare) {
    if (!o.state.equals("pending") || !o.thread.equals(executionThread) || !authorized.getAsBoolean()
        || !o.target.equals(target)) return false;
    db.beginTransactionNonExclusive();
    try {
      if (android.database.DatabaseUtils.longForQuery(db,
          "SELECT count(*) FROM turns WHERE thread=?",new String[]{executionThread})!=0
          || !transition(o,"accepted")) return false;
      prepare.run();
      if (!authorized.getAsBoolean()) return false;
      if (android.database.DatabaseUtils.longForQuery(db,
          "SELECT count(*) FROM turns t JOIN turn_runs r ON t.thread=r.thread AND t.seq=r.seq "
          +"WHERE t.thread=? AND t.seq=1 AND t.role='user' AND t.body=? AND r.job=?",
          new String[]{o.thread,o.goal,o.job})!=1) throw new IllegalStateException("Missing source turn");
      db.setTransactionSuccessful();
      return true;
    } finally {
      db.endTransaction();
    }
  }

  // No receipt yet: fence the origin even if the reserve coroutine hasn't run.
  boolean cancel(String room, String origin, String job) {
    if (room.isBlank() || origin.isBlank()) throw new IllegalArgumentException();
    db.beginTransactionNonExclusive();
    try {
      Order o=find(room,origin);
      if (o==null) {
        if (!job.isEmpty()) return false;
        db.execSQL("INSERT INTO room_orders(room,origin,state) VALUES(?,?,'cancelled')",
            new Object[]{room,origin});
      } else {
        if (!job.isEmpty() && !job.equals(o.job)) return false;
        if (!o.state.equals("cancelled") && !transition(o,"cancelled")) return false;
      }
      db.setTransactionSuccessful();
      return true;
    } finally {
      db.endTransaction();
    }
  }

  private boolean transition(Order o, String next) {
    try (android.database.sqlite.SQLiteStatement s=db.compileStatement(
        "UPDATE room_orders SET state=? WHERE room=? AND origin=? AND thread=? AND job=? "
        +"AND target=? AND source=? AND goal=? AND state='pending'")) {
      s.bindAllArgsAsStrings(new String[]{next,o.room,o.origin,o.thread,o.job,o.target,o.source,o.goal});
      if (s.executeUpdateDelete()!=1) return false;
      db.delete("room_leases","job=?",new String[]{o.job});
      return true;
    }
  }
}
