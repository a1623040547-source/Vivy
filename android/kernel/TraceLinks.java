package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Native IDs can change on continuation. A Vivy turn starts at the originating user row. */
final class TraceLinks {
  static void open(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS trace_alias(thread TEXT,seq INTEGER,job TEXT,project TEXT,nativeThread TEXT,nativeTurn TEXT,PRIMARY KEY(thread,seq,job,nativeTurn))");
    db.execSQL("CREATE TABLE IF NOT EXISTS repair_link(source TEXT,seq INTEGER,job TEXT,reader TEXT UNIQUE,through INTEGER,base INTEGER,project TEXT,nativeThread TEXT,nativeTurn TEXT,PRIMARY KEY(source,seq,job))");
    java.util.Set<String> columns=new java.util.HashSet<>();
    // Existing turns retain NULL when no historical origin can be established.
    try(Cursor schema=db.rawQuery("PRAGMA table_info(turns)",null)){
      while(schema.moveToNext())columns.add(schema.getString(1));
    }
    for(String column:new String[]{"startJob TEXT","startProject TEXT","startBase INTEGER","replyJob TEXT","recordedAt TEXT","deliveryReply TEXT","startMount TEXT"})
      if(!columns.contains(column.split(" ")[0]))db.execSQL("ALTER TABLE turns ADD COLUMN "+column);
    db.execSQL("CREATE INDEX IF NOT EXISTS reply_origin ON turns(thread,replyJob) WHERE replyJob IS NOT NULL");
    columns.clear();
    try(Cursor schema=db.rawQuery("PRAGMA table_info(repair_link)",null)){
      while(schema.moveToNext())columns.add(schema.getString(1));
    }
    for(String column:new String[]{"through INTEGER DEFAULT 0","base INTEGER","project TEXT","nativeThread TEXT","nativeTurn TEXT"})
      if(!columns.contains(column.split(" ")[0]))db.execSQL("ALTER TABLE repair_link ADD COLUMN "+column);
    db.execSQL("CREATE TRIGGER IF NOT EXISTS forget_trace AFTER DELETE ON chats BEGIN DELETE FROM trace_alias WHERE thread=OLD.id; DELETE FROM repair_link WHERE source=OLD.id OR reader=OLD.id; END");
  }

  // Called inside the originating message transaction, before any provider callback.
  static void start(SQLiteDatabase db,String thread,int seq,JSONObject task) {
    String job=task.optString("taskId");
    if(job.isEmpty() || !task.has("base"))return;
    JSONObject mount=task.optJSONObject("roomTarget");
    if(task.optBoolean("roomForeground") && mount!=null && !mount.optString("id").isEmpty())
      db.execSQL("UPDATE turns SET startMount=? WHERE thread=? AND seq=? AND role='user' AND startJob IS NULL",
          new Object[]{SessionLog.id(mount.optString("id")),thread,seq});
    db.execSQL("UPDATE turns SET startJob=?,startProject=?,startBase=? WHERE thread=? AND seq=? AND role='user' AND startJob IS NULL",
        new Object[]{job,SessionLog.id(task.optString("projectId")),task.optLong("base"),thread,seq});
  }

  static void bind(SQLiteDatabase db,String thread,int seq,String job,String project,String nativeThread,String nativeTurn) {
    if(seq<=0)return;
    if(!nativeThread.matches("[A-Za-z0-9_-]{1,100}") || !nativeTurn.matches("[A-Za-z0-9_-]{1,100}"))return;
    db.execSQL("INSERT OR IGNORE INTO trace_alias SELECT ?,?,?,?,?,? WHERE EXISTS(SELECT 1 FROM turns WHERE thread=? AND seq=?)",
        new Object[]{thread,seq,job,project,nativeThread,nativeTurn,thread,seq});
  }

  static String turnId(Main a,String thread,int seq) {
    try(Cursor c=a.versions.db.rawQuery("SELECT seq FROM turns WHERE thread=? AND seq<=? AND role='user' ORDER BY seq DESC LIMIT 1",
        new String[]{thread,""+seq})) {
      return c.moveToFirst()?thread+"/"+c.getInt(0):null;
    }
  }

  // Resolve a retained event only when its breakdown is opened. No prompt text in analytics.
  static String[] locate(SQLiteDatabase db,String session,String turn) {
    if(session.isEmpty()||turn.isEmpty()) return null;
    try(Cursor chats=db.rawQuery("SELECT id,title FROM chats",null)){
      while(chats.moveToNext()){
        String thread=chats.getString(0);
        if(!SessionLog.id(thread).equals(session))continue;
        try(Cursor jobs=db.rawQuery("SELECT seq,job FROM trace_alias WHERE thread=? UNION ALL SELECT seq,job FROM turn_runs WHERE thread=? UNION ALL SELECT seq,startJob FROM turns WHERE thread=? AND startJob IS NOT NULL",new String[]{thread,thread,thread})){
          while(jobs.moveToNext())if(SessionLog.id(jobs.getString(1)).equals(turn))
            return new String[]{chats.getString(1),thread+"/"+jobs.getInt(0)};
        }
      }
    }
    return null;
  }

