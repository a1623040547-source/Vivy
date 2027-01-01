package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONArray;
import org.json.JSONObject;

/** Resolve a single order against later user decisions, never a page of chat history. */
final class OrderContext {
  static void recordReceipt(SQLiteDatabase db,String thread,String turn,String receipt) {
    if(!receipt.isBlank() && turn.isBlank())throw new IllegalStateException("Missing receipt turn");
    if(!receipt.isBlank())
      db.execSQL("INSERT INTO chat_state(thread,k,v) VALUES(?,?,?)",
          new Object[]{thread,"room.event."+turn,receipt});
  }

  static String inspect(SQLiteDatabase db,String owner,String origin,String thread,String mount,
                        String job,JSONArray updates) throws Exception {
    // The exact sender must still exist. A synthetic turn is identified by its host-written
    // binding, never by text. A relation to a different order conveys no permission here.
    try(Cursor c=db.rawQuery("""
        SELECT b.origin,b.thread,r.status,b.job,u.startMount,substr(u.body,1,801),m.v
        FROM room_turns b
        LEFT JOIN turn_runs r ON b.thread=r.thread AND b.seq=r.seq AND b.job=r.job
        LEFT JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user' AND u.startJob=b.job
        LEFT JOIN chat_state m ON m.thread=b.thread AND m.k='room.relation.'||b.job||'.'||?
        WHERE b.scope=? AND b.rowid >= (
          SELECT rowid FROM room_turns WHERE scope=? AND origin=? AND thread=?)
          AND NOT EXISTS (SELECT 1 FROM chat_state e WHERE e.thread=b.thread AND e.k='room.event.'||b.job)
        ORDER BY b.rowid DESC
        """,new String[]{job,owner,owner,origin,thread})){
      boolean unresolved=false;
      while(c.moveToNext()){
        String relation=c.getString(6);
        if("hold".equals(relation))return "held";
        if(!"Completed".equals(c.getString(2)) && !"Answered".equals(c.getString(2)))return "unsettled";
        if(c.isNull(5) || !mount.equals(c.getString(4)))return "unverified_source";
        if(origin.equals(c.getString(0)) && thread.equals(c.getString(1)))
          return unresolved?"review_required":"ready";
        if("independent".equals(relation))continue;
        if(!"correction".equals(relation)){unresolved=true;continue;}
        if(c.getString(5).length()>800 || updates.length()>=3)return "review_required";
        updates.put(new JSONObject().put("id",c.getString(3)).put("text",c.getString(5)));
      }
    }
    return "missing_source";
  }
}
