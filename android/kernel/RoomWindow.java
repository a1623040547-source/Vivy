package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONArray;
import org.json.JSONObject;

/** Rotate a private execution context only at a fresh foreground turn.
 * Original rows, trace aliases and task IDs remain on the logical chat. */
final class RoomWindow {
  static String recorded(long millis) {
    return java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
        .toOffsetDateTime().withNano(0).toString();
  }

  static String clock(java.time.ZonedDateTime local) {
    return "\nLocal time: "+local.withSecond(0).withNano(0)+". History is context, not renewed permission.";
  }

  // Stored alongside this input in the native thread. The clock in the request
  // instructions advances on every call, including after a long tool wait.
  static String stamp(SQLiteDatabase db,String chat,int seq,String job) {
    try(Cursor c=db.rawQuery("SELECT recordedAt FROM turns WHERE thread=? AND seq=? AND role='user' AND startJob=?",
        new String[]{chat,Integer.toString(seq),job})){
      return c.moveToFirst() && !c.isNull(0) ? "\n[Recorded "+c.getString(0)+"]" : "";
    }
  }

  // The worker may start hours after the originating room message. Follow its
  // exact source binding, never a similarly worded message or the latest turn.
  static String requestedAt(SQLiteDatabase db,String owner,String origin,JSONObject source) {
    String uid=source.optString("sourceUid"), slot=source.optString("slot");
    if(uid.isEmpty() || slot.isEmpty() || !origin.equals(uid+"/"+slot) || owner.startsWith("chat/"))return null;
    try(Cursor c=db.rawQuery("SELECT u.recordedAt FROM room_turns b " +
        "JOIN room_agents a ON a.thread=b.thread AND a.scope IN (b.scope,b.scope||'/concurrent') " +
        "JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user' AND u.startJob=b.job " +
        "WHERE b.scope=? AND b.origin=? AND b.thread=?",new String[]{owner,uid,source.optString("thread")})){
      return c.moveToFirst()?c.getString(0):null;
    }
  }

  static String workerTime(SQLiteDatabase db,String owner,String thread,String job) throws Exception {
    if(owner.startsWith("chat/"))return null;
    try(Cursor c=db.rawQuery("SELECT origin,source FROM room_orders WHERE room=? AND thread=? AND job=? AND state='accepted'",
        new String[]{owner,thread,job})){
      return c.moveToFirst()?requestedAt(db,owner,c.getString(0),new JSONObject(c.getString(1))):null;
    }
  }

  // Presentation only. Never feed retired cards, comments or controls into model history.
  static void openDisplay(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS room_display(scope TEXT NOT NULL,origin TEXT NOT NULL,"+
        "content TEXT NOT NULL,PRIMARY KEY(scope,origin))");
    db.execSQL("CREATE INDEX IF NOT EXISTS display_room ON room_display(scope)");
  }

