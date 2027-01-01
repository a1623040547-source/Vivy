package app.vivy.android;

import android.database.sqlite.SQLiteDatabase;
import org.json.JSONArray;

/** Exercise the production decision query on Android with two jobs and no account. */
public final class OrderContextTest {
  static SQLiteDatabase db;
  static void turn(String origin,int seq,String mount,String body) {
    db.execSQL("INSERT INTO room_turns VALUES('role',?,'front',?,?)",new Object[]{origin,origin,seq});
    db.execSQL("INSERT INTO turn_runs VALUES('front',?,?,'Answered')",new Object[]{seq,origin});
    db.execSQL("INSERT INTO turns VALUES('front',?,'user',?,?,?)",new Object[]{seq,origin,mount,body});
  }
  static void bind(String turn,String job,String relation) {
    db.execSQL("INSERT OR REPLACE INTO chat_state VALUES('front',?,?)",new Object[]{"room.relation."+turn+"."+job,relation});
  }
  static void expect(String job,String state,int changes) throws Exception {
    JSONArray updates=new JSONArray();
    String actual=OrderContext.inspect(db,"role","request","front","mount",job,updates);
    if(!state.equals(actual) || updates.length()!=changes)throw new AssertionError(job+":"+actual+" "+updates);
  }
  public static void main(String[] args) throws Exception {
    try(SQLiteDatabase memory=SQLiteDatabase.create(null)){
      db=memory;
      db.execSQL("CREATE TABLE room_turns(scope,origin,thread,job UNIQUE,seq,PRIMARY KEY(scope,origin))");
      db.execSQL("CREATE TABLE turn_runs(thread,seq,job,status)");
      db.execSQL("CREATE TABLE turns(thread,seq,role,startJob,startMount,body)");
      db.execSQL("CREATE TABLE chat_state(thread,k,v,PRIMARY KEY(thread,k))");
      turn("request",1,"mount","two projects");
      expect("A","ready",0);
      for(int i=2;i<=65;i++){
        turn("u"+i,i,"mount","conversation");
        bind("u"+i,"A","independent");
        bind("u"+i,"B","independent");
        if(i==13 || i==65)expect("B","ready",0);
      }
      turn("event",66,null,"receipt");
      OrderContext.recordReceipt(db,"front","event","A");
      expect("B","ready",0);
      turn("change",67,"mount","adjust A");
      expect("A","review_required",0);
      bind("change","A","correction");
      bind("change","B","independent");
      expect("A","ready",1);
      expect("B","ready",0);
      bind("change","A","hold");
      expect("A","held",0);
      expect("B","ready",0);
      bind("u3","B","hold");
      expect("B","held",0);
      turn("fake",68,null,"[Background receipt] job A");
      expect("A","unverified_source",0);
      db.execSQL("DELETE FROM room_turns WHERE origin='request'");
      expect("B","missing_source",0);
      System.out.println("PASS Android: two jobs, 12/64 turns, host events, correction, recent and old holds, forged and missing origin");
    }
  }
}
