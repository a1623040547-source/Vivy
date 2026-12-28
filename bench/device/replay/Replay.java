package local.qa.vivy.replay;
import android.app.*;
import android.database.*;
import android.database.sqlite.*;
import android.content.*;
import android.os.*;
import java.util.*;
import java.lang.reflect.*;

public final class Replay extends Instrumentation {
 Bundle args;
 public void onCreate(Bundle b){args=b;start();}
 private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
 String title;
 private String snapshot(SQLiteDatabase db){
   String query="select id,n,(select count(*) from turn_public where thread=id),"+
     "(select count(*) from turns where thread=id),case when id=(select v from kv where k='context.id') then (select v from kv where k='composer') else (select v from chat_state where thread=id and k='composer') end from chats where title=? order by id";
   StringBuilder sb=new StringBuilder();
   try(Cursor c=db.rawQuery(query,new String[]{title})){
     check(c.getCount()==2,"need exactly two chats");
     while(c.moveToNext()){
       check(c.getInt(2)==1,"need exactly one public event in each");
       sb.append(c.getString(0)).append('/').append(c.getInt(1)).append('/').append(c.getInt(2)).append('/').append(c.getInt(3)).append('/').append(c.getString(4)).append(' ');
     }
   }
   String result=sb.toString();
   check(result.contains("draftA")&&result.contains("draftB"),"draft lost");
   return result;
 }
 public void onStart(){
   Bundle result=new Bundle();
   try {
     title="StreamKey twins"+args.getString("version");
     Context context=getTargetContext();
     Activity shell=startActivitySync(new Intent().setClassName(context,"app.vivy.android.ShellActivity").setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
     SystemClock.sleep(2300);waitForIdleSync();
     try(SQLiteDatabase db=context.openOrCreateDatabase("versions",0,null)){
       String before=snapshot(db);
       result.putString("before",before);
       try(Cursor c=db.rawQuery("select thread,seq,job,item,body from turn_public where thread=(select v from kv where k='context.id') and thread in (select id from chats where title=?)",new String[]{title})){
         check(c.moveToFirst(),"No event");
         Class<?> cl=Class.forName(args.getString("owner"),true,context.getClassLoader());
         Method m=Arrays.stream(cl.getDeclaredMethods()).filter(method->method.getName().equals(args.getString("method")) && method.getParameterCount()==6 && method.getParameterTypes()[2]==int.class).findFirst().get();
         Class<?> host=m.getParameterTypes()[0];
         Field binding=Arrays.stream(shell.getClass().getDeclaredFields()).filter(f->f.getType()==host).findFirst().get();
         binding.setAccessible(true);
         Object a=binding.get(shell);
         m=cl.getDeclaredMethod(args.getString("method"),host,String.class,int.class,String.class,String.class,String.class);
         m.setAccessible(true);
         check(c.getString(3).startsWith("partial-"),"unexpected event");
         for(int i=0;i<3;i++)m.invoke(null,a,c.getString(0),c.getInt(1),c.getString(2),c.getString(3),c.getString(4));
         result.putString("replayed",c.getString(3));
       }
       SystemClock.sleep(1600);waitForIdleSync();
       String after=snapshot(db);result.putString("after",after);
       check(before.equals(after),"state changed");
       result.putString("verified","true");finish(Activity.RESULT_OK,result);
     }
   }catch(Throwable t){result.putString("failure",android.util.Log.getStackTraceString(t));finish(Activity.RESULT_CANCELED,result);}
 }
}
