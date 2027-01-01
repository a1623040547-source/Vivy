"""Exercise production retry timing and ownership with a synthetic clock. Set JAVA_HOME and JSON_JAR."""
from pathlib import Path
from tempfile import TemporaryDirectory
import os,subprocess
root=Path(__file__).resolve().parents[1]
jar=Path(os.environ['JSON_JAR']).resolve(strict=True)
jdk=Path(os.environ['JAVA_HOME'])/'bin'
def section(t,start,end):
 i=t.index(start);return t[i:t.index(end,i)]
def actual(name):
 original=root/'android/kernel'/name
 return original.read_text()
n=actual('NativeCodex.java');ch=actual('ChatRequests.java')
assert n.count('retryWait=null;')>=3
activity=(root/'android/kernel/TaskActivity.java').read_text()
store=(root/'android/kernel/TurnStore.java').read_text()
stub='''package app.vivy.android;
import java.util.*;import java.util.regex.Pattern;import org.json.*;
class Main {boolean running=true; String thread="A"; int steps=0;JSONObject task=new JSONObject().put("status","Running").put("taskId","t");Main live=null;void publishActivity(){}}
class TaskActivity {
'''+section(activity,'  private static final Pattern PRIVATE','  private static long now()')+section(activity,'  static void note(Main','  static JSONArray export')+section(store,'  static JSONObject presentation(','  static java.util.List<JSONObject> transcript')+'''
}
class NativeCodex {
 String task="t";boolean closed,backingOff; Object upstream=new Object();boolean zh=false; long now;
 boolean stop,replace;java.util.function.Consumer<String> updates;
'''+section(n,'  static final class RetryWait','  private String retryKey()')+'''
 void closeMock(){
'''+section(n,'    if(closed)return;\n    closed = true;', '    Steer last = steering')+'''
 }
 void pauseModel(Object owner,long d)throws Exception{
    ModelFailure.Retry.await(d,()->now,()->!closed&&owner==upstream,step->{
      if(stop){closeMock();assert retryWait==null;return;}
      if(replace){upstream=new Object();retryWait=new RetryWait("other",now,d);return;}
      now+=step;
    });
 }
 void run(ModelFailure.Retry retry)throws Exception{
 Object transport=upstream;long delay=retry.remaining(now);
'''+section(n,'        if(delay>0) {\n          boolean zh=host.outcomes.chinese();','        String span=SessionLog.span();').replace('host.outcomes.chinese()','false').replace('android.os.SystemClock.elapsedRealtime()','now')+'''
 }
}
public class OfflineReplay {
 static class Call {boolean cancelled,ready;String taskId="t";}
 Main a=new Main();Map<String,Call> calls=new HashMap<>();Map<String,NativeCodex> engines=new HashMap<>();
'''+section(ch,'  NativeCodex.RetryWait retryWait','  boolean canSteer()')+'''
 public static void main(String[] args)throws Exception{new OfflineReplay().test();}
 void test()throws Exception{
 NativeCodex core=new NativeCodex(); engines.put("A",core);Call c=new Call();calls.put("A",c);
 TaskTrace.append(a.task,0,"model",new JSONObject(),0);
 ModelFailure failure=ModelFailure.classify(new java.net.UnknownHostException()).afterPost(false);
 assert failure.code.equals("network");
 assert !new ModelFailure.Retry().schedule(failure.afterPost(true),0);
 core.updates=(text)->{
   TaskActivity.note(a,text);
   JSONArray rows=TaskActivity.presentation(a.task).getJSONArray("activity");
   JSONObject tail=rows.getJSONObject(rows.length()-1);
   assert tail.optString("kind").equals("model") && !tail.has("note")&&!tail.has("preview");
   assert rows.getJSONObject(rows.length()-2).getString("note").contains("Retrying in");
   NativeCodex.RetryWait wait=retryWait("t");assert wait!=null && wait.explanation.equals(failure.describe(false));
   assert wait.seconds(core.now)>0 && wait.seconds(core.now+wait.duration-1)==1 && wait.seconds(core.now+wait.duration)==0;
   assert retryWait("other")==null;
   c.cancelled=true;assert retryWait("t")==null;c.cancelled=false;
   c.ready=true;assert retryWait("t")==null;c.ready=false;
   a.thread="B";assert retryWait("t")==null;a.thread="A";
   System.out.println("at "+core.now+" ms: before=tail model + previous note; after="+wait.explanation+" retry="+wait.seconds(core.now)+"s");
 };
 ModelFailure.Retry r=new ModelFailure.Retry();
 while(core.now<197000){
   assert r.scheduleRoom(failure,core.now,false);
   if(core.now==15000){
     String proof=r.save("same");assert new NativeCodex().retryWait==null;
     assert ModelFailure.Retry.restore(proof,"other").remaining(core.now)==0;
     core.now=23000;r=ModelFailure.Retry.restore(proof,"same");assert r.remaining(core.now)==8000;
   }
   core.run(r);assert retryWait("t")==null;
 }
 assert core.now==255000;
 assert r.schedule(failure,core.now);core.stop=true;try{core.run(r);throw new AssertionError();}catch(java.io.EOFException ok){}assert retryWait("t")==null;
 core.stop=false;core.closed=false;core.replace=true;try{core.run(r);throw new AssertionError();}catch(java.io.EOFException ok){}assert retryWait("t").explanation.equals("other");
 System.out.println("PASS checkpoint rehydration, ownership, stop, normal wake, supersession, post uncertainty. Simulated monotonic time, mock Android boundary, no transport or Compose run.");
 }
}
'''
with TemporaryDirectory() as folder:
    p=Path(folder)
    src=p/'OfflineReplay.java';src.write_text(stub)
    subprocess.run([jdk/'javac','-cp',jar,'-d',p,root/'android/kernel/ModelFailure.java',root/'android/kernel/TaskTrace.java',src],check=True)
    subprocess.run([jdk/'java','-ea','-cp',str(jar)+':'+str(p),'app.vivy.android.OfflineReplay'],check=True)
