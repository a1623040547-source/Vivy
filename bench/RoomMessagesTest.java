package app.vivy.android;

import android.database.sqlite.SQLiteDatabase;
import org.json.*;

/** Synthetic SQLite fixture, independent of any device account or user history. */
public final class RoomMessagesTest {
  private static void check(boolean value){if(!value)throw new AssertionError();}
  static final String OWNER="app/room";
  static JSONObject task;
  static ConversationHistory history;

  static JSONObject page(String json)throws Exception {
    JSONObject p=history.roomMessages(new JSONObject(json),OWNER,task,"");
    for(String sentinel:new String[]{"internal","other-chat","other-job","private-source"})
      check(!p.toString().contains(sentinel));
    return p;
  }
  static void unavailable(String json)throws Exception {
    check("history_unavailable".equals(page(json).getString("error")));
  }

  private static void delegated(SQLiteDatabase db,String source) throws Exception {
    db.beginTransaction();
    try {
      db.execSQL("ALTER TABLE turns ADD COLUMN startMount TEXT");
      db.execSQL("CREATE TABLE imports(thread TEXT,seq INTEGER,position INTEGER,sha TEXT)");
      db.execSQL("CREATE TABLE IF NOT EXISTS room_revisions(previous TEXT PRIMARY KEY)");
      db.execSQL("INSERT INTO imports VALUES('r',1,0,'bound'),('r',101,0,'other'),('c',1,0,'unrelated')");
      db.execSQL("UPDATE turns SET startMount='target' WHERE thread='r' AND seq=1");
      db.execSQL("UPDATE turn_runs SET status='Running' WHERE job='work'");
      JSONObject target=new JSONObject("{id:target,path:'/local/alpha'}");
      db.execSQL("UPDATE room_orders SET source=?,target=? WHERE job='work'",
          new Object[]{new JSONObject(source).put("sourceMount",target).toString(),target.toString()});
      String[] summaries={"Inspect existing loadout.txt.","Change été.md","修订海报.txt","Review a long document"};
      int index=0;
      for(String request:new String[]{"In AtlasTrip save files/loadout.txt for the field crew. The draft says 46 sensors but there are 8 cases of 6. Correct the total and divide them evenly among 3 vans. The crew will rely on this so check the saved file and fix any errors. Do not publish.",
          "Copy the caption to draft/été.md without replacing the original.",
          "只修订 中文/海报.txt，保留其余内容。","x".repeat(1199)+"📎"+"y".repeat(6600)+" keep data/tail.csv"}){
        db.execSQL("UPDATE turns SET body=? WHERE thread='r' AND seq=1",new Object[]{request});
        JSONObject page=RoomWindow.delegatedSource(db,OWNER,"o","work","target",null,x->x);
        JSONArray refs=page.getJSONArray("sourceAttachmentRefs");
        check(refs.length()==1 && refs.getJSONObject(0).getString("ref").equals("r/1/0")
            && refs.getJSONObject(0).getString("sha256").equals("bound"));
        String summary=summaries[index++];
        String input=RoomWindow.assignment(summary,page);
        check(!summary.contains(request) && input.startsWith(summary) && input.contains("r/1/0"));
        check(!input.contains("private-source") && !input.contains("other-job"));
        if(!page.has("next"))check(input.contains(request));
        else check(input.contains("session_history") && !input.contains("data/tail.csv"));
        System.out.println("Source projection "+index+": "+(input.length()-summary.length())+" added UTF-16 units");
        String result=page.getString("userRequest");
        while(page.has("next")){
          page=RoomWindow.delegatedSource(db,OWNER,"o","work","target",
              new JSONObject().put("origin","old").put("offset",page.getInt("next")),x->x);
          result+=page.getString("userRequest");
          check(!page.has("sourceAttachmentRefs"));
        }
        check(request.equals(result));
      }
      check(RoomWindow.assignment("same",null).equals("same"));
      check(RoomWindow.assignment("same",new JSONObject("{origin:old,userRequest:same}")).equals("same"));
      for(String q:new String[]{"{origin:now}","{origin:old,offset:1200}","{origin:old,seq:101}","{origin:old,offset:-1}"})
        check(RoomWindow.delegatedSource(db,OWNER,"o","work","target",new JSONObject(q),x->x)==null);
      check(RoomWindow.delegatedSource(db,"else","o","work","target",null,x->x)==null);
      check(RoomWindow.delegatedSource(db,OWNER,"o","work","other",null,x->x)==null);
      check(RoomWindow.delegatedSource(db,OWNER,"c","work","target",null,x->x)==null);
      check(RoomWindow.delegatedSource(db,OWNER,"o","other","target",null,x->x)==null);
      db.execSQL("UPDATE turn_runs SET status='Cancelled' WHERE job='work'");
      check(RoomWindow.delegatedSource(db,OWNER,"o","work","target",null,x->x)==null);
      db.execSQL("UPDATE turn_runs SET status='Running' WHERE job='work'");
      db.execSQL("INSERT INTO room_revisions(previous) VALUES('work')");
      check(RoomWindow.delegatedSource(db,OWNER,"o","work","target",null,x->x)==null);
      System.out.println("Delegated source: 4 exact, 10 invalid or stale reads rejected");
    } finally {db.endTransaction();}
  }

