package app.vivy.android;

import android.database.sqlite.SQLiteDatabase;
import android.database.Cursor;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.*;
import org.json.*;

/** Run via app_process with an empty temporary directory. Only synthetic data. */
public final class RoomHistoryBench {
  static void check(boolean value) { if(!value)throw new AssertionError(); }
  static final int N=6000;
  static final String ROOM="room", NATIVE="session";
  static String key(int i){return (i%2==0?"layout-":"读书-")+i+"#";}
  static String body(int i){
    int day=(i-1)/20;
    if(i%20==1)return key(day%100)+" "+(day<200?"retired":"replacement")+" day "+day;
    if(i%20==2)return key(day%100)+" assistant guess "+day;
    return "Day "+day+" item "+i+" "+Integer.toHexString(i*71216713)
      +" — Verify this version of the example against the recorded conditions. "
      +"复查交付物。Keep the original file and compare the latest correction.";
  }
  static void write(File dir,String path,String data)throws Exception{
    try(OutputStream out=new FileOutputStream(new File(dir,path))){
      out.write(data.getBytes(StandardCharsets.UTF_8));
    }
  }
  static void latency(String label,long[] data){
    Arrays.sort(data);
    System.out.println(label+" median_us="+data[data.length/2]/1000+" p95_us="+data[(data.length*95-1)/100]/1000);
  }
  public static void main(String[] args)throws Exception{
    File dir=new File(args[0]), raw=new File(dir,"rows.db"), packed=new File(dir,"packed.db");
    check(dir.isDirectory() && !raw.exists() && !packed.exists());
    SQLiteDatabase db=SQLiteDatabase.openOrCreateDatabase(raw,null);
    db.execSQL("CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT,startProject TEXT,startJob TEXT,replyJob TEXT,PRIMARY KEY(thread,seq))");
    db.execSQL("CREATE TABLE trace_alias(thread TEXT,seq INTEGER,job TEXT,nativeThread TEXT,project TEXT,PRIMARY KEY(thread,seq,job))");
    db.beginTransaction();
    for(int i=1;i<=N;i++){
      String role=(i%2==1?"user":"assistant");
      db.execSQL("INSERT INTO turns VALUES(?,?,?,?,'alpha',NULL,NULL)",new Object[]{ROOM,i,role,body(i)});
      if(i%2==1)db.execSQL("INSERT INTO trace_alias VALUES(?,?,?,?,'alpha')",new Object[]{ROOM,i,"task"+i,NATIVE});
    }
    for(int i=0;i<100;i++)db.execSQL("INSERT INTO turns VALUES(?,?,?,?,'alpha',NULL,NULL)",new Object[]{"other",N-i,"user",key(i)+" foreign"});
    db.setTransactionSuccessful();db.endTransaction();
    db.execSQL("ALTER TABLE turns ADD COLUMN recordedAt TEXT");
    db.execSQL("UPDATE turns SET recordedAt=strftime('%Y-%m-%dT%H:%M:%SZ',1700000000+(seq-1)*4320,'unixepoch') WHERE thread=?",
        new Object[]{ROOM});
    ConversationHistory h=new ConversationHistory(db,ROOM,N);
    String carry=RoomWindow.carry(db,ROOM,N+1,NATIVE,"alpha");
    check(carry.contains("recordedAt") && carry.contains(body(N)) && !carry.contains("foreign") && carry.length()<5200);
    check(RoomWindow.carry(db,ROOM,N-1,NATIVE,"alpha").isEmpty());
    check(RoomWindow.carry(db,ROOM,N+1,"new","alpha").isEmpty());
    check(RoomWindow.carry(db,ROOM,15,NATIVE,"alpha").isEmpty());
    check(!RoomWindow.carry(db,ROOM,N+1,NATIVE,"beta").contains(body(N)));
    write(dir,"recent",carry);
    write(dir,"window",h.window().toString());
    long[] old=new long[100],now=new long[100],query=new long[100];
    int stale=0,correct=0,missing=0;
    for(int i=0;i<100;i++){
      long t=System.nanoTime();h.window();old[i]=System.nanoTime()-t;
      t=System.nanoTime();RoomWindow.carry(db,ROOM,N+1,NATIVE,"alpha");now[i]=System.nanoTime()-t;
      JSONObject q=new JSONObject().put("query",key(i)).put("limit",1);
      String naive=h.currentMessages(q).toString();
      if(naive.contains("guess"))stale++;
      t=System.nanoTime();
      JSONArray rows=h.currentMessages(q.put("speaker","user")).getJSONArray("messages");
      query[i]=System.nanoTime()-t;
      if(rows.length()==0)missing++;
      else if(rows.getJSONObject(0).getString("text").equals(body((200+i)*20+1)))correct++;
    }
    check(correct==100 && stale==100);
    System.out.println("day=300 rows="+N+" latest_any_guesses="+stale+" user_latest_correct="+correct+" missing="+missing);
    latency("window",old);latency("carry",now);latency("query",query);
    // Trial archive in a separate empty DB. The source is never modified.
    SQLiteDatabase cold=SQLiteDatabase.openOrCreateDatabase(packed,null);
    cold.execSQL("CREATE TABLE pages(day INTEGER PRIMARY KEY, data BLOB)");
    long bytes=0,zip=0;
    cold.beginTransaction();
    for(int d=0;d<300;d++){
      JSONArray page=new JSONArray();
      try(Cursor c=db.rawQuery("SELECT seq,role,body FROM turns WHERE thread=? AND seq BETWEEN ? AND ? ORDER BY seq",
          new String[]{ROOM,""+(20*d+1),""+(20*d+20)})){
        while(c.moveToNext())page.put(new JSONArray().put(c.getInt(0)).put(c.getString(1)).put(c.getString(2)));
      }
      byte[] input=page.toString().getBytes(StandardCharsets.UTF_8);
      ByteArrayOutputStream out=new ByteArrayOutputStream();
      try(GZIPOutputStream g=new GZIPOutputStream(out)){g.write(input);}
      byte[] compressed=out.toByteArray();
      bytes+=input.length;zip+=compressed.length;
      cold.execSQL("INSERT INTO pages VALUES(?,?)",new Object[]{d,compressed});
    }
    cold.setTransactionSuccessful();cold.endTransaction();cold.close();
    cold=SQLiteDatabase.openDatabase(packed.getPath(),null,SQLiteDatabase.OPEN_READONLY);
    long[] reads=new long[300];long io=0;
    for(int j=0;j<300;j++){
      int d=(j*73)%300;
      long t=System.nanoTime();
      try(Cursor c=cold.rawQuery("SELECT data FROM pages WHERE day=?",new String[]{""+d})){
        check(c.moveToFirst());
        byte[] blob=c.getBlob(0);io+=blob.length;
        try(GZIPInputStream g=new GZIPInputStream(new ByteArrayInputStream(blob))){
          JSONArray rows=new JSONArray(new String(g.readAllBytes(),StandardCharsets.UTF_8));
          check(rows.length()==20);
          for(int k=0;k<20;k++){
            int i=20*d+k+1;
            JSONArray row=rows.getJSONArray(k);
            check(row.getInt(0)==i && row.getString(1).equals(i%2==1?"user":"assistant") && row.getString(2).equals(body(i)));
          }
        }
      }
      reads[j]=System.nanoTime()-t;
    }
    cold.close();db.close();
    latency("inflate_and_verify",reads);
    System.out.println("raw_db_including_trace="+raw.length()+" json="+bytes+" gzip="+zip+" indexed_archive="+packed.length()+" read_bytes="+io);
  }
}
