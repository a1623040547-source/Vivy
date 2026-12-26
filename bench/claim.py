"""Exercise production recognition and dispatch transitions in separate JVMs.
The file here stands in for committed kv rows. This does not install packages.
"""
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess as sp,sys
def body(path,start,end):
 s=Path(path).read_text();i=s.index(start)
 return s[i:s.index(end,i)]
claim=body("android/recovery/UpgradeJournal.java","  static boolean claim(Main","  static boolean checking(")
native=Path("android/kernel/NativeCodex.java").read_text()
assert native.index("waits.edit().putString(waitToken,checkpoint).commit()") < native.index("UpgradeJournal.reviewStarted(") < native.index("transport.responses(")
assert 'remove("reviewInstalled")' not in body("android/kernel/ChatRequests.java","  void start(","  private void submit(")
src='''
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
public class Probe {
 static String KEY="upgrade";
 static class Versions {
  Versions db=this; long code=9;
  void put(String k,String v)throws Exception { Files.writeString(Path.of(k),v); }
  void beginTransaction(){} void endTransaction(){} void setTransactionSuccessful(){}
  JSONArray changes(){return new JSONArray();}
 }
 static JSONObject read(Versions v,String key)throws Exception{return new JSONObject(Files.readString(Path.of(key)));}
 static class Main {
  Versions versions=new Versions();JSONObject task;String thread="chat";Main space=this,gateway=this;
  String modelRevision(){return "synthetic";}
  JSONObject projectInfo(){return new JSONObject();}
 }
 static class SessionLog {
  static SessionLog of(Main a){return new SessionLog();}
  void event(Object... params){}
 }
''' +claim+'''
 public static void main(String[] args)throws Exception{
   Main a=new Main();Versions v=a.versions;
   if(args[0].equals("claim")){
     a.task=new JSONObject("{taskId:one,thread:chat,requirement:task,status:Activated,updateCall:call1,transfer:{id:tx}}")
       .put("updateProvider",UUID.nameUUIDFromBytes(a.modelRevision().getBytes(StandardCharsets.UTF_8)).toString());
     JSONObject h=new JSONObject("{state:verified,version:9,previousBuild:8,taskId:one,source:source,apkSha256:digest,verification:{passed:true,evidence:receipt}}").put("task",a.task);
     v.put(KEY,h.toString());
     if(!claim(a))throw new AssertionError();
     Runtime.getRuntime().halt(42);
   }
   a.task=read(v,"task");
   if(args[0].equals("beforeSubmit")){
     if(!claim(a))throw new AssertionError();
     a.task.put("status","Running");
     v.put("task",a.task.toString());
     Runtime.getRuntime().halt(43);
   }
   if(args[0].equals("restart")){
     a.thread="other";if(claim(a))throw new AssertionError();
     a.thread="chat";v.code++;if(claim(a))throw new AssertionError();
     v.code--;a.task.put("userStopped",true);if(claim(a))throw new AssertionError();
     a.task.remove("userStopped");
     if(!claim(a)||a.task.has("transfer")||!a.task.getJSONObject("installedReceipt").getString("callId").equals("call1"))throw new AssertionError();
     try{reviewStarted(v,"one","other");throw new AssertionError();}catch(IllegalStateException ok){}
     reviewStarted(v,"one","tx");
   } else if(claim(a))throw new AssertionError("already consumed");
   System.out.println(args[0]+" OK");
 }
}
'''
with TemporaryDirectory() as d:
 p=Path(d)/'Probe.java';p.write_text(src);jar=str(Path(sys.argv[1]).resolve())
 sp.run(['javac','-cp',jar,p.name],cwd=d,check=True)
 for mode,code in [('claim',42),('restart',0),('second',0)]:
  assert sp.run(['java','-cp',jar+':.','Probe',mode],cwd=d).returncode==code