  private static void temporal(SQLiteDatabase db)throws Exception{
    String start="2026-11-01T01:30-04:00", end="2026-11-01T01:30-05:00";
    String[] times={null,start,"2026-11-01T05:31:00Z","2026-11-01T15:29:59+09:00",end};
    for(int i=0;i<times.length;i++)
      db.execSQL("INSERT INTO turns(thread,seq,role,body,recordedAt) VALUES('ordinary',?,?,?,?)",
          new Object[]{i+1,i==2?"assistant":"user",i==3?"slot"+"a".repeat(4100):"slot",times[i]});
    // A full page of newer material must not mask a time match.
    for(int i=6;i<60;i++)
      db.execSQL("INSERT INTO turns(thread,seq,role,body,recordedAt) VALUES('ordinary',?,'user','slot',?)",new Object[]{i,end});
    ConversationHistory local=new ConversationHistory(db,"ordinary",59);
    JSONObject q=new JSONObject().put("since",start).put("until",end).put("query","slot").put("speaker","user").put("limit",1);
    JSONObject recent=local.currentMessages(q);
    JSONObject row=recent.getJSONArray("messages").getJSONObject(0);
    check(row.getInt("seq")==4 && row.getInt("next")==800 && recent.getBoolean("more"));
    JSONObject older=local.currentMessages(q.put("before",recent.getInt("before")));
    check(!older.getBoolean("more") && older.getJSONArray("messages").getJSONObject(0).getInt("seq")==2);
    check(local.currentMessages(new JSONObject("{until:'2026-11-01T05:30Z'}")).getJSONArray("messages").length()==0);
    check(local.currentMessages(new JSONObject("{seq:1}")).getJSONArray("messages").length()==1);
    check(local.currentMessages(new JSONObject("{seq:4,offset:800}")).getJSONArray("messages").getJSONObject(0).getString("text").length()==3304);
    for(String invalid:new String[]{"{since:'2026-03-01'}","{since:'2026-02-30T05:30Z'}","{seq:1,until:'2026-12-31T00:00Z'}",
        "{since:'2026-01-01T09:00Z',until:'2026-01-01T10:00+01:00'}","{until:42}"}){
      try{local.currentMessages(new JSONObject(invalid)); throw new AssertionError(invalid);}
      catch(IllegalArgumentException expected){}
    }
    System.out.println("PASS time search: DST fold, lower/upper boundaries, legacy lookup, speaker, pagination and bounded recall");
  }

