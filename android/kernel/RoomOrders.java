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
