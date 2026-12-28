package local.qa.vivy.pins;

import android.app.*;
import android.content.*;
import android.database.sqlite.SQLiteDatabase;
import android.os.*;
import java.lang.reflect.*;
import java.util.UUID;
import org.json.JSONObject;

/** Synthetic mounts and conflicts. Roll back before returning control to the application. */
public final class Replay extends Instrumentation {
  private Bundle args;
  public void onCreate(Bundle b){args=b; start();}
  private static Object get(Object target,String key)throws Exception {
    Field f=target.getClass().getDeclaredField(key);
    f.setAccessible(true);
    return f.get(target);
  }
  private static void row(SQLiteDatabase db,String scope,String rev,String parent,String merged,String value)throws Exception {
    String data=new JSONObject().put("module/.skill/skills.json",new JSONObject().put("test_fixture",value).toString()).toString();
    db.execSQL("INSERT INTO space_nodes VALUES(?,?,?,?,?,?,?,?,?)",
        new Object[]{scope,rev,"app/test.fixture",parent,merged,"Pin "+scope,1L,data,0});
  }
  private static String rejected(Method method,Object host,String version)throws Exception {
    try {method.invoke(null,host,"test_fixture",version);throw new AssertionError("unsafe change accepted");}
    catch(InvocationTargetException e){
      if(!"referenced".equals(e.getCause().getMessage()))throw e;
      return (String)get(e.getCause(),"related");
    }
  }
  public void onStart(){
    Bundle result=new Bundle();
    try {
      if(!"synthetic".equals(args.getString("fixture")) || !Build.FINGERPRINT.contains("sdk"))
        throw new IllegalStateException("Only isolated AVDs");
      Activity shell=startActivitySync(new Intent().setClassName(getTargetContext(),"app.vivy.android.ShellActivity").setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      SystemClock.sleep(4200); waitForIdleSync();
      Context host=(Context)get(shell,"host");
      SQLiteDatabase db=(SQLiteDatabase)get(get(host,"versions"),"db");
      Class<?> type=Class.forName("app.vivy.android.ProjectPinsKt",true,host.getClassLoader());
      Method check=type.getDeclaredMethod("checkProjectPins",host.getClass(),String.class,String.class);
      check.setAccessible(true);
      String one=UUID.randomUUID().toString(), two=UUID.randomUUID().toString();
      db.beginTransaction();
      try {
        row(db,one,"a","","","1.0.0");
        row(db,two,"b","","","1.0.0");
        check.invoke(null,host,"test_fixture","1.0.0");
        String blocked=rejected(check,host,null);
        if(!blocked.contains(one)||!blocked.contains(two))throw new AssertionError("missing shared consumer");
        rejected(check,host,"2.0.0");
        row(db,one,"c","a","","2.0.0");
        row(db,two,"d","b","","2.0.0");
        check.invoke(null,host,"test_fixture","2.0.0");
        row(db,two,"e","b","","1.0.0");
        rejected(check,host,"2.0.0");
        row(db,two,"f","d","e","2.0.0");
        check.invoke(null,host,"test_fixture","2.0.0");
        check.invoke(null,host,"unrelated",null);
      } finally { db.endTransaction(); }
      check.invoke(null,host,"test_fixture",null);
      result.putString("result","two consumers, nested refs, conflict, merge, unrelated, rollback OK");
      finish(Activity.RESULT_OK,result);
    } catch(Throwable t) {
      result.putString("error",android.util.Log.getStackTraceString(t));
      finish(Activity.RESULT_CANCELED,result);
    }
  }
}