  public static void main(String[] args)throws Exception{
    try(SQLiteDatabase db=SQLiteDatabase.create(null)){
      db.execSQL("CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT,startJob TEXT,startProject TEXT,replyJob TEXT,PRIMARY KEY(thread,seq))");
      db.execSQL("CREATE TABLE turn_runs(thread TEXT,seq INTEGER,job TEXT,status TEXT,activity TEXT,PRIMARY KEY(thread,seq))");
      db.execSQL("CREATE TABLE room_agents(scope TEXT PRIMARY KEY,thread TEXT UNIQUE)");
      db.execSQL("CREATE TABLE room_turns(scope TEXT,origin TEXT,thread TEXT,job TEXT UNIQUE,seq INTEGER,PRIMARY KEY(scope,origin))");
      db.execSQL("CREATE TABLE room_orders(room TEXT,origin TEXT,source TEXT,target TEXT,goal TEXT,thread TEXT,job TEXT,state TEXT,PRIMARY KEY(room,origin))");
      db.execSQL("CREATE TABLE space_context(thread TEXT PRIMARY KEY,scope TEXT,project TEXT)");
      db.execSQL("INSERT INTO room_agents VALUES('app/room','r'),('app/room/concurrent','c'),('else','x')");
      db.execSQL("INSERT INTO room_turns VALUES('app/room','now','r','current',101),('app/room','old','r','original',1),('app/room','peer','c','sibling',1),('else','alien','x','foreign',1)");
      db.execSQL("INSERT INTO turns VALUES('r',101,'user','new task','current','',NULL),('r',1,'user','natural wording','original','',NULL),('c',1,'user','parallel','sibling','',NULL),('x',1,'user','other-chat','foreign','',NULL)");
      for(int n=2;n<=99;n++)
        db.execSQL("INSERT INTO turns VALUES('r',?,'assistant','other-job',NULL,NULL,'unrelated')",new Object[]{n});
      db.execSQL("INSERT INTO turns VALUES('r',100,'assistant','later answer',NULL,NULL,'original'),('c',2,'tool','internal',NULL,NULL,'sibling')");
      db.execSQL("INSERT INTO turn_runs VALUES('r',1,'original','Answered','internal'),('c',1,'sibling','Running','internal'),('x',1,'foreign','Answered','internal'),('o',1,'work','Completed','internal')");
      db.execSQL("INSERT INTO turns VALUES('o',1,'user','public goal','work','',NULL),('o',2,'assistant','public answer',NULL,NULL,NULL),('o',3,'assistant','other-job',NULL,NULL,NULL)");
      String source=new JSONObject().put("sourceUid","old").put("slot","research").put("thread","r").put("preference","private-source").toString();
      db.execSQL("INSERT INTO room_orders VALUES('app/room','old/research',?,?,'public goal','o','work','accepted')",
          new Object[]{source,new JSONObject().put("id","/vivy").toString()});
      db.execSQL("ALTER TABLE turns ADD COLUMN recordedAt TEXT");
      history=new ConversationHistory(db,"r",100);
      task=new JSONObject("{roomForeground:true,roomOwner:'app/room',roomOrigin:'now',thread:'r',targetId:'/vivy',taskId:'current'}");
      check(!page("{seq:1}").toString().contains("recordedAt"));
      db.execSQL("UPDATE turns SET recordedAt='2026-12-29T19:30+08:00' WHERE thread='r' AND seq=1");
      for(String request:new String[]{"{seq:1}", "{query:natural}"})
        check(page(request).getJSONArray("messages").getJSONObject(0).getString("recordedAt").equals("2026-12-29T19:30+08:00"));
      JSONObject dated=page("{job:original,seq:1}").getJSONArray("messages").getJSONObject(0);
      check(dated.getString("recordedAt").equals("2026-12-29T19:30+08:00") && !dated.has("timestamp"));
      temporal(db);
      check(page("{since:'2026-12-29T11:30Z',until:'2026-12-29T11:31Z'}").getJSONArray("messages").length()==1);
      check(page("{since:'2026-12-29T11:30:01Z'}").getJSONArray("messages").length()==0);
      try{page("{job:original,since:'2026-12-29T11:30Z'}");throw new AssertionError();}
      catch(IllegalArgumentException expected){}
      // A stale task survives a topic switch. A later worker/receipt is not a new request.
      String when="2026-12-29T19:30+08:00";
      check(RoomWindow.stamp(db,"r",1,"original").equals("\n[Recorded "+when+"]"));
      check(RoomWindow.stamp(db,"r",1,"current").isEmpty());
      check(RoomWindow.stamp(db,"r",101,"current").isEmpty());
      db.execSQL("UPDATE turns SET recordedAt='2027-01-05T23:00-05:00' WHERE thread='r' AND seq=101");
      db.execSQL("UPDATE turns SET recordedAt='2027-01-06T05:00Z' WHERE thread='o'");
      check(RoomWindow.stamp(db,"r",101,"current").contains("2027-01-05T23:00-05:00"));
      delegated(db,source);
      check(when.equals(RoomWindow.workerTime(db,OWNER,"o","work")));
      check(RoomWindow.workerTime(db,OWNER,"r","work")==null);
      check(RoomWindow.workerTime(db,"else","o","work")==null);
      check(RoomWindow.workerTime(db,OWNER,"o","current")==null);
      check(RoomWindow.requestedAt(db,OWNER,"now/research",new JSONObject(source))==null);
      db.execSQL("UPDATE turns SET recordedAt='2026-12-30T00:10Z' WHERE thread='c' AND seq=1");
      JSONObject parallel=new JSONObject(source).put("thread","c").put("sourceUid","peer");
      check("2026-12-30T00:10Z".equals(RoomWindow.requestedAt(db,OWNER,"peer/research",parallel)));
      check(RoomWindow.requestedAt(db,OWNER,"peer/research",parallel.put("thread","r"))==null);
      java.time.ZonedDateTime before=java.time.ZonedDateTime.parse("2026-11-01T01:55-04:00[America/New_York]");
      check(RoomWindow.clock(before.plusMinutes(10)).contains("01:05-05:00[America/New_York]"));
      check(RoomWindow.clock(before.withZoneSameInstant(java.time.ZoneId.of("Pacific/Honolulu"))).contains("2026-10-31"));
      java.time.ZonedDateTime previous=java.time.ZonedDateTime.parse("2026-12-29T23:45Z");
      check(RoomWindow.clock(previous.plusWeeks(1).withZoneSameInstant(java.time.ZoneId.of("Asia/Tokyo"))).contains("2027-01-06T08:45+09:00[Asia/Tokyo]"));
      check(page("{seq:1,around:4}").getJSONArray("messages").length()==1);
      check(page("{query:natural}").getJSONArray("messages").length()==1);
      check(page("{speaker:assistant}").getJSONArray("messages").length()==1);
      check(page("{limit:1}").getInt("before")==100);
      check(page("{before:100}").getJSONArray("messages").length()==1);
      check(history.currentMessages(new JSONObject("{seq:1}")).has("error"));
      JSONObject first=page("{origin:old,limit:1}");
      check(first.getBoolean("more") && first.getInt("before")==100);
      JSONObject item=first.getJSONArray("messages").getJSONObject(0);
      check(item.getString("id").equals("original/100") && item.getString("timestamp").equals("unknown"));
      check(page("{job:original,before:100}").getJSONArray("messages").getJSONObject(0).getString("text").equals("natural wording"));
      check(page("{job:original,query:ANSWER}").getJSONArray("messages").length()==1);
      check(page("{origin:peer}").getJSONArray("messages").length()==1);
      check(page("{origin:'old/research'}").getJSONArray("messages").length()==2);
      check(page("{job:work,seq:2,around:4}").getJSONArray("messages").length()==2);
      unavailable("{job:work,seq:3}");
      unavailable("{job:foreign}");unavailable("{origin:alien}");unavailable("{job:current}");
      for(String q:new String[]{"{job:work,origin:old}","{job:work,thread:o}","{job:work,project:x}","{job:work,path:x}"}) {
        try{ page(q);throw new AssertionError(); }catch(IllegalArgumentException expected){}
      }
      check(history.roomMessages(new JSONObject("{job:work}"),null,task,"").has("error"));
      task.put("targetId","/another");
      unavailable("{job:work}");
      task.put("targetId","/vivy");
      db.execSQL("INSERT INTO room_orders VALUES('app/room','peer',?,?,'ambiguous','bad','original','accepted')",
          new Object[]{source,new JSONObject().put("id","/vivy").toString()});
      unavailable("{job:original}");unavailable("{origin:peer}");
      db.execSQL("DELETE FROM room_orders WHERE thread='bad'");
      db.execSQL("UPDATE room_orders SET source=?",new Object[]{new JSONObject(source).put("thread","x").toString()});
      unavailable("{job:work}");
      db.execSQL("UPDATE room_orders SET source=?",new Object[]{source});
      db.execSQL("INSERT INTO space_context VALUES('c','another','different')");
      unavailable("{origin:peer}");
      db.execSQL("UPDATE turns SET startProject='different' WHERE thread='r' AND seq=1");
      unavailable("{job:original}");unavailable("{job:work}");
      unavailable("{seq:1,around:4}");unavailable("{seq:100}");
      check(page("{query:natural}").getJSONArray("messages").length()==0);
      check(page("{query:answer}").getJSONArray("messages").length()==0);
      db.execSQL("UPDATE turns SET startProject='' WHERE thread='r' AND seq=1");
      db.execSQL("INSERT INTO space_context VALUES('o','@device','/local/org.example'),('r','@device','/local/org.example')");
      db.execSQL("UPDATE turns SET startProject='project-key' WHERE role='user' AND thread IN ('o','r')");
      db.execSQL("UPDATE room_orders SET target=?",new Object[]{new JSONObject().put("id","@device/org.example").toString()});
      task.put("targetId","@device/org.example");
      check(history.roomMessages(new JSONObject("{job:work}"),OWNER,task,"project-key").getJSONArray("messages").length()==2);
      db.execSQL("UPDATE room_orders SET state='forgotten'");
      check(history.roomMessages(new JSONObject("{job:work}"),OWNER,task,"project-key").has("error"));
      unavailable("{job:work}");
      db.execSQL("ALTER TABLE turns ADD COLUMN deliveryReply TEXT");
      db.execSQL("UPDATE turns SET deliveryReply='PDF draft' WHERE thread='r' AND seq=1");
      db.execSQL("CREATE TABLE turn_public(thread TEXT,seq INTEGER,job TEXT,item TEXT,body TEXT)");
      db.execSQL("INSERT INTO turn_public VALUES('r',1,'original','comment:1','first'),('r',1,'other','comment:2','internal')");
      RoomWindow.openDisplay(db);
      java.util.Set<String> shown=java.util.Set.of("now");
      JSONArray earlier=RoomWindow.earlier(db,OWNER,"",shown);
      check(earlier.length()==2 && earlier.getJSONObject(0).getString("input").equals("parallel"));
      check(!earlier.toString().contains("internal") && !earlier.toString().contains("other-job"));
      check(earlier.getJSONObject(1).getString("citation").equals("PDF draft"));
      check(earlier.getJSONObject(1).getString("reply").equals("first\n\nlater answer"));
      check(RoomWindow.earlier(db,OWNER,"alien",shown).length()==0);
      for(int i=0;i<78;i++){
        String id="past-"+i;
        int seq=120+i;
        db.execSQL("INSERT INTO room_turns VALUES(?,?,'r',?,?)",new Object[]{OWNER,id,id,seq});
        db.execSQL("INSERT INTO turns(thread,seq,role,body,startJob) VALUES('r',?,'user',?,?)",new Object[]{seq,id,id});
        db.execSQL("INSERT INTO turn_runs VALUES('r',?,?,'Answered','internal')",new Object[]{seq,id});
      }
      java.util.Set<String> window=new java.util.HashSet<>();
      for(int i=14;i<78;i++)window.add("past-"+i);
      JSONArray a=RoomWindow.earlier(db,OWNER,"",window);
      check(a.length()==13 && a.getJSONObject(0).getString("uid").equals("past-13"));
      JSONArray b=RoomWindow.earlier(db,OWNER,a.getJSONObject(11).getString("uid"),window);
      check(b.getJSONObject(0).getString("uid").equals("past-1") && !b.toString().contains("past-2"));
      System.out.println("Earlier display: 64 live rows, scoped cursor, original citation, concurrent lane and late reply passed");
      String room="app/boundary";
      db.execSQL("INSERT INTO room_agents VALUES('app/boundary','legacy')");
      java.util.Set<String> live=new java.util.LinkedHashSet<>();
      for(int i=1;i<=65;i++){
        String uid="in"+i;
        int seq=2*i-1;
        db.execSQL("INSERT INTO room_turns VALUES(?,?,'legacy',?,?)",new Object[]{room,uid,uid,seq});
        db.execSQL("INSERT INTO turns(thread,seq,role,body,startJob) VALUES('legacy',?,'user',?,?)",new Object[]{seq,uid,uid});
        db.execSQL("INSERT INTO turn_runs VALUES('legacy',?,?,'Answered','internal')",new Object[]{seq,uid});
        db.execSQL("INSERT INTO turns(thread,seq,role,body) VALUES('legacy',?,'assistant',?)",new Object[]{seq+1,"answer"+i});
        if(i==65)live.remove("in1");
        live.add(uid);
        if(i>=63)check(RoomWindow.hasEarlier(db,room,live)==(i==65));
      }
      check(RoomWindow.earlier(db,room,"",live).getJSONObject(0).getString("reply").equals("answer1"));
      db.execSQL("UPDATE turns SET replyJob='foreign' WHERE thread='legacy' AND seq=2");
      check(RoomWindow.earlier(db,room,"",live).getJSONObject(0).getString("reply").isEmpty());
      db.execSQL("UPDATE turns SET replyJob=NULL WHERE thread='legacy' AND seq=2");
      live.remove("in2");
      db.execSQL("UPDATE turns SET recordedAt='2025-03-02T03:10+08:00' WHERE thread='legacy' AND seq=4");
      JSONArray gap=RoomWindow.earlier(db,room,"",live);
      check(gap.length()==3 && gap.getJSONObject(1).getString("reply").isEmpty());
      JSONObject fragment=gap.getJSONObject(0);
      check(fragment.getBoolean("unbound") && fragment.getString("input").isEmpty());
      check(fragment.getString("reply").equals("answer2") && fragment.getString("at").equals("2025-03-02T03:10+08:00"));
      check(!fragment.has("citation") && !fragment.has("job") && !fragment.has("fileCount"));
      check(RoomWindow.earlier(db,OWNER,fragment.getString("uid"),shown).length()==0);
      check(RoomWindow.earlier(db,room,fragment.getString("uid"),live).getJSONObject(0).getString("uid").equals("in2"));
      check(RoomWindow.earlier(db,room,"in2",live).length()==1);
      db.execSQL("UPDATE turns SET replyJob='in2' WHERE thread='legacy' AND seq=4");
      JSONArray exact=RoomWindow.earlier(db,room,"",live);
      check(exact.length()==2 && !exact.getJSONObject(0).has("unbound") && exact.getJSONObject(0).getString("reply").equals("answer2"));
      db.execSQL("UPDATE turns SET replyJob=NULL WHERE thread='legacy' AND seq=4");
      java.util.Set<String> covered=new java.util.HashSet<>(live);
      for(int n=3;n<=20;n++)covered.remove("in"+n);
      java.util.Set<String> seen=new java.util.HashSet<>();
      String keyBefore="";
      for(int n=0;n<4;n++){
        JSONArray mixed=RoomWindow.earlier(db,room,keyBefore,covered);
        for(int j=0;j<Math.min(12,mixed.length());j++){
          JSONObject archiveRow=mixed.getJSONObject(j);
          check(seen.add(archiveRow.getString("uid")));
          int seq=40-n*12-j;
          if(seq==2)check(archiveRow.getString("reply").equals("answer1"));
          else if(seq%2==0)check(archiveRow.optBoolean("unbound") && archiveRow.getString("reply").equals("answer"+seq/2));
          else check(archiveRow.getString("uid").equals("in"+(seq+1)/2) && archiveRow.getString("reply").isEmpty());
        }
        if(mixed.length()<13)break;
        keyBefore=mixed.getJSONObject(11).getString("uid");
        if(n==0)db.execSQL("INSERT INTO turns(thread,seq,role,body) VALUES('legacy',131,'assistant','still live')");
      }
      check(seen.size()==39);
      String internal="88290aa0-4181-4037-a103-111111111111";
      String document="88290aa0-4181-4037-a103-222222222222";
      db.execSQL("INSERT INTO room_orders(room,origin,job,state) VALUES(?,'legacy-test',?,'accepted')",new Object[]{room,internal});
      db.execSQL("UPDATE turns SET body=? WHERE thread='legacy' AND seq=4",new Object[]{internal+" "+document});
      check(RoomWindow.earlier(db,room,"",live).getJSONObject(0).getString("reply").equals("… "+document));
      check(android.database.DatabaseUtils.stringForQuery(db,"SELECT body FROM turns WHERE thread='legacy' AND seq=4",null).equals(internal+" "+document));
      System.out.println("Unbound legacy: independent identity, original time, exact binding, four pages, concurrent append, scope isolation passed");
      JSONArray batch=new JSONArray();
      for(int i=2;i<29;i++)batch.put(new JSONObject().put("uid",i==2?"in2":"local"+i)
          .put("reply","verified"+i).put("citation","source"+i));
      RoomWindow.retire(db,room,batch);
      RoomWindow.retire(db,room,batch);
      JSONArray firstPage=RoomWindow.earlier(db,room,"",live);
      check(firstPage.getJSONObject(0).getString("uid").equals("local28"));
      RoomWindow.retire(db,room,new JSONArray("[{uid:'arrived-later'}]"));
      RoomWindow.retire(db,"else",new JSONArray("[{uid:'other-chat'}]"));
      check(RoomWindow.earlier(db,room,"other-chat",live).length()==0);
      JSONArray second=RoomWindow.earlier(db,room,firstPage.getJSONObject(11).getString("uid"),live);
      check(second.getJSONObject(0).getString("uid").equals("local16"));
      JSONArray third=RoomWindow.earlier(db,room,second.getJSONObject(11).getString("uid"),live);
      check(third.length()==4 && third.getJSONObject(2).getString("reply").equals("verified2"));
      check(third.getJSONObject(2).getString("citation").equals("source2"));
      check(third.getJSONObject(3).getString("reply").equals("answer1"));
      check(android.database.DatabaseUtils.longForQuery(db,"SELECT COUNT(*) FROM turns WHERE thread='legacy' AND role='assistant' AND seq<=130 AND replyJob IS NULL",null)==65);
      System.out.println("Display history passed: 63/64/65, legacy owner, ambiguous and wrong job, replay, mixed cursor, concurrent append and unchanged original rows");
      RoomWindow.clearDisplay(db,room);
      RoomWindow.retire(db,room,batch);
      check(!RoomWindow.hasEarlier(db,room,live) && RoomWindow.earlier(db,room,"",live).length()==0);
      check(android.database.DatabaseUtils.longForQuery(db,"SELECT COUNT(*) FROM room_display WHERE scope=? AND content<>''",new String[]{room})==0);
      check(RoomWindow.earlier(db,"else","",live).getJSONObject(0).getString("uid").equals("other-chat"));
      System.out.println("Room clear: no retained display content, no replay resurrection, other room untouched");
      db.execSQL("DROP TABLE room_orders");
      db.execSQL("DROP TABLE room_agents");
      check(history.currentMessages(new JSONObject("{seq:1}")).getJSONArray("messages").length()==1);
      System.out.println("Scoped room history passed: late reply, pagination, order, lane, project, provenance and ordinary recall");
    }
  }
}