  static boolean hasRepair(SQLiteDatabase db,String source,String job) {
    try(Cursor c=db.rawQuery("SELECT 1 FROM repair_link l JOIN chats c ON c.id=l.reader WHERE l.source=? AND l.job=? LIMIT 1",new String[]{source,job})){
      return c.moveToFirst();
    }
  }

  static void repair(Main a,String thread,String job) {
    a.io.execute(()->{
      try{
        long through=SessionLog.watermark();
        a.runOnUiThread(()->{
          if(!a.isDestroyed() && thread.equals(a.thread))a.sessions.repair(thread,job,through);
        });
      }catch(Exception unavailable){a.runOnUiThread(()->a.message("Diagnostic log unavailable"));}
    });
  }

  // No titles, transcript bodies, raw arguments, paths or provider responses.
  static void writeIndex(SQLiteDatabase db,OutputStream out) throws Exception {
    try(Cursor c=db.rawQuery("SELECT t.thread,t.seq,COALESCE(r.job,t.startJob),COALESCE(t.startBase,r.base),a.job,COALESCE(t.startProject,a.project),a.nativeThread,a.nativeTurn,l.source,l.seq FROM turns t LEFT JOIN turn_runs r ON r.thread=t.thread AND r.seq=t.seq LEFT JOIN trace_alias a ON a.thread=t.thread AND a.seq=t.seq LEFT JOIN repair_link l ON l.reader=t.thread WHERE t.role='user'",null)){
      while(c.moveToNext()){
        String id=c.getString(0);
        JSONObject row=new JSONObject().put("record","turn_ref").put("threadId",id).put("turnId",id+"/"+c.getInt(1))
            .put("session",SessionLog.id(id)).put("turn",SessionLog.id(c.getString(c.isNull(4)?2:4)))
            .put("base",c.getLong(3)).put("project",c.getString(5)).put("nativeThread",c.getString(6)).put("nativeTurn",c.getString(7));
        if(!c.isNull(8))row.put("repairOf",c.getString(8)+"/"+c.getInt(9));
        out.write((row+"\n").getBytes(StandardCharsets.UTF_8));
      }
    }
  }

  static JSONObject query(SQLiteDatabase db,String reader,SessionLog log,JSONObject args)throws Exception{
    String ref=args.optString("ref");
    if(ref.isEmpty()||ref.equals(reader))return log.query(args,null);
    int sep=ref.lastIndexOf('/');
    if(sep<1)throw new IllegalArgumentException();
    String thread=ref.substring(0,sep),seq=ref.substring(sep+1);
    boolean own=reader.equals(thread);
    String sql=own?
        "SELECT COALESCE(r.job,t.startJob),COALESCE(t.startBase,r.base),COALESCE(t.startProject,a.project),a.nativeThread,a.nativeTurn,NULL FROM turns t LEFT JOIN turn_runs r ON r.thread=t.thread AND r.seq=t.seq LEFT JOIN trace_alias a ON a.thread=t.thread AND a.seq=t.seq AND a.job=COALESCE(r.job,t.startJob) WHERE t.thread=? AND t.seq=? AND t.role='user' AND COALESCE(r.job,t.startJob) IS NOT NULL ORDER BY a.rowid DESC LIMIT 1":
        "SELECT job,base,project,nativeThread,nativeTurn,through FROM repair_link WHERE source=? AND seq=? AND reader=?";
    try(Cursor c=db.rawQuery(sql,own?new String[]{thread,seq}:new String[]{thread,seq,reader})){
      if(!c.moveToFirst())throw new IllegalArgumentException();
      String scope=c.getString(2);
      if(scope==null){
        try(Cursor source=db.rawQuery("SELECT project FROM space_context WHERE thread=?",new String[]{thread})){
          scope=source.moveToFirst()?SessionLog.id(source.getString(0)):"";
        }
      }
      SessionLog linked=SessionLog.session(scope,thread);
      String job=SessionLog.id(c.getString(0));
      boolean summary=!own && args.length()==1;
      if(!own)args.put("_through",c.getLong(5));
      JSONObject page=summary?linked.repairSummary(job,c.getLong(5)):
          linked.query(args.put("subtree",job),null);
      if(!own && !ref.equals(failure(db,reader)))throw new IllegalArgumentException();
      return page.put("turnId",ref).put("base",c.getLong(1)).put("project",scope)
          .put("nativeThread",c.getString(3)).put("nativeTurn",c.getString(4));
    }
  }
  static String failure(SQLiteDatabase db,String reader){
    try(Cursor c=db.rawQuery("SELECT source,seq FROM repair_link WHERE reader=?",new String[]{reader})){
      return c.moveToFirst()?c.getString(0)+"/"+c.getInt(1):"";
    }
  }
}
