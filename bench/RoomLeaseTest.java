package app.vivy.android;
import android.database.sqlite.SQLiteDatabase;
import android.database.DatabaseUtils;
import java.util.concurrent.*;
public class RoomLeaseTest {
  static void ok(boolean b){if(!b)throw new AssertionError();}
  static void bind(SQLiteDatabase d,RoomOrders.Order o){
    d.execSQL("INSERT INTO turns VALUES(?,1,'user',?)",new Object[]{o.thread,o.goal});
    d.execSQL("INSERT INTO turn_runs VALUES(?,1,?,'Running')",new Object[]{o.thread,o.job});
  }
  static void ostate(RoomOrders repo,SQLiteDatabase db,RoomOrders.Order claim) {
    RoomOrders.Order o=repo.byJob(claim.job);
    ok(repo.result(o).equals("Running"));
    db.execSQL("UPDATE turn_runs SET status='Interrupted' WHERE job=?",new Object[]{o.job});
    db.execSQL("INSERT INTO turns VALUES(?,2,'user','other')",new Object[]{o.thread});
    db.execSQL("INSERT INTO turn_runs VALUES(?,2,'later','Answered')",new Object[]{o.thread});
    ok(repo.result(o).equals("Interrupted"));
    db.execSQL("UPDATE turns SET body='other' WHERE thread=? AND seq=1",new Object[]{o.thread});
    ok(repo.result(o).equals("unavailable"));
    db.execSQL("UPDATE turns SET body=? WHERE thread=? AND seq=1",new Object[]{o.goal,o.thread});
    System.out.println("PASS status bound to original job and exact text despite later answer");
  }
  public static void main(String[] argv)throws Exception{
    SQLiteDatabase d=SQLiteDatabase.openOrCreateDatabase(argv[0],null);
    String room="trial",id="source-1",old="north",meta="{\"assignment\":\"localize\"}",target="/vivy",goal="Translate the plot legend";
    if(argv.length>1){
      RoomOrders repo=new RoomOrders(d);
      RoomOrders.Order o=repo.reserve(room,id,meta,target,goal,()->true);
      ok(repo.byJob(o.job).thread.equals(o.thread) && repo.result(o).equals("Interrupted"));
      ok(repo.byJob("wrong")==null);
      ok(o.state.equals("accepted")&&!repo.accept(o,o.thread,target,()->true,()->bind(d,o)));
      ok(repo.reserve(room,"early",meta,target,goal,()->true).state.equals("cancelled"));
      ok(repo.find(room,"cancel").state.equals("cancelled"));
      ok(DatabaseUtils.longForQuery(d,"SELECT count(*) FROM turns WHERE thread='north'",null)==2);
      System.out.println("PASS new process, original retained, no replay, cancelled stays cancelled");
      RoomOrders.Order latest=repo.find(room,"r3");
      org.json.JSONObject v=repo.version(latest.job,new org.json.JSONObject());
      ok(v.getInt("taskVersion")==3 && v.getString("taskRoot").equals(repo.find(room,"r1").job));
      ok(repo.find(room,"rollback")==null && repo.successor(latest.job)==null);
      System.out.println("PASS persistent lineage and rollback");
      org.json.JSONObject evidence=new org.json.JSONObject();
      repo.attachReads(repo.find(room,"reads"),evidence);
      ok(evidence.getJSONArray("readPaths").toString().equals("[\"actual.xml\"]"));
      System.out.println("PASS persisted read path, deduplication, thread and version isolation");
      d.close();return;
    }
    d.execSQL("CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT,PRIMARY KEY(thread,seq))");
    d.execSQL("CREATE TABLE turn_runs(thread TEXT,seq INTEGER,job TEXT,status TEXT,PRIMARY KEY(thread,seq))");
    d.execSQL("INSERT INTO turns VALUES('north',1,'user','Measure the north plot'),('north',2,'assistant','Earlier measurement')");
    RoomOrders r=new RoomOrders(d);
    try{r.reserve(room,id,meta,"",goal,()->true);throw new AssertionError();}catch(IllegalArgumentException expected){}
    RoomOrders.Order o=r.reserve(room,id,meta,target,goal,()->true);
    d.execSQL("INSERT INTO room_leases VALUES(?,7,'sealed')",new Object[]{o.job});
    ok(!r.accept(o,old,target,()->true,()->bind(d,o)));
    ok(!r.accept(o,o.thread,"/local/north",()->true,()->bind(d,o)));
    try{r.reserve(room,id,meta,target,"A different assignment",()->true);throw new AssertionError();}catch(IllegalArgumentException expected){}
    try{r.accept(o,o.thread,target,()->true,()->{});throw new AssertionError();}catch(IllegalStateException expected){}
    ok(r.find(room,id).state.equals("pending"));
    ok(android.database.DatabaseUtils.longForQuery(d,"SELECT count(*) FROM room_leases",null)==1);
    ok(r.cancel(room,"early",""));
    ok(r.reserve(room,"early",meta,target,goal,()->true).thread==null);
    try{r.reserve(room,"denied",meta,target,goal,()->false);throw new AssertionError();}catch(IllegalStateException expected){}
    ok(r.find(room,"denied")==null);
    ok(!r.cancel(room,id,"wrong"));
    java.util.concurrent.atomic.AtomicBoolean access=new java.util.concurrent.atomic.AtomicBoolean(true);
    ok(!r.accept(o,o.thread,target,access::get,()->{bind(d,o);access.set(false);}));
    ok(r.find(room,id).state.equals("pending") && r.find(room,id).goal.equals(goal));
    System.out.println("PASS cancellation before reservation, stale job, revocation before reserve/while claiming, lookup by original UID");
    ExecutorService pool=Executors.newFixedThreadPool(4);
    java.util.List<Future<Boolean>> f=new java.util.ArrayList<>();
    for(int i=0;i<8;i++)f.add(pool.submit(()->{
      RoomOrders.Order t=r.reserve(room,id,meta,target,goal,()->true);
      return r.accept(t,t.thread,t.target,()->true,()->bind(d,t));
    }));
    int wins=0;for(Future<Boolean> res:f)if(res.get())wins++;
    pool.shutdown();ok(wins==1&&!r.cancel(room,id,o.job));
    ostate(r,d,o);
    RoomOrders.Order second=r.reserve(room,"other",meta,"/local/demo",goal,()->true);
    ok(!o.thread.equals(second.thread)&&r.accept(second,second.thread,second.target,()->true,()->bind(d,second)));
    RoomOrders.Order cancel=r.reserve(room,"cancel",meta,target,goal,()->true);
    d.execSQL("INSERT INTO room_leases VALUES(?,7,'sealed')",new Object[]{cancel.job});
    ok(r.cancel(room,"cancel",cancel.job)&&!r.accept(cancel,cancel.thread,target,()->true,()->bind(d,cancel)));
    ok(android.database.DatabaseUtils.longForQuery(d,"SELECT count(*) FROM room_leases",null)==0);
    System.out.println("PASS empty target, wrong project, old thread, changed goal, rollback, 8 contenders one acceptance, second project, cancel");
    String project="{id:A,path:home}",research="{mode:research}";
    RoomOrders.Order first=r.reserve(room,"r1",research,project,goal,()->true);
    RoomOrders.Order next=r.reserve(room,"r2",research,project,"revised",()->true);
    RoomOrders.Order last=r.reserve(room,"r3",research,project,"final",()->true);
    RoomOrders.Order foreign=r.reserve("other","r",research,project,goal,()->true);
    RoomOrders.Order moved=r.reserve(room,"moved",research,"{id:B,path:home}",goal,()->true);
    RoomOrders.Order edit=r.reserve(room,"edit","{}",project,goal,()->true);
    RoomOrders.Order edit2=r.reserve(room,"edit2","{}",project,goal,()->true);
    d.beginTransaction();
    try{
      ok("unknown_job".equals(r.link(next,"invented")));
      ok("unknown_job".equals(r.link(next,foreign.job)));
      ok("task_target_changed".equals(r.link(next,moved.job)));
      ok("task_target_changed".equals(r.link(next,edit.job)));
      ok("edit_still_active".equals(r.link(edit2,edit.job)));
      ok(r.link(next,first.job)==null && r.link(next,first.job)==null);
      ok("stale_task_version".equals(r.link(last,first.job)));
      ok(r.link(last,next.job)==null);
      d.setTransactionSuccessful();
    }finally{d.endTransaction();}
    d.beginTransaction();
    try{
      ok(r.link(r.reserve(room,"rollback",research,project,goal,()->true),last.job)==null);
    }finally{d.endTransaction();}
    ok(r.accept(edit,edit.thread,project,()->true,()->bind(d,edit)));
    d.execSQL("UPDATE turn_runs SET status='Failed' WHERE job=?",new Object[]{edit.job});
    try{
      r.claimRetry(edit.thread,edit.job,()->{
        d.execSQL("UPDATE turns SET body='rollback' WHERE thread=?",new String[]{edit.thread});
        throw new IllegalStateException("snapshot interrupted");
      });
      throw new AssertionError();
    }catch(IllegalStateException failure){ok("snapshot interrupted".equals(failure.getMessage()));}
    ok("Failed".equals(r.result(r.byJob(edit.job))));
    System.out.println("PASS interrupted retry rolls back both status and snapshot");
    ok(r.claimRetry(edit.thread,edit.job,()->{}));
    d.beginTransaction();
    try{
      ok("edit_still_active".equals(r.link(edit2,edit.job)));
      d.execSQL("UPDATE turn_runs SET status='Failed' WHERE job=?",new Object[]{edit.job});
      ok(r.link(edit2,edit.job)==null);
      ok(!r.claimRetry(edit.thread,edit.job,()->{throw new AssertionError();}));
      ok(r.cancel(room,"edit2",edit2.job));
      RoomOrders.Order edit3=r.reserve(room,"edit3","{}",project,goal,()->true);
      ok(r.link(edit3,edit2.job)==null && r.version(edit3.job,new org.json.JSONObject()).getInt("taskVersion")==3);
      d.setTransactionSuccessful();
    }finally{d.endTransaction();}
    System.out.println("PASS retry versus revision in both orders, cancelled successor recovery");
    d.execSQL("UPDATE room_orders SET source='',goal='',state='forgotten' WHERE job=?",new Object[]{moved.job});
    boolean found=false;
    try(android.database.Cursor rows=r.recent(room)){
      while(rows.moveToNext()){
        String hit=rows.getString(0);
        ok(!hit.equals(moved.job) && !hit.equals(foreign.job) && r.successor(hit)==null);
        if(hit.equals(last.job))found=true;
      }
    }
    ok(found && r.byJob(first.job)!=null);
    System.out.println("PASS current heads only, history retained and forgotten jobs absent");
    System.out.println("PASS invented, foreign, changed target/mode, live edit, retry and stale correction");
    String snapshot="{id:A,path:home,revision:r}";
    RoomOrders.Order read=r.reserve(room,"reads",research,snapshot,goal,()->true);
    ok(r.accept(read,read.thread,snapshot,()->true,()->bind(d,read)));
    d.beginTransaction();
    try{
      r.recordRead(read.job,"other","A","home","r","wrong.xml");
      r.recordRead(read.job,read.thread,"B","home","r","foreign.xml");
      r.recordRead(read.job,read.thread,"A","home","old","stale.xml");
      for(int n=0;n<2;n++)r.recordRead(read.job,read.thread,"A","home","r","actual.xml");
      d.setTransactionSuccessful();
    }finally{d.endTransaction();}
    d.close();
  }
}
