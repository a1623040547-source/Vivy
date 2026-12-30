package local.qa.vivy.schedule;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.database.sqlite.SQLiteDatabase;
import android.os.*;
import java.lang.reflect.*;
import java.util.*;
import org.json.*;

/** Isolated synthetic chats only. All test writes roll back. No provider/network access. */
public final class Replay extends Instrumentation {
  private Bundle args;
  public void onCreate(Bundle b){args=b;start();}
  private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
  private static Object get(Object o,String name)throws Exception{
    Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);
  }
  private static long count(SQLiteDatabase db,String where){
    return android.database.DatabaseUtils.longForQuery(db,"SELECT count(*) FROM agent_schedule WHERE "+where,null);
  }
  private static Throwable rejected(Method manage,Object instance,Object host,String thread,JSONObject op)throws Exception{
    try { manage.invoke(instance,host,thread,op);throw new AssertionError("not rejected"); }
    catch(InvocationTargetException failure){
      check(failure.getCause() instanceof IllegalArgumentException || failure.getCause() instanceof SecurityException,"unexpected exception");
      return failure.getCause();
    }
  }
  public void onStart(){
    Bundle result=new Bundle();
    try {
      check("synthetic".equals(args.getString("fixture")) && Build.FINGERPRINT.contains("sdk"),"Use an isolated AVD");
      Activity shell=startActivitySync(new Intent().setClassName(getTargetContext(),"app.vivy.android.ShellActivity").setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      SystemClock.sleep(4500);waitForIdleSync();
      runOnMainSync(()->{
        try{
          MutableContextWrapper host=(MutableContextWrapper)get(shell,"host");
          SQLiteDatabase db=(SQLiteDatabase)get(get(host,"versions"),"db");
          String thread=(String)get(host,"thread");
          Context original=host.getBaseContext();
          Class<?> type=Class.forName("app.vivy.android.Schedules",true,host.getClassLoader());
          Object instance=type.getField("INSTANCE").get(null);
          Method manage=type.getMethod("manage",host.getClass(),String.class,JSONObject.class);
          String prefix="replay-"+UUID.randomUUID();
          SharedPreferences scratch=original.getSharedPreferences(prefix,0);
          Object gateway=get(host,"gateway");
          Method seal=gateway.getClass().getDeclaredMethod("seal",JSONObject.class);
          seal.setAccessible(true);
          int job=-1;
          try{
            long before=count(db,"1");
            Context isolated=new ContextWrapper(original){
              public SharedPreferences getSharedPreferences(String name,int mode) {
                if("vault".equals(name))return scratch;
                if("local_oauth".equals(name))return original.getSharedPreferences(prefix+"-oauth",0);
                return super.getSharedPreferences(name,mode);
              }
            };
            host.setBaseContext(isolated);
            JSONObject create=new JSONObject().put("action","create").put("prompt","Synthetic future task")
                .put("atMs",System.currentTimeMillis()+86400000);
            JSONObject account=new JSONObject().put("model","fixture").put("url","https://example.invalid/v1/responses")
                .put("token",UUID.randomUUID().toString()).put("background",true).put("chatgpt",true);
            scratch.edit().putString("activeProfile","A").putString("model",(String)seal.invoke(gateway,account)).apply();
            check(rejected(manage,instance,host,thread,create).getMessage().contains("Background use"),"Local consent was not enforced");
            check(count(db,"1")==before,"Declined task persisted");
            result.putString("consent","no local grant, blocked");
            account.remove("chatgpt");
            scratch.edit().putString("model",(String)seal.invoke(gateway,account)).apply();
            host.setBaseContext(new ContextWrapper(isolated){
              public Object getSystemService(String name){
                if(Context.JOB_SCHEDULER_SERVICE.equals(name))throw new SecurityException("Simulated scheduler refusal");
                return super.getSystemService(name);
              }
            });
            check(rejected(manage,instance,host,thread,create) instanceof SecurityException,"Did not reach scheduler");
            check(count(db,"1")==before,"Rejected rule survived");
            result.putString("reject","rolled back");
            db.beginTransaction();
            host.setBaseContext(isolated);
            JSONObject created=(JSONObject)manage.invoke(instance,host,thread,create);
            JSONArray list=created.getJSONArray("schedules");
            long id=list.getJSONObject(list.length()-1).getLong("id");
            job=48000+(int)id;
            JobScheduler jobs=original.getSystemService(JobScheduler.class);
            check(jobs.getPendingJob(job)!=null,"Future rule not armed");
            Method restore=type.getMethod("restore",host.getClass());
            scratch.edit().putString("activeProfile","B").apply();
            restore.invoke(instance,host);
            check(jobs.getPendingJob(job)==null,"Second profile inherited the first profile job");
            JSONObject alternate=new JSONObject(account.toString()).put("token",UUID.randomUUID().toString());
            scratch.edit().putString("activeProfile","A").putString("model",(String)seal.invoke(gateway,alternate)).apply();
            restore.invoke(instance,host);
            check(jobs.getPendingJob(job)==null,"Replacement credential inherited job");
            scratch.edit().putString("model",(String)seal.invoke(gateway,account)).apply();
            restore.invoke(instance,host);
            check(jobs.getPendingJob(job)!=null&&count(db,"id="+id+" AND state='armed'")==1,"Failed to restore original profile job");
            result.putString("binding","switched, isolated and rearmed");
            String event=UUID.randomUUID().toString();
            JSONObject edit=new JSONObject().put("action","update").put("id",id).put("event",event);
            JSONObject pause=new JSONObject().put("action","pause").put("id",id);
            JSONObject resume=new JSONObject().put("action","resume").put("id",id);
            JSONObject signal=new JSONObject().put("action","signal").put("event",event);
            manage.invoke(instance,host,thread,edit);
            manage.invoke(instance,host,thread,pause);
            manage.invoke(instance,host,thread,resume);
            check(jobs.getPendingJob(job)==null,"Resume invented an event");
            manage.invoke(instance,host,thread,signal);
            int accepted=jobs.getPendingJob(job).getExtras().getInt("revision");
            manage.invoke(instance,host,thread,signal);
            check(accepted==jobs.getPendingJob(job).getExtras().getInt("revision"),"Duplicate signal rearmed");
            manage.invoke(instance,host,thread,pause);
            manage.invoke(instance,host,thread,edit.put("charging",true));
            check(jobs.getPendingJob(job)==null,"Edit consumed a paused event");
            manage.invoke(instance,host,thread,resume);
            check(jobs.getPendingJob(job).isRequireCharging(),"Resume lost event or condition");
            manage.invoke(instance,host,thread,pause);
            manage.invoke(instance,host,thread,edit.put("event",UUID.randomUUID().toString()));
            manage.invoke(instance,host,thread,resume);
            check(jobs.getPendingJob(job)==null,"Replacement inherited old event");
            result.putString("events","coalesced, resumed and isolated");
            host.setBaseContext(original);
            db.execSQL("INSERT INTO agent_schedule(id,thread,body,state,event,due,period,revision) VALUES(-1,?,'test','paused','',0,0,1)",new Object[]{thread});
            manage.invoke(instance,host,thread,new JSONObject().put("action","update").put("id",-1).put("prompt","New prompt"));
            check(count(db,"id=-1 AND state='paused' AND body='New prompt'")==1,"Edit resumed task");
            result.putString("paused","preserved");
            db.execSQL("UPDATE agent_schedule SET state='done' WHERE id=-1");
            rejected(manage,instance,host,thread,new JSONObject().put("action","update").put("id",-1).put("prompt","Wrong"));
            check(count(db,"id=-1 AND state='done' AND body='New prompt'")==1,"Done task revived");
            result.putString("done","terminal");
            String sample=UUID.randomUUID().toString();
            db.execSQL("INSERT INTO space_context VALUES(?,?,?)",new Object[]{sample,"deleted:"+sample,"/local/example.test"});
            db.execSQL("UPDATE agent_schedule SET thread=?,state='waiting' WHERE id=-1",new Object[]{sample});
            type.getMethod("retire",SQLiteDatabase.class,String.class).invoke(instance,db,"deleted:"+sample);
            check(count(db,"id=-1 AND state='retired'")==1,"Removed project still runnable");
            result.putString("removed","retired");
          } finally {
            host.setBaseContext(original);
            if(job>=0)original.getSystemService(JobScheduler.class).cancel(job);
            if(db.inTransaction())db.endTransaction();
            original.deleteSharedPreferences(prefix);
            original.deleteSharedPreferences(prefix+"-oauth");
          }
        }catch(Throwable t){result.putString("error",android.util.Log.getStackTraceString(t));}
      });
    }catch(Throwable t){result.putString("error",android.util.Log.getStackTraceString(t));}
    finish(result.containsKey("error")?Activity.RESULT_CANCELED:Activity.RESULT_OK,result);
  }
}
