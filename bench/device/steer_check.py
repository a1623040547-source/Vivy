"""Run JVM checks against current NativeCodex steer branches and actual ChatWire.
Not a live model or Android lifecycle test."""
from pathlib import Path
from subprocess import run
import tempfile,os
source = Path('android/kernel')
ns = (source/'NativeCodex.java').read_text()
def extract(start,stop):
    i=ns.index(start)
    return ns[i:ns.index(stop,i)]
java='''package app.vivy.android;
import java.io.*;
import java.util.*;
import org.json.*;
class Gateway { static String hash(byte[] input){throw new AssertionError();} }
class SteerCheck {

 static class Host {
    Host gateway=this,sessions=this;
    JSONObject task=new JSONObject();
    String profileKey(){return "same";}
    String effort(){return "low";}
 }
 String selected(Host a) {
   String effort;
'''+extract('    effort=a.gateway.profileKey()', '    chat=a.thread;')+'''
   return effort;
 }
 String turnId="turnA", threadId="threadA", chat="chatA", task="taskA";
 boolean closed, sendingMedia; Object media;
 Object question;
 int userSeq=4;
 SteerCheck host=this, sessions=this, versions=this; Object db;
 void changed(){}
 void runOnUiThread(Runnable r){r.run();}
 boolean isDestroyed(){return false;}
 StringWriter out=new StringWriter();
 PrintWriter writer=new PrintWriter(out);
 static class TurnStore {
    static boolean reserveSteer(Object db,String chat,int seq,String job,String id,String text){
        return "chatA".equals(chat) && seq==4 && "taskA".equals(job);
    }
    static int published=0;
    static void publish(SteerCheck h,String c,int seq,String job,String key,String body){
        assert "chatA".equals(c)&&seq==4&&"taskA".equals(job);
        assert key.equals("steer:"+h.id);
        published++;
    }
 }
 String id=UUID.randomUUID().toString();
 String text="Change 目录 ✨";
 List<String> results=new ArrayList<>();
 String answer="old";
 java.util.function.Consumer<String> preview=s->{};
'''+extract('  private record Steer','  private JSONObject handshake')+'''
 void event(JSONObject m) throws Exception{
    do {
      JSONObject p=m.optJSONObject("params");
      String op=m.optString("method");
'''+extract('        if (p==null) {','        String origin=p.optString("threadId",threadId);')+'''
      JSONObject item=p.getJSONObject("item");
      String type=item.getString("type");
'''+extract('          if(type.equals("userMessage"))','          if(type.equals("subAgentActivity")')+'''
    } while(false);
 }
 void test(int mode) throws Exception {
    int prior=TurnStore.published;
    sendingMedia=true; assert !canSteer(); sendingMedia=false;
    media=new Object(); assert !canSteer(); media=null;
    assert steer(id,text,results::add);
    assert !steer(id,text,results::add);
    for(int k=0;k<500&&out.toString().indexOf("\\n")<0;k++)Thread.sleep(2);
    JSONObject rpc=new JSONObject(out.toString()), p=rpc.getJSONObject("params");
    assert rpc.getString("method").equals("turn/steer");
    assert p.getString("threadId").equals(threadId)&&p.getString("expectedTurnId").equals(turnId);
    assert p.getString("clientUserMessageId").equals(id);
    assert p.getJSONArray("input").getJSONObject(0).getString("text").equals(text);
    JSONObject item=new JSONObject().put("type","userMessage").put("clientId",id);
    JSONObject e=new JSONObject().put("method","item/started").put("params",new JSONObject().put("threadId","not-owner").put("turnId",turnId).put("item",item));
    event(e);
    assert results.isEmpty();
    e.getJSONObject("params").put("threadId",threadId);
    JSONObject ack=new JSONObject().put("id",id);
    if(mode==1)ack.put("error",new JSONObject().put("code",-32600));
    else ack.put("result",new JSONObject().put("turnId",mode==2?"different":turnId));
    if(mode==3)event(e);
    event(ack);event(ack);
    if(mode==0||mode==3){event(e);event(e.put("method","item/completed"));assert answer==null;}
    assert results.equals(List.of(mode==1?"rejected":mode==2?"uncertain":"accepted"));
    assert TurnStore.published==prior+1;
    assert !steer(id,text,results::add);
 }
 public static void main(String[] args)throws Exception{
   for(int i=0;i<4;i++)new SteerCheck().test(i);
   SteerCheck check=new SteerCheck();
   Host a=new Host();
   a.task.put("effort","high").put("effortProfile","same");
   assert check.selected(a).equals("high") : "queued effort should survive preference change";
   a.task.put("effortProfile","different");
   assert check.selected(a).isEmpty();
   System.out.println("PASS: queued effort snapshot, foreign profile ignored");
   JSONObject src=new JSONObject("{tools:[],input:[{type:message,role:user,content:initial},{type:function_call,name:read,arguments:'{}',call_id:a},{type:function_call_output,output:ok,call_id:a},{type:message,role:user,content:[{type:input_text,text:'Change 目录 ✨'}]}]}");
   JSONArray rows=new ChatWire().encode(src,"mock").getJSONArray("messages");
   assert rows.length()==4;
   assert rows.getJSONObject(2).getString("tool_call_id").equals("a");
   assert rows.getJSONObject(3).getString("role").equals("user");
   assert rows.getJSONObject(3).getString("content").equals("Change 目录 ✨");
   System.out.println("PASS: ACK before item, item before ACK, rejection, mismatch, duplicate and wrong owner events, ChatWire tool result + Unicode user steer");
 }
}
'''
with tempfile.TemporaryDirectory() as d:
    j=Path(d)/'SteerCheck.java';j.write_text(java)
    jar=__import__('sys').argv[1]
    bin=Path(os.environ['JAVA_HOME'])/'bin'
    run([bin/'javac','-cp',jar,'-d',d,j,source/'ChatHistory.java',source/'ChatWire.java',source/'ModelFailure.java',Path('android/features/ModelAdapter.java')],check=True)
    run([bin/'java','-ea','-cp',d+':'+jar,'app.vivy.android.SteerCheck'],check=True)