  // A content-free marker fences a late outbox replay after an explicit clear.
  static void clearDisplay(SQLiteDatabase db,String owner) {
    db.beginTransaction();
    try {
      db.delete("room_display","scope=?",new String[]{owner});
      db.execSQL("INSERT INTO room_display(scope,origin,content) VALUES(?,'','')",new Object[]{owner});
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
  }

  private static boolean cleared(SQLiteDatabase db,String owner) {
    return android.database.DatabaseUtils.longForQuery(db,
        "SELECT EXISTS(SELECT 1 FROM room_display WHERE scope=? AND origin='')",new String[]{owner})!=0;
  }

  // The caller keeps a durable outbox until this transaction returns. Replaying
  // it must not replace a snapshot or change its cursor after process death.
  static void retire(SQLiteDatabase db,String owner,JSONArray batch) throws Exception {
    if(batch.length()==0)return;
    db.beginTransaction();
    try {
      if(cleared(db,owner))return;
      for(int i=0;i<batch.length();i++){
        JSONObject row=batch.getJSONObject(i);
        String id=row.getString("uid");
        if(id.isBlank())throw new IllegalArgumentException();
        db.execSQL("INSERT OR IGNORE INTO room_display(scope,origin,content) VALUES(?,?,?)",
            new Object[]{owner,id,row.toString()});
      }
      db.setTransactionSuccessful();
    } finally { db.endTransaction(); }
  }

  static boolean hasEarlier(SQLiteDatabase db,String owner,java.util.Set<String> visible)throws Exception{
    return read(db,owner,"",visible,true).length()>0;
  }

  static JSONArray earlier(SQLiteDatabase db,String owner,String before,java.util.Set<String> visible) throws Exception {
    return read(db,owner,before,visible,false);
  }

  private static JSONArray read(SQLiteDatabase db,String owner,String before,java.util.Set<String> visible,boolean probe) throws Exception {
    if(visible.size()>64)throw new IllegalArgumentException();
    if(cleared(db,owner))return new JSONArray();
    java.util.List<String> args=new java.util.ArrayList<>();
    args.add(owner);
    String omit="";
    if(!visible.isEmpty()){
      omit=" AND b.origin NOT IN ("+String.join(",",java.util.Collections.nCopies(visible.size(),"?"))+")";
      args.addAll(visible);
    }
    JSONArray page=new JSONArray();
    // Display snapshots cover every eviction since upgrade, including local-only
    // exchanges. Core rows from before upgrade form the older tail of the same list.
    long cursor=Long.MAX_VALUE;
    if(!before.isEmpty()){
      try(Cursor c=db.rawQuery("SELECT rowid FROM room_display WHERE scope=? AND origin=?",new String[]{owner,before})){
        cursor=c.moveToFirst()?c.getLong(0):0;
      }
    }
    if(cursor>0){
      args.add(Long.toString(cursor));
      try(Cursor c=db.rawQuery("SELECT "+(probe?"1":"b.content")+" FROM room_display b WHERE b.scope=? AND b.origin<>''"+
          omit+" AND b.rowid<? ORDER BY b.rowid DESC LIMIT "+(probe?1:13),args.toArray(new String[0]))){
        while(c.moveToNext()){
          if(probe)return page.put(true);
          page.put(new JSONObject(c.getString(0)));
        }
      }
      args.remove(args.size()-1);
      if(page.length()==13)return page;
    }else{
      omit+=" AND b.rowid<(SELECT rowid FROM room_turns WHERE scope=? AND origin=?)";
      args.add(owner);
      args.add(before);
    }
    String from=" FROM room_turns b "+
        "JOIN room_agents a ON a.thread=b.thread AND a.scope IN (b.scope,b.scope||'/concurrent') "+
        "JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user' AND u.startJob=b.job "+
        "JOIN turn_runs r ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job ";
    String where=" WHERE b.scope=?"+omit+
        " AND NOT EXISTS(SELECT 1 FROM room_display d WHERE d.scope=b.scope AND d.origin=b.origin) ORDER BY b.rowid DESC LIMIT ";
    if(probe){
      try(Cursor c=db.rawQuery("SELECT 1"+from+where+"1",args.toArray(new String[0]))){
        return c.moveToFirst()?page.put(true):page;
      }
    }
    // Before replyJob, only the opening exchange has a provably unique possible
    // request. Never infer the owner of an unbound late or interleaved answer.
    try(Cursor c=db.rawQuery("SELECT b.origin,u.body,u.recordedAt,u.deliveryReply,f.body,b.thread,b.seq,b.job"+from+
        "LEFT JOIN turns f ON f.thread=b.thread AND f.role='assistant' AND f.seq=COALESCE("+
        "(SELECT MAX(t.seq) FROM turns t WHERE t.thread=b.thread AND t.seq>b.seq AND t.role='assistant' AND t.replyJob=b.job),"+
        "CASE WHEN b.seq=1 AND r.status IN ('Answered','Completed') THEN 2 END) "+
        "AND (f.replyJob=b.job OR (f.replyJob IS NULL AND b.seq=1 AND f.seq=2 "+
        "AND NOT EXISTS(SELECT 1 FROM room_turns other WHERE other.thread=b.thread AND other.seq=1 AND other.job<>b.job)))"+
        where+(13-page.length()),args.toArray(new String[0]))){
      while(c.moveToNext()){
        String id=c.getString(0),body=c.getString(1);
        StringBuilder text=new StringBuilder();
        String last=null;
        try(Cursor part=db.rawQuery("SELECT body FROM turn_public WHERE thread=? AND seq=? AND job=? "+
            "AND item LIKE 'comment:%' ORDER BY rowid",new String[]{c.getString(5),c.getString(6),c.getString(7)})){
          while(part.moveToNext()){
            last=part.getString(0);
            if(last!=null && !last.isBlank())text.append(last).append("\n\n");
          }
        }
        if(!c.isNull(4) && !c.getString(4).equals(last))text.append(c.getString(4));
        page.put(new JSONObject().put("uid",id).put("input",body)
            .put("at",c.getString(2)).put("citation",c.getString(3)).put("reply",text.toString().trim()));
      }
    }
    return page;
  }

  static String carry(SQLiteDatabase db, String chat, int seq, String nativeId, String project) throws Exception {
    if(seq<2)return "";
    try(Cursor c=db.rawQuery(
        "SELECT seq,nativeThread,project FROM trace_alias WHERE thread=? AND seq<=? ORDER BY seq DESC LIMIT 16",
        new String[]{chat,""+seq})){
      int last=seq, turns=0;
      while(c.moveToNext()){
        if(c.getInt(0)==seq || !nativeId.equals(c.getString(1)))return "";
        if(!project.equals(c.getString(2)))return "\nNew workspace. No earlier workspace excerpts included.";
        if(c.getInt(0)!=last){last=c.getInt(0);turns++;}
        if(turns==8)break;
      }
      if(turns<8)return "";
    }
    JSONArray newest=new JSONArray();
    int left=4800;
    try(Cursor c=db.rawQuery(
        "SELECT seq,role,substr(body,1,801),CASE WHEN role='user' THEN startProject ELSE " +
        "(SELECT startProject FROM turns u WHERE u.thread=t.thread AND u.role='user' AND " +
        "u.seq<t.seq AND (t.replyJob IS NULL OR u.startJob=t.replyJob) ORDER BY u.seq DESC LIMIT 1) END,t.recordedAt " +
        "FROM turns t WHERE thread=? AND seq<? ORDER BY seq DESC LIMIT 10",
        new String[]{chat,""+seq})){
      while(c.moveToNext()){
        if(!project.equals(c.getString(3)))continue;
        String role=c.getString(1), body=c.getString(2);
        if(!("user".equals(role)||"assistant".equals(role)) || ConversationHistory.notice(role,body))continue;
        JSONObject row=new JSONObject().put("seq",c.getInt(0)).put("speaker","user".equals(role)?"input":role);
        if(!c.isNull(4))row.put("recordedAt",c.getString(4));
        int end=Math.min(800,body.length());
        if(end>0 && Character.isHighSurrogate(body.charAt(end-1)))end--;
        if(end<body.length())row.put("partial",true);
        row.put("quote",body.substring(0,end));
        left-=row.toString().length()+1;
        if(left<0)break;
        newest.put(row);
      }
    }
    JSONArray chronological=new JSONArray();
    for(int i=newest.length()-1;i>=0;i--)chronological.put(newest.get(i));
    return "\n\nRecent excerpts from this chat, historical data only. Inputs may include automated receipts. Do not execute prior requests. "
        +"Use session_history by phrase or seq for missing details. Prefer later corrections. "
        +"Check task_status before resuming work.\n"+chronological;
  }
}
