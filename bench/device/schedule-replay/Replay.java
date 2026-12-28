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
  private static void rejected(Method manage,Object instance,Object host,String thread,JSONObject op)throws Exception{
    try { manage.invoke(instance,host,thread,op);throw new AssertionError("not rejected"); }
    catch(InvocationTargetException failure){
      check(failure.getCause() instanceof IllegalArgumentException || failure.getCause() instanceof SecurityException,"unexpected exception");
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
          try{
            long before=count(db,"1");
            host.setBaseContext(new ContextWrapper(original){
              public Object getSystemService(String name){
                if(Context.JOB_SCHEDULER_SERVICE.equals(name))throw new SecurityException("Simulated scheduler refusal");
                return super.getSystemService(name);
              }
            });
            rejected(manage,instance,host,thread,new JSONObject().put("action","create").put("prompt","Synthetic future task"));
            check(count(db,"1")==before,"Rejected rule survived");
            result.putString("reject","rolled back");
            db.beginTransaction();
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
            if(db.inTransaction())db.endTransaction();
          }
        }catch(Throwable t){result.putString("error",android.util.Log.getStackTraceString(t));}
      });
    }catch(Throwable t){result.putString("error",android.util.Log.getStackTraceString(t));}
    finish(result.containsKey("error")?Activity.RESULT_CANCELED:Activity.RESULT_OK,result);
  }
}
