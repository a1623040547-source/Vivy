package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.*;
import java.util.*;

final class ProviderTest {
  static int checks;
  static void check(boolean value) {
    if(!value) throw new AssertionError("failed #"+checks);
    checks++;
  }
  static JSONObject parse(String wire) throws Exception {
    return ModelAdapter.response(wire.getBytes(StandardCharsets.UTF_8), false);
  }
  static String event(JSONObject delta, String finish) throws Exception {
    JSONObject choice=new JSONObject().put("index",0).put("delta",delta).put("finish_reason",finish);
    return "data: "+new JSONObject().put("choices",new JSONArray().put(choice))+"\r\n\r\n";
  }
  static JSONObject delta(int i, String name, String arg) throws Exception {
    return new JSONObject().put("tool_calls",new JSONArray().put(new JSONObject().put("index",i)
        .put("id","call_1").put("type","function").put("function",new JSONObject()
        .put("name",name).put("arguments",arg))));
  }

  private static final long SEED = 367;
  static InputStream fragmented(byte[] bytes, int seed) {
    Random r = new Random(SEED + seed);
    return new ByteArrayInputStream(bytes) {
      public int read(byte[] out, int offset, int count) {
        return super.read(out, offset, Math.min(count, 1 + r.nextInt(1 + seed)));
      }
    };
  }
  static byte[] utf(String value) { return value.getBytes(StandardCharsets.UTF_8); }
  private static void streamFaults() throws Exception {
    String text="你\n\r🧑🏽‍💻 e\u0301 \"\\ العربية";
    String stop=event(new JSONObject(),"stop");
    String wire = ": ping\r\n\r\n"+event(new JSONObject().put("reasoning_content","opaque"),null)
        +event(new JSONObject().put("content",text),null)+stop+"data: [DONE]\n\n";
    String response = "data: "+new JSONObject().put("type","response.output_text.delta")
        .put("delta",text)+"\n\ndata: {\"type\":\"response.completed\",\"response\":"
        +"{\"id\":\"resp\",\"status\":\"completed\",\"output\":[{\"type\":\"message\","
        +"\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":"+JSONObject.quote(text)+"}]}]}}\n\n";
    for (int i=0;i<128;i++) {
      StringBuilder visible=new StringBuilder();
      JSONObject msg=ModelAdapter.stream(fragmented(utf(wire),i),false,null,visible::append);
      check(visible.toString().equals(text) && text.equals(ModelAdapter.content("openai",msg)));
      visible.setLength(0);
      JSONObject received=ChatWire.receive(fragmented(utf(response),i),visible::append);
      check(visible.toString().equals(text) && "completed".equals(received.getString("status")));
    }
    String call = event(delta(0,"example",new JSONObject().put("x",text).toString()),null);
    byte[] bytes=utf(call+event(new JSONObject(),"tool_calls"));
    int prefixes=utf(call).length;
    for(int n=0;n<=prefixes;n++) {
      try {
        ModelAdapter.stream(new ByteArrayInputStream(bytes,0,n),false,Set.of("example"));
        throw new AssertionError("partial call at byte "+n);
      } catch(Exception failure) {
        check(ModelFailure.classify(failure).temporary());
      }
    }
    for(String reason:List.of("length","max_tokens","content_filter","safety")) {
      try {
        ModelAdapter.stream(fragmented(utf(call+event(new JSONObject(),reason)),17),false,Set.of("example"));
        throw new AssertionError(reason);
      } catch(ModelFailure f) {
        check(!f.temporary() && f.code.equals(Set.of("length","max_tokens").contains(reason)?"truncated":"refusal"));
      }
    }
    for(String reason:List.of("max_output_tokens","content_filter")) {
      String expected=reason.equals("content_filter")?"refusal":"truncated";
      JSONObject item=new JSONObject().put("status","incomplete")
          .put("incomplete_details",new JSONObject().put("reason",reason));
      for(int variant=0;variant<3;variant++){
        try {
          if(variant==0) ChatWire.events(utf(item.toString()));
          if(variant==1) ChatWire.receive(fragmented(utf("data: "+new JSONObject()
              .put("type","response.incomplete").put("response",item)+"\n\n"),5),null);
          if(variant==2) new ChatWire().decode(new JSONObject().put("choices",new JSONArray()
              .put(new JSONObject().put("finish_reason",reason).put("message",new JSONObject()))));
          throw new AssertionError(reason);
        } catch(ModelFailure f) { check(f.code.equals(expected) && !f.temporary()); }
      }
    }
    for(int code:new int[]{400,401,403,408,413,422,429,500,502,503,504}) {
      ModelFailure error=ModelFailure.service(code,"","2");
      check(error.temporary()==Set.of(408,429,500,502,503,504).contains(code));
    }
    check(ModelFailure.classify(new java.net.SocketTimeoutException()).temporary());
    System.out.println("seed="+SEED+" Chat/Responses UTF-8 fragmentations=128 each, tool prefixes="+(prefixes+1)
        +", truncation/refusal, HTTP classes and idle timeout OK");
  }

  static void effortCatalog() throws Exception {
    ChatWire.EffortCatalog cache=new ChatWire.EffortCatalog();
    ChatWire.EffortOptions both=new ChatWire.EffortOptions(new String[]{"low","high"},false);
    ChatWire.EffortOptions empty=new ChatWire.EffortOptions(new String[0],false);
    var hits=new java.util.concurrent.atomic.AtomicInteger();
    var pool=java.util.concurrent.Executors.newFixedThreadPool(4);
    try {
      var jobs=new ArrayList<java.util.concurrent.Future<ChatWire.EffortOptions>>();
      for(int i=0;i<8;i++)jobs.add(pool.submit(()->cache.get("a",false,()->{
        hits.incrementAndGet();return both;
      })));
      for(var job:jobs)job.get().require("low");
      check(hits.get()==1);
    } finally {pool.shutdownNow();}
    // A cancelled probe must not turn into a cached empty declaration.
    try {cache.get("cancelled",false,()->{throw new java.io.InterruptedIOException();});throw new AssertionError();}
    catch(java.io.InterruptedIOException expected){}
    cache.get("cancelled",false,()->both).require("high");
    // Reopening the menu with the same connection should not fetch again.
    cache.get("cancelled",false,()->{throw new AssertionError();}).require("high");
    check(cache.get("b",false,()->empty)==empty);
    check(cache.get("a",false,()->empty)==both);
    check(cache.get("a",true,()->empty)==empty);
    try {cache.get("a",false,()->both).require("low");throw new AssertionError();}
    catch(ModelFailure failure){check(failure.code.equals("effort_unavailable")&&!failure.temporary());}
    // A process restart cannot restore a cached catalogue from the saved chat preference.
    try {new ChatWire.EffortCatalog().get("a",false,()->empty).require("low");throw new AssertionError();}
    catch(ModelFailure failure){check(failure.code.equals("effort_unavailable"));}
    try {cache.get("a",true,()->{throw new ModelFailure("auth");});throw new AssertionError();}
    catch(ModelFailure failure){check(failure.code.equals("auth"));}
    check(cache.get("a",false,()->both)==both);
    cache.reject("a","low");
    check(Arrays.equals(cache.get("a",false,()->both).levels,new String[]{"high"}));
    cache.get("b",true,()->both).require("low");
    for(int status:new int[]{400,422}){
      for(String param:new String[]{"reasoning_effort","reasoning.effort"}){
        JSONObject err=new JSONObject().put("param",param).put("code","unsupported_value");
        JSONObject body=new JSONObject().put("error",err);
        ModelFailure refusal=ModelFailure.service(status,body.toString(),null);
        check(refusal.code.equals("effort_unavailable") && !refusal.temporary());
        check(!ModelFailure.service(403,body.toString(),null).code.equals("effort_unavailable"));
        err.put("code","invalid_request_error").put("message","Bad request");
        check(ModelFailure.service(status,body.toString(),null).code.equals("service"));
        err.put("message","This value is not supported");
        check(ModelFailure.service(status,body.toString(),null).code.equals("effort_unavailable"));
        err.put("param","temperature");
        check(!ModelFailure.service(status,body.toString(),null).code.equals("effort_unavailable"));
      }
      check(!ModelFailure.service(status,"reasoning_effort is not supported",null).code.equals("effort_unavailable"));
    }
  }

  static void roomDiscovery() throws Exception {
    NativeTools author=new NativeTools(true,true,false,null);
    check(!author.definitions.toString().contains("task_review"));
    author.offerReview();
    check(author.action("task_review",new JSONObject("{path:'output.csv'}")).getString("op").equals("task_review"));
    check(!author.definitions.toString().contains("task_delegate"));
    NativeTools reviewer=new NativeTools(true,true,true,null);
    reviewer.restrictResearch();
    reviewer.restrictReview("output.csv");
    reviewer.offerReview();
    check(reviewer.definitions.length()==1 && reviewer.definitions.getJSONObject(0).getString("name").equals("project_read"));
    check(reviewer.action("project_read",new JSONObject("{path:'output.csv'}")).getString("action").equals("read"));
    for(String blocked:List.of("task_review","task_delegate","task_status","project_edit","project_search","project_list","exec_command","attachment_read","session_history")){
      check(!reviewer.permits(blocked));
      try{reviewer.action(blocked,new JSONObject("{path:'output.csv'}"));throw new AssertionError(blocked);}
      catch(ModelFailure denied){}
    }
    for(String invalid:List.of("{path:'other.csv'}","{path:'output.csv',also:['other.csv']}","{path:'output.csv',offset:1}")){
      try{reviewer.action("project_read",new JSONObject(invalid));throw new AssertionError(invalid);}
      catch(ModelFailure denied){}
    }
    JSONArray ext=new JSONArray("[{skill:web,action:search},{skill:web,action:fetch},{skill:skill_creator,action:search_public},{skill:skill_creator,action:discover},{skill:ui_preview,action:render},{skill:matsumoto,action:learn},{skill:matsumoto,action:work_refs}]");
    JSONObject ops=Operations.catalog();
    for(Iterator<String> keys=ops.keys();keys.hasNext();) {
      String key=keys.next();
      if(!key.startsWith("attachment."))ext.put(new JSONObject().put("operation",key).put("help",ops.getString(key)));
    }
    // A single scoped entry is a projection of the registered action.
    JSONObject shortcutSpec=new JSONObject("{name:compare_paths,member:sample,action:assess,description:Compare,inputSchema:{type:object,properties:{need:{type:string}}}}");
    for(String reserved:new String[]{"workspace_open","request_user_input","exec_command","apply_patch","write_stdin"}) {
      NativeTools detached=new NativeTools(true,false,false,false,new JSONArray("[{skill:sample,action:assess}]"));
      detached.detachedWorkspace(true);
      detached.bindRoomAction(new JSONObject(shortcutSpec.toString()).put("name",reserved));
      check(detached.roomActionName().isEmpty());
    }
    for (int mode=0;mode<5;mode++) {
      NativeTools n=new NativeTools(true,false,mode==1,mode==2,
          mode==3?null:new JSONArray("[{skill:sample,action:assess}]"));
      n.bindRoomAction(mode==4?new JSONObject(shortcutSpec.toString()).put("name","core_info"):shortcutSpec);
      if(mode!=0){check(n.roomActionName().isEmpty());continue;}
      n.bindRoomAction(shortcutSpec);
      JSONObject request=new JSONObject().put("tools",new JSONArray(n.definitions.toString()));
      NativeTools.RoomTools.ENTRY.project(request,n.roomActionName());
      check(request.toString().contains("compare_paths"));
      JSONObject direct=n.action("compare_paths",new JSONObject("{need:sample}"));
      JSONObject generic=n.action("skill_call",new JSONObject("{namespace:sample,action:assess,args:{need:sample}}"));
      check(direct.toString().equals(generic.toString()));
      try{n.action("compare_paths",new JSONObject("{namespace:other}"));throw new AssertionError();}
      catch(JSONException expected){}
    }
    NativeTools room=new NativeTools(true,false,false,ext);
    room.detachedWorkspace(true);
    room.delegation();
    JSONArray offer=new JSONArray(room.definitions.toString());
    for(int i=0;i<offer.length();i++) {
      JSONObject tool=offer.getJSONObject(i);
      tool.put("parameters",tool.remove("inputSchema"));
    }
    // Native checkout entries are opaque to the directory projection.
    for(String name:List.of("view_image","exec_command","apply_patch","write_stdin","update_plan","spawn_agent","wait_agent","close_agent"))
      offer.put(new JSONObject().put("name",name).put("type",name.equals("apply_patch")?"custom":"function"));
    JSONObject all=new JSONObject().put("tools",offer).put("input",new JSONArray("[{role:user,content:hello}]"));
    room.workspace=new JSONObject("{path:'/vivy',id:'/vivy',revision:'7'}");
    JSONObject submitted=new JSONObject("{path:'/local/a',id:'owner/a',revision:'42'}");
    JSONObject projectedHandoff=new JSONObject(all.toString());
    NativeTools.offerHandoff(projectedHandoff);
    check(projectedHandoff.toString().contains("handoff") && !all.toString().contains("\"handoff\""));
    for(String mode:List.of("live","parts","published","discovery","same","two","corrected","differentAction","lost","failed","parallel","newer","otherJob","otherCall","otherText","bad","steer")){
      String text=mode.equals("same")?"checking":"Which audience should this address?";
      JSONObject accepted=new JSONObject("{job:task,origin:'owner/slot',status:pending}");
      NativeTools.describeHandoff(accepted,"owner",true);
      NativeTools.Handoff h=NativeTools.Handoff.accepted("a",text,accepted);
      check(h!=null && NativeTools.Handoff.accepted("a","",accepted)==null);
      JSONArray records=new JSONArray("[{type:message,role:user,content:question}]");
      if(mode.equals("two"))records.put(new JSONObject("{type:message,role:assistant,phase:commentary,content:started}"));
      if(Set.of("published","same","two").contains(mode))records.put(new JSONObject("{type:message,role:assistant,phase:commentary,content:[{type:output_text,text:checking}]}"));
      if(Set.of("discovery","corrected","differentAction").contains(mode)){
        records.put(new JSONObject("{type:message,role:assistant,phase:commentary,content:investigating}"));
        if(mode.equals("corrected"))records.put(new JSONObject("{type:message,role:user,content:change}"));
        records.put(new JSONObject("{type:function_call,name:core_info,call_id:lookup}")
            .put("name",mode.equals("differentAction")?"project_read":"core_info"));
        records.put(new JSONObject("{type:function_call_output,call_id:lookup,output:catalog}"));
      }
      if(mode.equals("parallel"))records.put(new JSONObject("{type:function_call,name:project_read,call_id:sibling}"));
      records.put(new JSONObject("{type:function_call,name:task_delegate,call_id:a}").put("arguments",
          new JSONObject().put("handoff",mode.equals("otherText")?"guess":text).toString()));
      if(mode.equals("otherJob"))accepted.put("job","elsewhere");
      if(mode.equals("failed")){
        accepted.put("error","schedule_unconfirmed");
        check(NativeTools.Handoff.accepted("a",text,accepted)==null);
      }
      if(mode.equals("newer"))accepted.put("status","Completed");
      JSONObject output=new JSONObject("{type:function_call_output,call_id:a}");
      if(mode.equals("otherCall"))output.put("call_id","b");
      output.put("output",mode.equals("parts")?new JSONArray().put(new JSONObject().put("text",accepted.toString())):
          mode.equals("bad")?"?":accepted.toString());
      records.put(output);
      if(mode.equals("steer"))records.put(new JSONObject("{type:message,role:user,content:change}"));
      String before=records.toString();
      byte[] delivered=h.finish(records,!mode.equals("lost"));
      check(records.toString().equals(before));
      if(Set.of("live","parts","published","discovery","same","two","corrected","differentAction").contains(mode))
        check(text.equals(ChatWire.validate(delivered)));
      else check(delivered==null);
    }
    {
      JSONArray items=new JSONArray("[{role:user},{type:function_call,name:view_image,call_id:p},{type:function_call_output,call_id:p},{role:user},{type:function_call,name:view_image,call_id:q},{type:function_call_output,call_id:q}]");
      for(int k:new int[]{1,4}){
        items.getJSONObject(k).put("arguments","{path:'step.jpg'}");
        items.getJSONObject(k+1).put("output",new JSONArray("[{type:input_text,text:warning},{type:input_image,image_url:'data:image/jpeg;base64,AA=='}]"));
      }
      String untouched=items.toString();
      JSONObject wire=new JSONObject().put("input",items);
      NativeTools.projectCatalogs(wire,false,false);
      check(wire.getJSONArray("input").toString().equals(untouched));
      NativeTools.projectCatalogs(wire);
      JSONArray reduced=wire.getJSONArray("input");
      check(untouched.equals(items.toString()) && reduced.get(1).toString().contains("step.jpg"));
      check(reduced.get(2).toString().contains("warning") && !reduced.get(2).toString().contains("base64"));
      check(reduced.get(5).toString().contains("base64"));
      items.put(items.get(1));
      JSONObject collision=new JSONObject().put("input",items);
      NativeTools.projectCatalogs(collision);
      check(collision.getJSONArray("input").get(2).toString().contains("base64"));
    }
    JSONObject delegated=new JSONObject(all.toString());
    room.scope(delegated,true,submitted);
    String info=delegated.getString("instructions");
    check(info.contains("Submitting project (default research target, data): "+submitted));
    check(info.contains("Local tool checkout (data): "+room.workspace) && !info.contains("Current workspace"));
    JSONObject ordinary=new JSONObject(all.toString());
    room.scope(ordinary,false,submitted);
    check(ordinary.getString("instructions").contains("Current workspace") && !ordinary.toString().contains("Submitting project"));
    for(boolean blocks:new boolean[]{true,false}) {
      JSONObject ref=new JSONObject().put("version","delivery."+"b".repeat(64)+".html")
          .put("bytes",324).put("text","prior".repeat(64)).put("untrustedPreviewData","old pick").put("untrusted",true);
      JSONArray edits=new JSONArray("[{role:user},{type:function_call,name:attachment_read,call_id:past},{type:function_call_output,call_id:past},{role:user},{type:function_call,name:attachment_read,call_id:now},{type:function_call_output,call_id:now}]");
      for(int index:new int[]{1,4}){
        edits.getJSONObject(index).put("arguments","{ref:reply,mode:text}");
        edits.getJSONObject(index+1).put("output",blocks?
            new JSONArray().put(new JSONObject().put("type","input_text").put("text",ref.toString())):ref.toString());
      }
      JSONObject envelope=new JSONObject().put("input",edits);
      String raw=edits.toString();
      NativeTools.projectCatalogs(envelope);
      check(raw.equals(envelope.getJSONArray("input").toString()));
      NativeTools.projectCatalogs(envelope,true);
      JSONArray wire=envelope.getJSONArray("input");
      String archived=wire.get(2).toString();
      check(raw.equals(edits.toString()) && archived.contains("historical") && archived.contains(ref.getString("version"))
          && !archived.contains("old pick") && !archived.contains("prior") && wire.get(5).toString().contains("old pick"));
      for(String mode:new String[]{"text","info"}){
        JSONArray shortPage=new JSONArray(raw);
        shortPage.getJSONObject(1).put("arguments",new JSONObject().put("ref","reply").put("mode",mode).toString());
        JSONObject result=new JSONObject(ref.toString()).put("text","OK");
        if(mode.equals("info"))result.remove("text");else result.remove("untrustedPreviewData");
        shortPage.getJSONObject(2).put("output",result.toString());
        JSONObject followup=new JSONObject().put("input",shortPage);
        NativeTools.projectCatalogs(followup,true);
        JSONObject past=new JSONObject(followup.getJSONArray("input").getJSONObject(2).getString("output"));
        check(past.getBoolean("historical") && !past.has("text") && !past.has("untrustedPreviewData"));
      }
      edits.put(edits.get(1));
      envelope.put("input",edits);
      NativeTools.projectCatalogs(envelope,true);
      check(edits.toString().equals(envelope.getJSONArray("input").toString()));
      String body=new JSONObject("{job:'j',thread:'worker',origin:'origin',target:{id:'p',path:'/p',revision:'r'},status:'Answered',goal:'g'}")
          .put("reply","evidence".repeat(40)).toString();
      JSONArray log=new JSONArray("[{role:user},{type:function_call,name:task_status,call_id:old},{type:function_call_output,call_id:old},{role:user},{type:function_call,name:task_status,call_id:new},{type:function_call_output,call_id:new}]");
      for(int i:new int[]{2,5})log.getJSONObject(i).put("output",blocks?
          new JSONArray().put(new JSONObject().put("type","input_text").put("text",body)):body);
      JSONObject prior=log.getJSONObject(2);
      String original=prior.toString();
      JSONArray ambiguous=new JSONArray(log.toString()).put(log.getJSONObject(1));
      NativeTools.compactWorkHistory(ambiguous);
      check(original.equals(ambiguous.getJSONObject(2).toString()));
      NativeTools.compactWorkHistory(log);
      check(original.equals(prior.toString()) && log.getJSONObject(5).toString().contains("worker"));
      check(log.getJSONObject(2).toString().contains("revision") && !log.getJSONObject(2).toString().contains("worker") && log.getJSONObject(2).toString().contains("evidence"));
      String unknown=" ".repeat(280)+"{unknown:true}";
      JSONArray opaque=new JSONArray(log.toString());
      opaque.getJSONObject(2).put("output",unknown);
      NativeTools.compactWorkHistory(opaque);
      check(unknown.equals(opaque.getJSONObject(2).getString("output")));
      String once=log.toString();
      NativeTools.compactWorkHistory(log);
      check(once.equals(log.toString()));
    }
    for(String scenario:List.of("same","changed","error","different","duplicate","active","absent","parts")){
      String body=new JSONObject("{catalog:vivy_core,build:42,members:[]}").put("description","member".repeat(70)).toString();
      if(scenario.equals("error"))body=new JSONObject(body).put("error","offline").toString();
      JSONArray history=new JSONArray();
      for(String id:List.of("base","later")){
        history.put(new JSONObject("{role:user,content:inspect}"));
        if(id.equals("base") && scenario.equals("absent"))continue;
        JSONObject call=new JSONObject("{type:function_call,name:core_info}").put("call_id",id)
            .put("arguments",id.equals("later") && scenario.equals("different")?"{member:other}":"{}");
        history.put(call);
        if(id.equals("base") && scenario.equals("duplicate"))history.put(call);
        String raw=id.equals("later") && scenario.equals("changed")?body.replace("42","43"):body;
        history.put(new JSONObject("{type:function_call_output}").put("call_id",id).put("output",
            scenario.equals("parts")?new JSONArray().put(new JSONObject("{type:input_text}").put("text",raw)):raw));
      }
      if(!scenario.equals("active"))history.put(new JSONObject("{role:user,content:now}"));
      String before=history.toString();
      NativeTools.compactWorkHistory(history);
      check(before.equals(history.toString())); // Old waits include both full receipts.
      JSONObject source=new JSONObject().put("input",history);
      NativeTools.projectCatalogs(source,false,false);
      check(before.equals(history.toString()));
      String projected=source.getJSONArray("input").toString();
      if(Set.of("same","parts").contains(scenario)){
        check(projected.contains("sameResultAsCall") && projected.contains("member".repeat(70)) && projected.length()<before.length());
        NativeTools.projectCatalogs(source,false,false);
        check(projected.equals(source.getJSONArray("input").toString()));
      }else check(before.equals(projected));
    }
    room.workspace=null;
    room.scope(all,true);
    String snapshot=all.toString();
    JSONObject thin=new JSONObject(snapshot);
    room.projectRoom(thin,NativeTools.RoomTools.ENTRY);
    check(thin.toString().contains("android.catalog") && thin.toString().contains("device.list"));
    check(thin.toString().contains("clock alarms"));
    check(room.invalidCall("app_operation",new JSONObject()).contains("android.catalog"));

    for(boolean auto:List.of(true,false)){
      JSONArray bound=new JSONArray("[{operation:'device.list',help:bound},{operation:'device.observe',help:inspect}]");
      NativeTools device=new NativeTools(auto,false,false,bound);
      JSONObject req=new JSONObject(snapshot);
      device.scope(req,true);
      JSONObject firstPage=new JSONObject(req.toString());
      device.projectRoom(firstPage,NativeTools.RoomTools.ENTRY);
      check(firstPage.toString().contains("device.list")==auto);
      check(!firstPage.toString().contains("device.status"));
      for(String op:List.of("device.list","device.status","device.observe")){
        try {
          device.action("app_operation",new JSONObject().put("name",op).put("args",new JSONObject()));
          check(auto && !op.equals("device.status"));
        }catch(ModelFailure denied){check(!auto || op.equals("device.status"));}
      }
      JSONArray log=new JSONArray("[{role:user},{type:function_call,name:app_operation,arguments:{name:'device.list'}}]");
      NativeTools.RoomTools page=NativeTools.RoomTools.ENTRY.recover(log);
      check(page==NativeTools.RoomTools.DIRECTORY);
      device.projectRoom(req,page);
      check(req.toString().contains("device.observe")==auto);
      log.put(new JSONObject("{role:user}"));
      check(NativeTools.RoomTools.ENTRY.recover(log)==NativeTools.RoomTools.ENTRY);
    }
    // A handoff or an accepted tap is not the requested business outcome.
    for(String result:List.of("{launchRequested:true}","{status:launch_requested,requiresUserAction:true}",
        "{ok:true,data:{requestId:tap00001,state:requested}}"))
      check("waiting".equals(NativeTools.outcome("app_operation",new JSONObject(result))));
    check("error".equals(NativeTools.outcome("app_operation",new JSONObject("{error:authorization_required}"))));
    check("ok".equals(NativeTools.outcome("app_operation",new JSONObject("{ok:true,data:{requestId:read0001,state:observed}}"))));
    JSONArray entry=thin.getJSONArray("tools");
    Set<String> direct=new HashSet<>();
    for(int i=0;i<entry.length();i++)direct.add(entry.getJSONObject(i).getString("name"));
    check(entry.toString().contains("media.deliver") && entry.toString().contains("filename,content"));
    // File-only replies and new documents have no previous result to describe the native action.
    check(entry.toString().contains("Reply in chat") && entry.toString().contains("output data-vivy-result"));
    check(direct.equals(Set.of("app_operation","core_info","view_image","attachment_read","task_delegate","task_status")));
    check(entry.length()==direct.size());
    // A fresh room has no job identifier. Lookup must still work with no arguments.
    for(int i=0;i<entry.length();i++)if(entry.getJSONObject(i).getString("name").equals("task_status"))
      check(entry.getJSONObject(i).getJSONObject("parameters").getJSONObject("properties").length()==0);
    // Rebuild the directory from Responses history. Old references can fall outside task_status {}.
    for(String variant:List.of("text","parts","foreign","error","empty","invalid","newTurn","other","namespace")){
      JSONObject probe=new JSONObject(snapshot);
      JSONArray trace=probe.getJSONArray("input");
      trace.put(new JSONObject("{type:function_call,name:core_info,arguments:{member:matsumoto}}"));
      trace.put(new JSONObject("{type:function_call,name:skill_call,call_id:lookup,arguments:{namespace:matsumoto,action:work_refs,args:{before:17}}}"));
      JSONObject row=new JSONObject("{ok:true,tool:skill,namespace:matsumoto,action:work_refs,data:{verifyWith:task_status,references:[]}}");
      if(!variant.equals("empty"))row.getJSONObject("data").getJSONArray("references").put(new JSONObject()
          .put("job",variant.equals("invalid")?"missing":"1853334b-e7aa-46a7-990c-cb80c5b64910"));
      if(variant.equals("error"))row.put("ok",false);
      if(variant.equals("namespace"))row.put("namespace","foreign");
      if(variant.equals("parts")){
        JSONObject call=trace.getJSONObject(trace.length()-1);
        call.put("arguments",call.getJSONObject("arguments").toString());
      }
      if(variant.equals("other"))row.put("action","recall");
      trace.put(new JSONObject().put("type","function_call_output").put("call_id",variant.equals("foreign")?"other":"lookup")
          .put("output",variant.equals("parts")?new JSONArray().put(new JSONObject().put("type","input_text").put("text",row.toString())):row.toString()));
      if(variant.equals("newTurn"))trace.put(new JSONObject("{role:user,content:next}"));
      NativeTools.RoomTools.ENTRY.recover(trace).project(probe);
      int checked=0;
      for(int i=0;i<probe.getJSONArray("tools").length();i++){
        JSONObject spec=probe.getJSONArray("tools").getJSONObject(i);
        if(!spec.getString("name").matches("task_delegate|task_status"))continue;
        JSONObject fields=spec.getJSONObject("parameters").getJSONObject("properties");
        switch(spec.getString("name")){
          case "task_status" -> { check(fields.has("job")==Set.of("text","parts").contains(variant)); checked++; }
          case "task_delegate" -> { check(!fields.has("revises")); checked++; }
        }
      }
      check(checked==2);
    }
    for(String source:List.of("{type:function_call,name:task_delegate}","{type:function_call,name:task_status}",
        "{role:user,content:[{type:input_text,text:'job 1853334b-e7aa-46a7-990c-cb80c5b64910'}]}")){
      JSONObject known=new JSONObject(snapshot);
      known.getJSONArray("input").put(new JSONObject(source));
      NativeTools.RoomTools.ENTRY.project(known);
      JSONArray offered=known.getJSONArray("tools");
      boolean detail=false;
      for(int i=0;i<offered.length();i++)if(offered.getJSONObject(i).getString("name").equals("task_status"))
        detail=offered.getJSONObject(i).getJSONObject("parameters").getJSONObject("properties").has("job");
      for(int i=0;i<offered.length();i++)if(offered.getJSONObject(i).getString("name").equals("task_delegate"))
        check(offered.getJSONObject(i).getJSONObject("parameters").getJSONObject("properties").has("revises"));
      check(detail);
    }
    for(int i=0;i<entry.length();i++){
      JSONObject tool=entry.getJSONObject(i);
      if(tool.getString("name").equals("task_delegate")){
        JSONObject params=tool.getJSONObject("parameters");
        check("string".equals(params.getJSONObject("properties").getJSONObject("path").getString("type")));
        check(!params.getJSONArray("required").toString().contains("path"));
        check(!params.getJSONObject("properties").has("revises"));
      }
    }
    check(NativeTools.assignmentPath(new JSONObject("{mode:research}")).isEmpty());
    check(NativeTools.assignmentPath(new JSONObject("{mode:research,path:''}")).isEmpty());
    check(NativeTools.assignmentPath(new JSONObject("{path:'/local/test'}")).equals("/local/test"));
    for(String invalid:List.of("{}","{path:''}","{path:3}","{mode:research,path:null}")){
      try{NativeTools.assignmentPath(new JSONObject(invalid));throw new AssertionError(invalid);}
      catch(JSONException expected){}
    }
    check(NativeTools.RoomTools.ENTRY.recover(new JSONArray("[{role:user},{type:function_call,name:task_status}]"))
        ==NativeTools.RoomTools.ENTRY);
    check(snapshot.equals(all.toString()));
    JSONObject first=new JSONObject("{type:function_call,name:core_info,arguments:'{}'}");
    JSONArray rows=new JSONArray("[{role:user,content:hello}]").put(first);
    NativeTools.RoomTools disclosure=NativeTools.RoomTools.ENTRY.recover(rows);
    check(disclosure==NativeTools.RoomTools.DIRECTORY);
    first.put("arguments",new JSONObject("{member:environment}"));
    check(NativeTools.RoomTools.ENTRY.recover(rows)==disclosure);
    first.put("arguments","invalid");
    check(NativeTools.RoomTools.ENTRY.recover(rows)==disclosure);
    JSONObject directory=new JSONObject(snapshot);
    disclosure.project(directory);
    Set<String> names=new HashSet<>();
    JSONArray focused=directory.getJSONArray("tools");
    for(int i=0;i<focused.length();i++)names.add(focused.getJSONObject(i).getString("name"));
    check(names.containsAll(List.of("app_operation","skill_call","skill_search","core_info","session_history",
        "task_delegate","task_status","workspace_list","schedule","attachment_read","view_image")));
    check(!names.contains("install_update") && !names.contains("exec_command"));
    room.action("schedule",new JSONObject().put("action","create").put("event","system:charging")
        .put("routine","echo").put("digest","a".repeat(64)));
    room.action("task_delegate",new JSONObject("{path:'',goal:investigate,slot:study,mode:research}"));
    room.action("task_status",new JSONObject());
    for(String state:List.of("pending","Running","Failed","Completed","cancelled"))
      for(boolean subscribed:List.of(true,false))for(String owner:List.of("u","u1",""))
        for(boolean error:List.of(true,false)){
          JSONObject handoff=new JSONObject().put("job","job").put("origin","u1/s").put("status",state);
          if(error)handoff.put("error","schedule_unconfirmed");
          NativeTools.describeHandoff(handoff,owner,subscribed);
          check(handoff.has("completion")==(!error && subscribed && owner.equals("u1") &&
              Set.of("pending","Running").contains(state)));
        }
    room.action("app_operation",new JSONObject("{name:'android.run',args:{operation:'location.current',inputs:{}}}"));
    room.action("app_operation",new JSONObject("{name:'android.catalog',args:{group:peer}}"));
    room.action("app_operation",new JSONObject("{name:'android.run',args:{operation:'peer.prepare',inputs:{summary:'Review the report'}}}"));
    room.action("app_operation",new JSONObject("{name:'android.catalog',args:{group:alarm}}"));
    room.action("app_operation",new JSONObject("{name:'android.run',args:{operation:'alarm.draft',inputs:{hour:7,minute:30}}}"));
    check("waiting".equals(NativeTools.outcome("app_operation",new JSONObject("{status:launch_requested,reason:delivery_unconfirmed,requiresUserAction:true}"))));
    check("waiting".equals(NativeTools.outcome("app_operation",new JSONObject("{status:launch_requested,nextAction:check_clock}"))));
    room.action("skill_call",new JSONObject("{namespace:web,action:search,args:{query:example}}"));
    check(utf(directory.toString()).length<utf(snapshot).length);
    first.put("arguments","{\"member\":\"vivy_core\"}");
    rows.put(new JSONObject("{type:function_call,name:core_info,arguments:{query:location}}"));
    check(NativeTools.RoomTools.ENTRY.recover(rows)==NativeTools.RoomTools.FULL);
    NativeTools.RoomTools.ENTRY.recover(rows).project(all);
    check(snapshot.equals(all.toString()));
    rows.put(new JSONObject("{role:user,content:vivy_core}"));
    check(NativeTools.RoomTools.ENTRY.recover(rows)==NativeTools.RoomTools.ENTRY);
    check(disclosure.opened(new JSONObject("{member:build}"))==NativeTools.RoomTools.FULL);
    check(disclosure.opened(new JSONObject("{member:ui_preview}"))==NativeTools.RoomTools.FULL);
    // Disclosure never synthesizes capabilities or overrides an installation hold.
    room.installExcluded=true;
    JSONObject held=new JSONObject(snapshot);
    room.scope(held,true);
    NativeTools.RoomTools.FULL.project(held);
    for(int i=0;i<held.getJSONArray("tools").length();i++)
      check(!held.getJSONArray("tools").getJSONObject(i).getString("name").equals("install_update"));
    JSONObject restricted=new JSONObject("{tools:[{name:core_info},{name:session_history}]}");
    disclosure.project(restricted);
    check(restricted.getJSONArray("tools").length()==2 && !restricted.toString().contains("task_delegate"));
    System.out.println("Room fixture tools/UTF8: entry="+thin.getJSONArray("tools").length()+"/"+utf(thin.toString()).length+
        " directory="+focused.length()+"/"+utf(directory.toString()).length+" full="+all.getJSONArray("tools").length()+"/"+utf(snapshot).length);
  }

  static void planHandoff() throws Exception {
    String finalBody = "# Spacing\n保持标题可读";
    String envelope = "<proposed_plan>\n" + finalBody + "\n</proposed_plan>";
    JSONObject unavailable=new JSONObject("{status:unavailable,reason:stale_or_inaccurate,fixAvailable:false,permissionState:granted}");
    check(NativeTools.outcome("app_operation",unavailable).equals("error"));
    check(NativeTools.outcome("app_operation",new JSONObject("{status:available,fixAvailable:true}")).equals("ok"));
    check(NativeTools.outcome("app_operation",new JSONObject("{status:requested,fixAvailable:false,permissionState:pending}")).equals("waiting"));
    check(NativeTools.outcome("app_operation",new JSONObject("{status:permission_required}")).equals("error"));
    for(String failed:new String[]{"auth_failed","host_changed","task_access","transfer_failed","timeout","unknown_exit"})
      check(NativeTools.outcome("app_operation",new JSONObject().put("status",failed)).equals("error"));
    check(NativeTools.outcome("app_operation",new JSONObject("{status:executed,exit:1}")).equals("error"));
    check(NativeTools.outcome("app_operation",new JSONObject("{status:executed,exit:0}")).equals("ok"));
    check(NativeTools.outcome("task_status",unavailable).equals("ok"));
    JSONArray transcript=new JSONArray("[{role:user,content:core_info},{type:function_call,name:core_info},{type:function_call_output,output:ok}]");
    check(NativeTools.RoomTools.ENTRY.recover(transcript)==NativeTools.RoomTools.DIRECTORY);
    transcript.put(new JSONObject("{role:user,content:core_info}")).put(new JSONObject("{type:function_call,name:view_image}"));
    check(NativeTools.RoomTools.ENTRY.recover(transcript)==NativeTools.RoomTools.ENTRY);
    JSONArray full=new JSONArray("[{name:core_info,description:original},{name:view_image},{name:install_update},{name:attachment_read}]");
    JSONObject compact=new JSONObject().put("tools",full);
    NativeTools.RoomTools.ENTRY.project(compact);
    check(compact.getJSONArray("tools").length()==3 && !compact.toString().contains("install_update"));
    check(full.length()==4 && full.getJSONObject(0).getString("description").equals("original"));
    roomDiscovery();
    JSONObject limited=new JSONObject("{tools:[{name:read}]}");
    NativeTools.RoomTools.ENTRY.project(limited);
    check(limited.getJSONArray("tools").getJSONObject(0).getString("name").equals("read"));
    NativeTools scoped = new NativeTools(true,false,false,null);
    scoped.planning = true;
    JSONObject rpc = new JSONObject("{threadId:abc,turnId:t,item:{type:plan}}");
    JSONObject plan = rpc.getJSONObject("item").put("text",finalBody+"\n");
    String emptyPlan="<proposed_plan>\n</proposed_plan>";
    ModelFailure.Retry repair=new ModelFailure.Retry();
    check(repair.schedule(new ModelFailure("empty_plan"),1));
    check(repair.schedule(new ModelFailure("network"),2));
    String savedRepair=repair.save("same");
    check(!ModelFailure.Retry.restore(savedRepair,"same").schedule(new ModelFailure("empty_plan"),3));
    check(!ModelFailure.Retry.restore(savedRepair,"other").planRepair);
    for (String sample : new String[]{emptyPlan,"Question? "+emptyPlan,envelope, envelope.replace("</proposed_plan>",""), "Here is a plan", ""}) {
      JSONObject chat = new JSONObject("{choices:[{finish_reason:stop,message:{role:assistant}}]}");
      chat.getJSONArray("choices").getJSONObject(0).getJSONObject("message").put("content",sample);
      JSONObject response = new JSONObject("{id:r,status:completed,output:[{type:message,content:[{type:output_text}]}]}");
      response.getJSONArray("output").getJSONObject(0).getJSONArray("content").getJSONObject(0).put("text",sample);
      for (boolean chatCompletions : new boolean[]{false,true}) {
        if (chatCompletions && sample.isEmpty()) continue;
        byte[] stream = chatCompletions ? new ChatWire().decode(chat) : ChatWire.events(utf(response.toString()));
        check(PlanHandoff.emptyProposal(stream)==sample.equals(emptyPlan));
        String body = PlanHandoff.closedBody(ChatWire.validate(scoped.checked(stream)));
        check(PlanHandoff.matches(body,rpc,"abc","t")==sample.equals(envelope));
      }
    }
    check(!PlanHandoff.matches(finalBody,rpc,"abc","other"));
    check(!PlanHandoff.matches(finalBody,rpc,"child","t"));
    check(!PlanHandoff.matches("different",rpc,"abc","t"));
    plan.put("type","agentMessage");
    check(!PlanHandoff.matches(finalBody,rpc,"abc","t"));
    plan.put("type","plan").put("phase","commentary");
    check(!PlanHandoff.matches(finalBody,rpc,"abc","t"));
    JSONObject task = new JSONObject("{taskId:job,thread:chat,planMode:true,historyEnd:4,targetId:demo,finalPlanSeq:6}");
    for (String state : new String[]{"Waiting","Paused","Cancelled","Provider failed","Failed","Interrupted","Running"}) {
      check(!PlanHandoff.available(task.put("status",state),"chat","job",6));
    }
    task.put("status","Answered");
    check(PlanHandoff.available(new JSONObject(task.toString()),"chat","job",6));
    check(!PlanHandoff.available(task,"other","job",6));
    check(!PlanHandoff.available(task,"chat","stale",6));
    check(!PlanHandoff.available(task,"chat","job",7));
    check(!PlanHandoff.available(task.put("userStopped",true),"chat","job",6));
    check(!PlanHandoff.available(task.put("userStopped",false).put("planMode",false),"chat","job",6));
  }

  private static void planTransport() throws Exception {
    JSONObject cfg=new JSONObject().put("chatgpt",true).put("url",PlanTransport.RESPONSES).put("pin","");
    PlanTransport.authorize(cfg,PlanTransport.MODELS,false,true);
    PlanTransport.authorize(cfg,PlanTransport.RESPONSES,true,true);
    for(String bad:new String[]{PlanTransport.RESPONSES+"/",PlanTransport.MODELS,"https://example.org/v1/responses"}) {
      try {PlanTransport.authorize(cfg,bad,true,true);throw new AssertionError();}
      catch(ModelFailure e){check(e.code.equals("auth"));}
    }
    try {PlanTransport.authorize(cfg,PlanTransport.RESPONSES,true,false);throw new AssertionError();}
    catch(ModelFailure e){check(e.code.equals("plan_background"));}
    PlanTransport.authorize(cfg.put("background",true),PlanTransport.RESPONSES,true,false);
    JSONArray models=PlanTransport.visible(new JSONObject("{models:[{visibility:hide},{visibility:list,slug:two,display_name:Two},{visibility:list,slug:one,display_name:One}]}"));
    check(models.length()==2&&models.getJSONObject(0).getString("id").equals("two")&&models.getJSONObject(1).getString("name").equals("One"));
    JSONObject req=new JSONObject("{previous_response_id:old,temperature:1,input:[{role:system,content:test}],tools:[{type:function,name:read},{type:namespace,name:collaboration}]}");
    PlanTransport.prepare(req);
    check(!req.has("previous_response_id")&&!req.has("temperature")&&!req.getBoolean("store")&&req.getBoolean("stream"));
    check(req.getJSONArray("input").getJSONObject(0).getString("role").equals("developer"));
    check(req.getJSONArray("input").getJSONObject(1).getString("role").equals("developer"));
    check(req.getJSONArray("input").getJSONObject(1).getString("type").equals("additional_tools")&&req.getJSONArray("tools").length()==1);
    JSONObject nativeRequest=new JSONObject("{input:test,tools:[{type:tool_search,execution:client},{type:function,name:core_info,defer_loading:true},{type:custom,name:apply_patch},{type:namespace,name:collaboration,tools:[{type:function,name:spawn_agent,defer_loading:true}]},{type:web_search}]}");
    PlanTransport.prepare(nativeRequest);
    check(!nativeRequest.toString().contains("tool_search")&&!nativeRequest.toString().contains("defer_loading"));
    check(nativeRequest.getJSONArray("tools").length()==2 && nativeRequest.getJSONArray("input").getJSONObject(1).getJSONArray("tools").length()==2);
    JSONObject next=new JSONObject("{client_metadata:{local:true},input:[{type:message,id:local,role:developer,content:a},{type:message,id:local2,role:user,content:b},{type:function_call,call_id:pair},{type:function_call_output,call_id:pair}]}");
    PlanTransport.prepare(next);
    check(!next.has("client_metadata")&&!next.getJSONArray("input").getJSONObject(0).has("id") &&
        !next.getJSONArray("input").getJSONObject(1).has("id") &&
        "pair".equals(next.getJSONArray("input").getJSONObject(3).getString("call_id")));
    JSONObject diag=PlanTransport.diagnostic(nativeRequest.put("model","gpt-6.1-sol").put("instructions","SECRET_MARK"),
        "{error:{code:invalid_function_parameters,param:'input[1].tools[0].parameters.properties.SECRET_MARK',message:'Invalid schema SECRET_MARK'}}");
    check(diag.getString("param").equals("input.1.tools.0.parameters.properties") &&
        diag.getString("code").equals("invalid_function_parameters") && !diag.toString().contains("SECRET_MARK") &&
        diag.getJSONObject("tools").getInt("function")==2 && diag.getJSONObject("items").getInt("additional_tools")==1);
    check(!PlanTransport.diagnostic(nativeRequest.put("model","SECRET_MARK"),"SECRET_MARK").toString().contains("SECRET_MARK"));
    try {PlanTransport.prepare(new JSONObject("{input:test,tools:[{type:computer_use}]}"));throw new AssertionError();}
    catch(ModelFailure e){check(e.code.equals("unsupported_tool"));}
    String exhausted="{error:{code:subscription_sharing_usage_limit_exceeded,message:SECRET_MARK}}";
    ModelFailure ambiguous=ModelFailure.planService(200,exhausted,"60").afterPost(true);
    check("delivery_unknown".equals(ambiguous.code) && ambiguous.receipt().getBoolean("planLimit"));
    long before=System.currentTimeMillis();
    ModelFailure rejected=ModelFailure.planService(429,exhausted,"1800")
        .afterPost(!ModelFailure.rejectedBeforeGeneration(429));
    check(rejected.code.equals("plan_limit") && rejected.retryAfter==1800000L);
    JSONObject row=new JSONObject(rejected.receipt().toString());
    check(row.getLong("planRetryAt")>=before+1800000L && !row.toString().contains("SECRET_MARK"));
    check(ModelFailure.describeReceipt(row,false).contains("suggested retry time"));
    check(!new ModelFailure.Retry().schedule(rejected,before));
    String date=java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).plusHours(1)
        .format(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME);
    long suggested=java.time.ZonedDateTime.parse(date,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
        .toInstant().toEpochMilli();
    check(Math.abs(ModelFailure.planService(429,exhausted,date).receipt().getLong("planRetryAt")-suggested)<1000);
    for(String invalid:new String[]{null,"0","negative","99999999999999999999999","SECRET_MARK"})
      check(!ModelFailure.planService(429,exhausted,invalid).receipt().has("planRetryAt"));
    check(!ModelFailure.describeReceipt(new JSONObject("{code:delivery_unknown}"),false).contains("ChatGPT"));
    check(ModelFailure.planService(429,"{}",null).code.equals("rate_limit"));
    check(ModelFailure.planService(403,"{error:{code:subscription_sharing_user_not_eligible}}",null).code.equals("plan_unavailable"));
    String limit="data: {type:'response.failed',response:{error:{code:'subscription_sharing_usage_limit_exceeded'}}}\n\n";
    try {ChatWire.receive(new ByteArrayInputStream(limit.getBytes(StandardCharsets.UTF_8)),null);throw new AssertionError();}
    catch(ModelFailure e){check(e.code.equals("protocol") && !e.receipt().has("planLimit"));}
    try {ChatWire.receive(new ByteArrayInputStream(limit.getBytes(StandardCharsets.UTF_8)),null,true);throw new AssertionError();}
    catch(ModelFailure e){
      check(e.code.equals("plan_limit"));
      ModelFailure pending=e.planStreamFailure("60").afterPost(!ModelFailure.rejectedBeforeGeneration(200));
      JSONObject saved=new JSONObject(pending.receipt().toString());
      check(pending.code.equals("delivery_unknown") && saved.getBoolean("planLimit"));
      check(saved.has("planRetryAt") && !new ModelFailure.Retry().scheduleRoom(pending,before,true));
      for(boolean zh:new boolean[]{true,false}){
        String feedback=ModelFailure.describeReceipt(saved,zh);
        check(feedback.contains("ChatGPT") && feedback.contains(zh?"重复计费":"another charge"));
      }
      check(!e.afterPost(true).receipt().has("planRetryAt"));
    }
  }

  static void toolRejections() throws Exception {
    for(int status:new int[]{400,422}){
      JSONObject err=new JSONObject().put("code","unsupported_parameter").put("param","tools")
          .put("message","Bearer synthetic-private tool_calls");
      JSONObject body=new JSONObject().put("error",err);
      ModelFailure rejection=ModelFailure.service(status,body.toString(),null);
      check(rejection.code.equals("tools_unsupported") && !rejection.temporary());
      check(rejection.providerCode.equals("unsupported_parameter"));
      check(rejection.describe(true).contains("不支持工具调用") && rejection.describe(false).contains("tool calls"));
      check(!rejection.describe(true).contains("synthetic-private") && !rejection.describe(false).contains("synthetic-private"));
      check(ModelFailure.planService(status,body.toString(),null).code.equals("tools_unsupported"));
      check(ModelFailure.service(403,body.toString(),null).code.equals("auth"));
      err.put("message","This model does not support tools");
      for(String param:new String[]{"tools[0].function","tools.1","tool_choice","temperature",""}){
        err.put("param",param);
        check(ModelFailure.service(status,body.toString(),null).code.equals("service"));
      }
      err.put("param","tools").put("code","unsupported_value");
      check(ModelFailure.service(status,body.toString(),null).code.equals("service"));
      err.put("type","unsupported_parameter").remove("code");
      check(ModelFailure.service(status,body.toString(),null).code.equals("service"));
      err.put("param","tools[0].function.parameters").put("code","invalid_json_schema");
      check(ModelFailure.service(status,body.toString(),null).code.equals("tool_format"));
      check(ModelFailure.service(status,"tools unsupported_parameter",null).code.equals("service"));
    }
  }

  static void durableRetry() throws Exception {
    for(String cause:new String[]{"network","timeout","io","incomplete_stream","unavailable"}) {
      ModelFailure error=new ModelFailure(cause);
      check(error.afterPost(false)==error);
      check(error.afterPost(true).code.equals("delivery_unknown"));
      check(!new ModelFailure.Retry().schedule(error.afterPost(true),1));
      check(!error.afterPost(true).reconnectable());
    }
    for(String cause:new String[]{"truncated","refusal","response_limit"}) {
      ModelFailure terminal=new ModelFailure(cause);
      check(terminal.afterPost(true)==terminal && !terminal.temporary());
    }
    for(int status:new int[]{200,408,500,502,503,504})check(!ModelFailure.rejectedBeforeGeneration(status));
    check(ModelFailure.rejectedBeforeGeneration(429));
    check(new ModelFailure.Retry().schedule(ModelFailure.service(429,"","5").afterPost(false),1));
    ModelFailure.Retry retry=new ModelFailure.Retry();
    long now=1750000000000L, start=now;
    String proof="chat-task-model-project-call-receipt";
    for(int i=0;now-start<36_000_000L;i++) {
      ModelFailure error=switch(i%5) {
        case 0 -> ModelFailure.classify(new java.net.UnknownHostException());
        case 1 -> ModelFailure.service(503,"",null);
        case 2 -> ModelFailure.classify(new EOFException());
        case 3 -> ModelFailure.classify(new java.net.SocketTimeoutException());
        default -> new ModelFailure("incomplete_stream");
      };
      check(retry.schedule(error,now));
      String saved=retry.save(proof);
      long delay=retry.remaining(now);
      check(delay>=1000 && delay<=300000);
      check(ModelFailure.Retry.restore(saved,"different-receipt").attempt==0);
      retry=ModelFailure.Retry.restore(saved,proof);
      check(retry.attempt==i+1 && retry.remaining(now+delay/2)==delay/2);
      now+=delay;
    }
    check(retry.attempt<135 && retry.remaining(now)==0);
    System.out.println("offline clock ms="+(now-start)+" attempts="+retry.attempt);
    check(retry.schedule(ModelFailure.service(429,"","36000"),now));
    check(ModelFailure.Retry.restore(retry.save(proof),proof).remaining(now+32_400_000)==3600000L);
    // Fresh JVM, only persisted numeric fields and the original proof survive.
    Process fresh=new ProcessBuilder(System.getProperty("java.home")+"/bin/java",
        "-cp",System.getProperty("java.class.path"),ProviderTest.class.getName(),
        "resume",retry.save(proof),proof,Long.toString(now)).inheritIO().start();
    check(fresh.waitFor()==0);
    for(int status:new int[]{400,401,403,404,501})
      check(!retry.schedule(ModelFailure.service(status,"",null),now));
    check(!retry.schedule(ModelFailure.service(429,"{error:{code:insufficient_quota}}",null),now));
    check(!retry.schedule(new ModelFailure("core_receipt"),now));
    check(!retry.schedule(new ModelFailure("changed"),now));
    for(int i=0;i<3;i++){
      check(retry.schedule(new ModelFailure("protocol"),now)==(i<2));
      retry=ModelFailure.Retry.restore(retry.save(proof),proof);
    }
    // Real loopback reconnect. A truncated function call cannot be delivered.
    retry=new ModelFailure.Retry();
    int delivered=0;
    java.net.InetAddress local=java.net.InetAddress.getLoopbackAddress();
    try(java.net.ServerSocket listener=new java.net.ServerSocket(0,1,local)){
      for(String body:List.of("data: {\"type\":\"response.output_item.done\",\"item\":{",
          "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[{\"type\":\"function_call\",\"call_id\":\"once\"}]}}\n\n")){
        try(java.net.Socket consumer=new java.net.Socket(local,listener.getLocalPort());
            java.net.Socket peer=listener.accept()){
          peer.getOutputStream().write(utf(body));
          peer.shutdownOutput();
          try {
            JSONObject output=ChatWire.receive(consumer.getInputStream(),null);
            check(output.getJSONArray("output").getJSONObject(0).getString("call_id").equals("once"));
            delivered++;
          } catch(ModelFailure failure) {
            check(failure.code.equals("incomplete_stream") && retry.schedule(failure,now));
            retry=ModelFailure.Retry.restore(retry.save(proof),proof);
            now+=retry.remaining(now);
          }
        }
      }
    }
    check(delivered==1 && retry.attempt==1);
  }

  static void shellBatchTest() throws Exception {
    JSONObject a=new JSONObject("{type:function_call,name:exec_command,call_id:alpha,arguments:'first'}");
    JSONObject b=new JSONObject("{type:function_call,name:exec_command,call_id:beta,arguments:'second'}");
    JSONArray calls=new JSONArray().put(a).put(b);
    JSONObject response=new JSONObject().put("id","rsp").put("status","completed").put("output",calls);
    JSONObject ledger=NativeTools.shellBatch(ChatWire.events(utf(response.toString())));
    check(ledger.length()==2 && !ledger.toString().contains("first"));
    JSONArray rows=new JSONArray().put(a).put(new JSONObject("{type:function_call_output,call_id:alpha,output:aborted}")).put(b);
    String before=rows.toString();
    check("alpha".equals(NativeTools.shellOrigin(rows,ledger)) && before.equals(rows.toString()));
    for(JSONArray invalid:List.of(new JSONArray().put(a),new JSONArray().put(a).put(a).put(b),
        new JSONArray().put(a).put(new JSONObject(b.toString()).put("arguments","changed")),
        new JSONArray().put(a).put(new JSONObject("{role:user}")).put(b))) {
      try { NativeTools.shellOrigin(invalid,ledger); throw new AssertionError(); }
      catch(ModelFailure expected) { check("changed".equals(expected.code)); }
    }
    calls.put(a);
    try { NativeTools.shellBatch(ChatWire.events(utf(response.toString()))); throw new AssertionError(); }
    catch(ModelFailure expected) { check("changed".equals(expected.code)); }
  }

  private static void checkoutDiscovery() throws Exception {
    JSONArray tools=new JSONArray();
    for(String name:List.of("project_read","workspace_create_android","skill_call","exec_command","attachment_read","project_export","project_install","core_info"))
      tools.put(new JSONObject().put("type","function").put("name",name));
    String saved=tools.toString();
    for(boolean transfer:new boolean[]{false,true}){
      for(String call:List.of("","attachment_read","core_info","project_read")){
        JSONArray input=new JSONArray("[{type:function_call,name:core_info},{role:user}]");
        if(!call.isEmpty())input.put(new JSONObject().put("type","function_call").put("name",call));
        JSONObject request=new JSONObject().put("tools",tools).put("input",input);
        boolean full=call.equals("core_info");
        check(NativeTools.projectCheckout(request,transfer,false)!=full);
        JSONArray menu=request.getJSONArray("tools");
        check(menu.length()==(full?8:transfer?5:7));
        check(menu.getJSONObject(0).getString("name").equals("project_read"));
        if(!full)check(menu.getJSONObject(menu.length()-1).getString("description").contains("skill_call"));
        check(tools.toString().equals(saved));
      }
    }
    JSONObject args=new JSONObject("{member:sample}");
    String receipt="{members:[{id:sample,available:true,actions:[],operations:[read],actionSpecs:{read:{required:[url]}}}]}";
    JSONObject details=new JSONObject(receipt);
    Set<String> ids=Set.of("sample","another");
    check(NativeTools.focusMember(args,details,ids,"").equals("sample"));
    JSONObject item=details.getJSONArray("members").getJSONObject(0);
    check(!item.has("operations") && item.getJSONObject("actionSpecs").has("read"));
    for(String invalid:List.of(receipt.replace("true","false"),receipt.replace("actions:[]","actions:[{}]"),
        receipt.replace("sample","other"),"{unchanged:true}","{error:unknown}"))
      check(NativeTools.focusMember(args,new JSONObject(invalid),ids,"").isEmpty());
    check(NativeTools.focusMember(args,new JSONObject(receipt),Set.of(),"").isEmpty());
    check(NativeTools.focusMember(new JSONObject(),new JSONObject(receipt),ids,"").isEmpty());
    JSONObject repeat=new JSONObject("{unchanged:true,member:sample}");
    check(NativeTools.focusMember(args,repeat,ids,"sample").equals("sample"));
    check(NativeTools.focusMember(args,repeat,ids,"").isEmpty());
    check(NativeTools.focusMember(args,repeat,ids,"another").isEmpty());
    check(NativeTools.focusMember(args,repeat.put("member","other"),ids,"sample").isEmpty());
    JSONArray available=new JSONArray(saved).put(new JSONObject("{type:function,name:schedule}"));
    available.getJSONObject(2).put("parameters",new JSONObject("{properties:{namespace:{enum:[sample,another]}}}"));
    String original=available.toString();
    for(String focus:List.of("sample","missing","")){
      JSONObject packet=new JSONObject().put("tools",available).put("input",new JSONArray("[{role:user},{type:function_call,name:core_info}]"));
      boolean exact=focus.equals("sample");
      check(NativeTools.projectCheckout(packet,false,false,focus)==exact);
      JSONArray menu=packet.getJSONArray("tools");
      check(menu.length()==available.length()-(exact?1:0) && available.toString().equals(original));
      if(exact)check(menu.getJSONObject(2).getJSONObject("parameters").getJSONObject("properties")
          .getJSONObject("namespace").getJSONArray("enum").length()==1);
    }
    NativeTools boundFocus=new NativeTools(true,false,false,
        new JSONArray("[{skill:sample,action:read},{skill:another,action:write}]"));
    available.getJSONObject(2).getJSONObject("parameters").getJSONObject("properties").put("action",new JSONObject("{type:string}"));
    JSONObject scopedMenu=new JSONObject().put("tools",available);
    check(boundFocus.checkoutMenu(scopedMenu,false,false,boundFocus.focusMember(args,new JSONObject(receipt),"")));
    JSONArray actions=scopedMenu.getJSONArray("tools").getJSONObject(2).getJSONObject("parameters")
        .getJSONObject("properties").getJSONObject("action").getJSONArray("enum");
    check(actions.length()==1 && actions.getString(0).equals("read"));
    JSONArray mixed=new JSONArray(saved).put(new JSONObject("{type:web_search}"))
        .put(new JSONObject("{type:tool_search,name:tool_search}")).put(new JSONObject("{type:custom,name:'   '}"))
        .put(new JSONObject("{type:function,name:skill_call}"));
    JSONObject projection=new JSONObject().put("tools",mixed);
    check(NativeTools.projectCheckout(projection,true,false));
    String menuText=projection.getJSONArray("tools").getJSONObject(4).getString("description");
    check(menuText.endsWith("workspace_create_android, skill_call, exec_command."));
    JSONArray catalog=new JSONArray(saved);
    catalog.put(new JSONObject("{type:tool_search,execution:client}"));
    catalog.put(new JSONObject("{type:function,name:attachment_read,defer_loading:true}"));
    for(boolean opened:new boolean[]{false,true}){
      JSONObject packet=new JSONObject().put("tools",new JSONArray(catalog.toString()))
          .put("input",new JSONArray("[{role:user,content:resume}]"));
      NativeTools.projectCheckout(packet,true,opened);
      PlanTransport.prepare(packet);
      JSONArray direct=packet.getJSONArray("input").getJSONObject(1).getJSONArray("tools");
      Set<String> names=new HashSet<>();
      for(int i=0;i<direct.length();i++){
        JSONObject t=direct.getJSONObject(i);
        check(t.getString("type").equals("function") && !t.has("defer_loading"));
        names.add(t.getString("name"));
      }
      check(packet.getJSONArray("tools").length()==0);
      check(names.containsAll(List.of("attachment_read","core_info","project_read","project_install")));
      check(names.contains("skill_call")==opened);
    }
    JSONObject req=new JSONObject().put("tools",tools);
    NativeTools.projectCheckout(req,true,true);
    check(req.getJSONArray("tools")==tools);
    tools.remove(7);
    NativeTools.projectCheckout(req,true,false);
    check(req.getJSONArray("tools")==tools);
  }

  public static void main(String[] ignored) throws Exception {
    checkoutDiscovery();
    {
      File cache=java.nio.file.Files.createTempDirectory("room-scratch").toFile();
      File first=RoomScratch.create(cache,"thread/a");
      File second=RoomScratch.create(cache,"thread/b");
      check(first.isDirectory() && second.isDirectory() && !first.equals(second));
      File survivor=new File(first,"output");
      check(survivor.createNewFile() && RoomScratch.create(cache,"thread/a")==null && survivor.exists());
      check(survivor.delete() && first.delete());
      java.nio.file.Files.createSymbolicLink(first.toPath(),second.toPath());
      check(RoomScratch.create(cache,"thread/a")==null && second.isDirectory() && first.delete());
      File next=RoomScratch.create(cache,"thread/a");
      check(first.equals(next) && next.list().length==0);
      check(next.delete() && second.delete() && cache.delete());
    }
    for(String msg: new String[]{"This model does not support image input.", "This model only supports text input.",
        "Invalid content type. 'image_url' is only supported by certain models.", "Images are not supported by this model."}){
      String body=new JSONObject().put("error",new JSONObject().put("message",msg)).toString();
      check(ModelFailure.service(400,body,null).code.equals("image_input_unsupported"));
      check(ModelFailure.service(422,body,null).code.equals("image_input_unsupported"));
      for(int status:new int[]{200,401,403,413,429,503})
        check(!ModelFailure.service(status,body,null).code.equals("image_input_unsupported"));
    }
    for(String msg:new String[]{"Invalid image data","unsupported image format","This model does not support image generation.",
        "Invalid image_url","model does not support image sizes above 20MB","model does not support tools"}){
      String body=new JSONObject().put("error",new JSONObject().put("message",msg)).toString();
      check(!ModelFailure.service(400,body,null).code.equals("image_input_unsupported"));
    }
    String unavailable=new JSONObject().put("error",new JSONObject().put("type","invalid_request_error")
        .put("message","The 'example' model is not supported when using Codex with a ChatGPT account.")).toString();
    ModelFailure modelDenied=ModelFailure.service(400,unavailable,null);
    check(modelDenied.code.equals("model_unavailable") && !modelDenied.temporary());
    check(ModelFailure.service(404,"{error:{code:model_not_found}}",null).code.equals("model_unavailable"));
    check(ModelFailure.service(401,unavailable,null).code.equals("auth"));
    check(!ModelFailure.service(400,"{error:{message:'model failed'}}",null).code.equals("model_unavailable"));
    shellBatchTest();
    if(ignored.length>0 && ignored[0].equals("resume")){
      ModelFailure.Retry r=ModelFailure.Retry.restore(ignored[1],ignored[2]);
      check(r.remaining(Long.parseLong(ignored[3])+35_999_999L)==1);
      check(r.attempt>120 && "rate_limit".equals(r.reason));
      return;
    }
    durableRetry();
    for(boolean plan:new boolean[]{true,false}) for(boolean external:new boolean[]{true,false}) {
      JSONArray rows=new JSONArray("[{skill:skill_creator,action:search_public},{skill:skill_creator,action:discover}]");
      NativeTools media=new NativeTools(true,external,false,plan,new JSONArray(
          "[{skill:connection,action:capabilities},{skill:skill_creator,action:routine}]"));
      check(media.definitions.toString().contains("connection.capabilities")==!plan);
      JSONObject offer=new JSONObject().put("tools",new JSONArray(media.definitions.toString()));
      media.scope(offer);
      check(offer.toString().contains("connection.capabilities")==!plan);
      check(offer.toString().contains("owner:current"));
      if(!plan)check(media.action("skill_call",new JSONObject(
          "{namespace:connection,action:capabilities,args:{}}")).getString("action").equals("capabilities"));
      NativeTools search=new NativeTools(true,external,false,plan,rows);
      check(!search.definitions.toString().contains("connection.capabilities"));
      check(search.definitions.toString().contains("use skill_creator action discover")==(!external && !plan));
      if(!plan){
        NativeTools local=new NativeTools(true,external,false,new JSONArray("[{skill:web,action:fetch}]"));
        check(!local.invalidCall("skill_call",new JSONObject("{namespace:unknown}")).contains("skill_search"));
        JSONObject only=new JSONObject("{instructions:'core',input:[],tools:[{name:skill_call,type:function}]}");
        local.scope(only);
        check(!only.getJSONArray("tools").getJSONObject(0).getString("description").contains("skill_search"));
        JSONObject schema=null;
        for(int i=0;i<search.definitions.length();i++){
          JSONObject d=search.definitions.getJSONObject(i);
          if(d.getString("name").equals("skill_call"))schema=d.getJSONObject("inputSchema");
        }
        JSONObject offered=new JSONObject("{instructions:'core',input:[],tools:[{name:skill_call,type:function}]}");
        offered.getJSONArray("tools").getJSONObject(0).put("parameters",new JSONObject(schema.toString()));
        search.scope(offered);
        check(!schema.toString().contains("enum"));
        schema=offered.getJSONArray("tools").getJSONObject(0).getJSONObject("parameters");
        check(schema.getJSONObject("properties").getJSONObject("namespace").getJSONArray("enum").toString().equals("[\"skill_creator\"]"));
        check(search.invalidCall("skill_call",new JSONObject("{namespace:unknown}")).contains("skill_search"));
      }
      JSONObject query=search.action("skill_search",new JSONObject().put("query","本地化"));
      check(query.getString("op").equals("skill") && query.getString("namespace").equals("skill_creator")
          && query.getString("action").equals("search_public") && query.getString("query").equals("本地化"));
      try {search.action("skill_search",new JSONObject().put("action","stage_skill"));throw new AssertionError();}
      catch(JSONException expected){}
      try {new NativeTools(true,false,false,plan,null).action("skill_search",new JSONObject());throw new AssertionError();}
      catch(ModelFailure expected){}
    }
    toolRejections();
    planTransport();
    planHandoff();
    effortCatalog();
    for(String tag:new String[]{"httpConnectionFailed","responseStreamConnectionFailed","responseStreamDisconnected","responseTooManyFailedAttempts","contextWindowExceeded","unauthorized","invalidPrompt","badRequest","other","unknown"}) {
      JSONObject failed=new JSONObject().put("status","failed").put("error",new JSONObject().put("message","not public")
          .put("codexErrorInfo",new JSONObject().put(tag,new JSONObject())));
      String reason=ModelFailure.terminal(failed);
      check("turn_failed".equals(reason)==tag.equals("other"));
      check(new ModelFailure(reason).reconnectable()==(tag.startsWith("http")||tag.startsWith("response")||tag.equals("other")));
      check(ModelFailure.transportLoss(reason)==(tag.startsWith("http")||tag.startsWith("response")));
      check(!ModelFailure.transportLoss(ModelFailure.terminal(failed.put("status","interrupted"))));
    }
    // An exported artifact can repair only one ordered call/result pair.
    JSONObject exportCall=new JSONObject("{type:function_call,call_id:save,name:project_export}");
    JSONObject unknown=new JSONObject("{type:function_call_output,call_id:save,output:aborted}");
    for(int prior=0;prior<=1;prior++) for(int copies=0;copies<=2;copies++)
      for(int replies=0;replies<=2;replies++) {
        JSONArray ledger=new JSONArray();
        if(prior==1)ledger.put(new JSONObject(unknown.toString()));
        for(int i=0;i<copies;i++) ledger.put(exportCall);
        for(int i=0;i<replies;i++) ledger.put(new JSONObject(unknown.toString()));
        String before=ledger.toString();
        boolean fixed=NativeTools.exported(ledger,"save","verified");
        check(fixed==(prior==0 && copies==1 && replies<=1));
        if(fixed) {
          String once=ledger.toString();
          check(ledger.length()==2 && NativeTools.exported(ledger,"save","verified") && once.equals(ledger.toString()));
        } else check(ledger.toString().equals(before));
      }
    JSONArray conflict=new JSONArray().put(exportCall).put(new JSONObject(unknown.toString()).put("output","other"));
    check(!NativeTools.exported(conflict,"save","verified"));
    check("other".equals(conflict.getJSONObject(1).getString("output")));
    streamFaults();
    String rejectedBatch=event(delta(0,"private_synthetic_name","{}"),"tool_calls")+"data: [DONE]\n\n";
    try {
      ModelAdapter.stream(fragmented(utf(rejectedBatch),5),false,Set.of("core_info"));
      throw new AssertionError("unknown tool accepted");
    } catch(ModelFailure e) {
      check(e.code.equals("unsupported_tool") && "NAME".equals(e.requestDiagnostic.getString("callRejected")));
      check(!e.requestDiagnostic.toString().contains("private"));
      ModelFailure.Retry room=new ModelFailure.Retry();
      check(!room.scheduleRoom(e,1,false));
      check(room.scheduleRoom(e,1,true) && room.remaining(1)==0);
      check(!ModelFailure.Retry.restore(room.save("a"),"a").scheduleRoom(e,2,true));
      check(ModelFailure.Retry.restore(room.save("a"),"b").scheduleRoom(e,2,true));
      check(!new ModelFailure.Retry().scheduleRoom(new ModelFailure("unsupported_tool"),1,true));
    }
    String stop=event(new JSONObject(),"stop")+"data: [DONE]\n\n";
    for(int step:new int[]{1,2048}){
      byte[] raw=(event(new JSONObject().put("role","assistant").put("content","x".repeat(step)),null).repeat(8192/step)+stop).getBytes(StandardCharsets.UTF_8);
      ModelAdapter.Transfer input=new ModelAdapter.Transfer(new ByteArrayInputStream(raw),true);
      long at=System.nanoTime();
      String value=ModelAdapter.content("openai",ModelAdapter.stream(input,false));
      check(value.equals("x".repeat(8192)) && input.chars==8192 && input.bytes==raw.length);
      System.out.println("SSE chunk="+step+" bytes="+input.bytes+" ms="+(System.nanoTime()-at)/1000000);
    }
    for(String stage:new String[]{"tool_name","tool_args","payload","event","json","transport"}){
      try{
        switch(stage){
          case "tool_name","tool_args" -> parse(event(delta(0,stage.equals("tool_name")?"a".repeat(65):"read","b".repeat(128001)),null)+stop);
          case "event" -> parse("data: "+"x".repeat(ModelAdapter.Transfer.EVENT));
          case "payload" -> parse(event(new JSONObject().put("content","x".repeat(524289)),null).repeat(2)+stop);
          default -> {
            ModelAdapter.Transfer in=new ModelAdapter.Transfer(new ByteArrayInputStream(new byte[1]),stage.equals("transport"));
            in.bytes=in.sse?ModelAdapter.Transfer.STREAM:ModelAdapter.Transfer.JSON;
            in.read();
          }
        }
        throw new AssertionError(stage);
      }catch(ModelFailure f){check(!f.temporary() && f.code.equals("response_limit") && stage.equals(f.providerCode));}
    }
    JSONObject combined=new JSONObject(), screen=new JSONObject("{caption:'news',radius:8,icons:[1]}");
    JSONObject imported = new JSONObject("{manual:true,thread:'A',taskId:'import-1',base:8,"
        + "requirement:'Import Skill abc · 1',skillImport:{draftRef:'rev:abc'},transfer:{id:'once'}}");
    JSONObject job = DraftExport.stoppedImport(imported, "rev:abc", 8);
    check("A".equals(job.getString("thread")) && "import-1".equals(job.getString("taskId"))
        && "abc".equals(job.getString("revision")) && job.getLong("base")==8
        && !job.has("transfer") && !job.has("skillImport") && !job.has("manual")
        && imported.getString("requirement").equals(job.getJSONObject("checkpoint").getString("goal")));
    check(DraftExport.stoppedImport(imported, "rev:other", 8)==null);
    check(DraftExport.stoppedImport(imported, "rev:abc", 9)==null);
    for (String key : new String[]{"originTaskId","projectId","exportOnly"})
      check(DraftExport.stoppedImport(new JSONObject(imported.toString()).put(key,true),"rev:abc",8)==null);
    check(DraftExport.stoppedImport(imported.put("manual",false),"rev:abc",8)==null);
    DraftExport.collect(combined,screen,new JSONObject("{caption:'old',radius:4}"),null);
    DraftExport.collect(combined,new JSONObject("{surface:'mint',radius:2,ink:'black'}"),
        new JSONObject("{surface:'cream',radius:1,ink:'black'}"),screen);
    check(combined.length()==4 && combined.getInt("dialog_radius")==2 && combined.getInt("radius")==8);
    check(DraftExport.matches("a","a",true,combined,new JSONObject("{caption:'news',radius:8,surface:'mint',dialog_radius:2}")));
    check(!DraftExport.matches("a","a",true,combined,new JSONObject("{caption:'news',radius:8}")));
    String done="data: [DONE]\n\n";
    String arguments=new JSONObject().put("action", new JSONObject().put("op","read").put("path","目录/a").toString()).toString();
    String prefix=": heartbeat\n\ndata: {}\n\n"+event(new JSONObject().put("content",JSONObject.NULL).put("reasoning_content","r"),null);
    String end=event(new JSONObject(),"tool_calls")+"data: {\"choices\":[],\"usage\":{\"completion_tokens\":12}}\n\n"+done;
    check(ModelFailure.service(429,"","8").temporary());
    check(ModelFailure.service(429,"","31").temporary());
    check(ModelFailure.service(429,"","60").retryAfter==60000);
    String date=java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).plusSeconds(60)
        .format(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME);
    long hint=ModelFailure.service(429,"",date).retryAfter;
    check(hint>57000 && hint<=60000);
    check(!ModelFailure.service(429,"","99999999999999999999999").temporary());
    check(!ModelFailure.service(401,"",null).temporary());
    check(new ModelFailure("core_closed").temporary());
    // A role-led opening must not acquire a synthetic user message or tools
    // when the transport translates the developer event into chat format.
    JSONObject opening=new ChatWire().encode(new JSONObject().put("instructions","role")
        .put("input",new JSONArray().put(new JSONObject().put("type","message")
            .put("role","developer").put("content","first meeting")))
        .put("tools",new JSONArray()),"synthetic");
    check(opening.getJSONArray("tools").length()==0);
    JSONArray openingRows=opening.getJSONArray("messages");
    check(openingRows.length()==2);
    for(int i=0;i<openingRows.length();i++)
      check("system".equals(openingRows.getJSONObject(i).getString("role")));

    ChatWire codec=new ChatWire();
    JSONObject core=new JSONObject("{input:[{type:message,role:user,content:'hello'}],tools:[{type:function,name:exec_command,parameters:{type:object}}]}");
    check(codec.encode(core,"synthetic").getJSONArray("tools").length()==1);
    for(int split=0;split<=arguments.length();split++) {
      JSONObject first=delta(0,"exec_command",arguments.substring(0,split)).put("content","Public progress");
      JSONObject rest=delta(0,"",arguments.substring(split));
      JSONObject fragment=rest.getJSONArray("tool_calls").getJSONObject(0);
      fragment.remove("id");fragment.remove("type");fragment.getJSONObject("function").remove("name");
      String wire=prefix+event(first,null)+event(rest,null)+end;
      InputStream tiny=new ByteArrayInputStream(wire.getBytes(StandardCharsets.UTF_8)){
        public synchronized int read(byte[] b,int off,int len){return super.read(b,off,Math.min(1,len));}
      };
      JSONObject value=ModelAdapter.stream(tiny,false,codec.names);
      check(value.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        .getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("arguments").equals(arguments));
      byte[] events=codec.decode(value);
      String visible=new String(events,StandardCharsets.UTF_8);
      check(visible.contains("commentary") && visible.contains("Public progress") && !visible.contains("reasoning_content"));
      ChatWire.validate(events);
    }
    JSONObject original=new JSONObject(core.toString());
    core.getJSONArray("tools").put(new JSONObject("{type:custom,name:apply_patch,description:'raw patch'}"));
    JSONObject declaration=codec.encode(core,"synthetic").getJSONArray("tools").getJSONObject(1).getJSONObject("function");
    check(declaration.getJSONObject("parameters").getJSONObject("properties").has("input"));
    String patch="*** Begin Patch\n*** Add File: greeting\n+你好\n*** End Patch";
    JSONObject patchMsg=delta(0,"apply_patch",new JSONObject().put("input",patch).toString());
    JSONObject response=new JSONObject().put("choices",new JSONArray().put(
        new JSONObject().put("message",patchMsg).put("finish_reason","tool_calls")));
    String encoded=new String(codec.decode(response),StandardCharsets.UTF_8);
    check(encoded.contains("custom_tool_call"));
    JSONObject raw=new JSONObject(encoded.split("\n\n")[1].substring(6)).getJSONObject("item");
    check(raw.getString("input").equals(patch));
    core.getJSONArray("input").put(raw).put(new JSONObject("{type:custom_tool_call_output,call_id:call_1,output:done}"));
    JSONArray rows=codec.encode(core,"synthetic").getJSONArray("messages");
    check(new JSONObject(rows.getJSONObject(1).getJSONArray("tool_calls").getJSONObject(0)
        .getJSONObject("function").getString("arguments")).getString("input").equals(patch));
    check(rows.getJSONObject(2).getString("tool_call_id").equals("call_1"));
    JSONObject attached=new JSONObject().put("input",new JSONArray());
    ChatWire.appendMedia(attached,new JSONArray("[{type:text,text:document},{type:image_url,image_url:{url:'data:image/jpeg;base64,AQ=='}}]"),true);
    JSONArray parts=attached.getJSONArray("input").getJSONObject(0).getJSONArray("content");
    check(parts.getJSONObject(0).getString("type").equals("input_text"));
    check(parts.getJSONObject(1).getString("image_url").endsWith("AQ=="));
    check(!core.toString().contains("AQ=="));
    JSONObject nativeResponse=new JSONObject("{id:r1,status:completed,output:[{type:message,role:assistant,content:[{type:output_text,text:hi}]}]}");
    check(ChatWire.validate(ChatWire.events(nativeResponse.toString().getBytes())).equals("hi"));
    core=original;
    NativeTools project=new NativeTools(false,true,false,null);
    NativeTools limited=new NativeTools(false,false,false,null);
    NativeTools cited=new NativeTools(true,false,false,null);
    cited.documentReply();
    cited.delegation();
    check(cited.definitions.toString().contains("edit_reply"));
    project.delegation();
    check(!project.definitions.toString().contains("edit_reply"));
    JSONObject boundTarget=new JSONObject("{id:book,path:'/a',revision:41}");
    JSONObject boundGrant=new JSONObject().put("version","v7").put("mount","scope");
    check("/a".equals(NativeTools.replyPath(new JSONObject(),boundTarget,boundGrant,"scope")));
    check(NativeTools.replyPath(new JSONObject("{path:'/b'}"),boundTarget,boundGrant,"scope").isEmpty());
    check(NativeTools.replyPath(new JSONObject(),boundTarget,null,"scope").isEmpty());
    check(NativeTools.replyPath(new JSONObject(),boundTarget,boundGrant,"other").isEmpty());
    check(cited.definitions.toString().contains("ref:'reply'"));
    for(int i=0;i<cited.definitions.length();i++){
      JSONObject tool=cited.definitions.getJSONObject(i);
      if(tool.getString("name").equals("task_delegate"))check(!tool.getJSONObject("inputSchema").getJSONArray("required").toString().contains("goal"));
      if(tool.getString("name").equals("attachment_read")){
        check(tool.getJSONObject("inputSchema").getJSONObject("properties").getJSONObject("sha256")
            .getString("description").contains("Omit for ref='reply'"));
        JSONArray required=tool.getJSONObject("inputSchema").getJSONArray("required");
        check(required.length()==1 && "mode".equals(required.getString(0)));
      }
    }
    check(!limited.definitions.toString().contains("ref:'reply'"));
    NativeTools inspect=new NativeTools(true,false,true,null);
    NativeTools full=new NativeTools(true,false,false,new JSONArray("[{name:'demo.echo',help:'Return input'}]"));
    JSONObject resume=new JSONObject("{revises:mine}");
    JSONObject evidence=new JSONObject("{job:mine,status:Completed,reply:prepared,truncated:false,nextGoal:verify}");
    check(!full.offerStep("mine") && !full.receiptCall("mine","task_delegate",resume));
    for(String bad : List.of("{status:Cancelled}","{job:other}","{truncated:true}","{error:missing}","{reply:''}","{nextGoal:''}")){
      JSONObject invalid=new JSONObject(evidence.toString()), stepOverride=new JSONObject(bad);
      for(String key:stepOverride.keySet())invalid.put(key,stepOverride.get(key));
      full.observed("mine",invalid);
      check(!full.offerStep("mine"));
    }
    full.observed("mine",evidence);
    check(!full.receiptCall("mine","task_delegate",resume));
    check(full.offerStep("mine") && full.receiptCall("mine","task_delegate",resume));
    check(!full.receiptCall("other","task_delegate",resume));
    check(!full.receiptCall("mine","task_delegate",new JSONObject("{revises:mine,path:elsewhere}")));
    evidence.remove("nextGoal");
    full.observed("mine",evidence.put("reviewed","snapshot"));
    check(full.offerStep("mine") && !full.receiptCall("mine","task_delegate",resume));
    JSONObject roomFollow=new JSONObject("{revises:mine,reviewed:snapshot,decision:continue}");
    check(full.receiptCall("mine","task_delegate",roomFollow));
    check(!full.receiptCall("mine","task_delegate",roomFollow.put("path","other")));
    roomFollow.remove("path");
    check(!full.receiptCall("mine","task_delegate",roomFollow.put("reviewed","old")));
    check(!full.receiptCall("other","task_delegate",roomFollow));
    full.observed("mine",new JSONObject());
    check(!full.receiptCall("mine","task_delegate",resume));
    // A background receipt may inspect just its own job, even in a writable checkout.
    for (String name : new String[]{"task_status","project_edit","app_operation"}) {
      for (String receiptId : new String[]{"mine","other"}) {
        JSONObject item=new JSONObject().put("type","function_call").put("call_id","receipt")
            .put("name",name).put("arguments",new JSONObject().put("job",receiptId).toString());
        JSONObject envelope=new JSONObject().put("id","test").put("status","completed")
            .put("output",new JSONArray().put(item));
        boolean allowed=name.equals("task_status") && receiptId.equals("mine");
        try {
          full.checked(ChatWire.events(envelope.toString().getBytes()),"mine");
          check(allowed);
        } catch (ModelFailure blocked) { check(!allowed); }
      }
    }
    for(NativeTools scope:new NativeTools[]{limited,inspect,project,full}){
      JSONObject schema=null;
      for(int i=0;i<scope.definitions.length();i++){
        JSONObject tool=scope.definitions.getJSONObject(i);
        if(tool.getString("name").equals("attachment_read"))schema=tool.getJSONObject("inputSchema");
      }
      check(schema!=null && schema.getJSONObject("properties").getJSONObject("ref").getString("type").equals("string"));
      JSONArray required=schema.getJSONArray("required");
      check(required.length()==2 && required.toString().contains("sha256") && required.toString().contains("mode"));
    }
    for(int i=0;i<full.definitions.length();i++){
      JSONObject row=full.definitions.getJSONObject(i);
      if(row.getString("name").equals("vivy_application")) {
        JSONObject fields=row.getJSONObject("inputSchema").getJSONObject("properties");
        for(String field:new String[]{"id","name","revision","find","replace","html"})
          check(fields.getJSONObject(field).getString("type").equals("string"));
        JSONArray required=row.getJSONObject("inputSchema").getJSONArray("required");
        check(required.length()==1 && required.getString(0).equals("action"));
      }
    }
    for(String name:new String[]{"vivy_application","disk_usage","disk_cleanup","workspace_open","workspace_list","workspace_read","workspace_create_android"}) {
      check(full.definitions.toString().contains(name));
      for(NativeTools scope:new NativeTools[]{limited,inspect,project})
        try { scope.action(name,new JSONObject());throw new AssertionError(); }
        catch(ModelFailure denied){check(denied.code.equals("unsupported_tool"));}
    }
    full.planning=true;
    check(full.permits("disk_usage") && !full.permits("disk_cleanup"));
    full.planning=false;
    check(full.action("agent_test",new JSONObject()).getString("op").equals("agent_test"));
    check(full.action("verify_live",new JSONObject("{checks:[],liveChecks:[]}")).getBoolean("run"));
    JSONArray extension = new JSONArray("[{skill:'ui_preview',action:'render'}]");
    for(boolean external:new boolean[]{false,true}) {
      NativeTools scoped=new NativeTools(true,external,false,extension);
      JSONObject preview=new JSONObject("{namespace:'ui_preview',action:'render',args:{component:'demo.Card',files:['Card.kt']}}");
      JSONObject op=scoped.action("skill_call",preview);
      check("skill".equals(op.getString("op")) && "Card.kt".equals(op.getJSONArray("files").getString(0)));
      for(NativeTools other:new NativeTools[]{new NativeTools(true,external,true,extension),new NativeTools(true,external,false,null)}) {
        try { other.action("skill_call",new JSONObject("{namespace:'ui_preview',action:'render',args:{}}")); throw new AssertionError(); }
        catch(ModelFailure denied){check(denied.code.equals("unsupported_tool"));}
      }
    }
    NativeTools standalone=new NativeTools(true,true,false,new JSONArray());
    for (NativeTools scope:new NativeTools[]{full,standalone,limited,inspect,project}) {
      JSONObject context = new JSONObject().put("tools",new JSONArray(scope.definitions.toString()));
      scope.scope(context);
      String notes=context.optString("instructions");
      check(notes.contains("workspace_create_android") == (scope==full || scope==standalone));
      check(notes.contains("project_install") == (scope==standalone));
      check(notes.contains("project_export") == (scope==standalone));
      check(notes.contains("workspace_open") == (scope==full));
    }
    check(standalone.definitions.toString().contains("Automatically store the verified APK"));
    check(!standalone.definitions.toString().contains("Save picker"));
    check("install".equals(standalone.action("project_install",new JSONObject()).getString("action")));
    check("export".equals(standalone.action("project_export",new JSONObject()).getString("action")));
    for(NativeTools scope:new NativeTools[]{limited,inspect,full,project})
      try {scope.action("project_export",new JSONObject());throw new AssertionError();}
      catch(ModelFailure denied){check(denied.code.equals("unsupported_tool"));}
    JSONObject verify=full.action("check_build",new JSONObject("{criterion:visible,checks:[{op:actionable,selector:requirement,criterion:1}]}"));
    check(verify.getBoolean("compileOnly") && verify.getString("op").equals("build"));
    for(NativeTools scope:new NativeTools[]{project,inspect})try {
      scope.action("check_build",new JSONObject());throw new AssertionError();
    } catch(ModelFailure denied){check(denied.code.equals("unsupported_tool"));}
    String receipt="{callId:call1,installed:true,to:321}";
    for(boolean hasOutput:new boolean[]{false,true}) {
      JSONObject res=new JSONObject("{input:[{role:user,content:original},{type:function_call,name:install_update,call_id:call1}]}");
      if(hasOutput)res.getJSONArray("input").put(new JSONObject("{type:function_call_output,call_id:call1,output:interrupted}"));
      NativeTools.installed(res,receipt);
      NativeTools.installed(res,receipt);
      check(res.getJSONArray("input").length()==3 && receipt.equals(res.getJSONArray("input").getJSONObject(2).getString("output")));
    }
    JSONObject fresh=new JSONObject("{input:[]}");
    NativeTools.installed(fresh,receipt);
    check(fresh.getJSONArray("input").length()==0 && fresh.getString("instructions").contains(receipt));
    check(full.checkout && !limited.checkout && !project.checkout && !inspect.checkout);
    NativeTools independent=new NativeTools(true,true,false,null);
    check(independent.checkout && independent.external && !new NativeTools(true,true,true,null).checkout);
    for(NativeTools profile:new NativeTools[]{independent,project,new NativeTools(true,true,true,null)}) {
      JSONObject offered=new JSONObject("{tools:[{type:function,name:exec_command},{type:custom,name:apply_patch},{type:function,name:project_read}]}");
      profile.scope(offered);
      check(offered.getJSONArray("tools").length()==(profile.checkout?3:1));
      check(offered.getJSONArray("tools").toString().contains("project_read"));
      for (String operation : new String[]{"android.catalog","android.run","model.request","device.open"}) {
        boolean permitted=(profile==independent || profile==project) && operation.startsWith("android.");
        try {
          JSONObject invoke=profile.action("app_operation",new JSONObject().put("name",operation));
          check(permitted && invoke.getString("op").equals("invoke"));
        } catch (ModelFailure rejected) { check(!permitted); }
      }
      for(String name:new String[]{"install_update","export_apk","android_shell","write"})
        try { profile.action(name,new JSONObject());throw new AssertionError(); }
        catch(ModelFailure rejected){check(true);}
    }
    check(project.action("project_read",new JSONObject("{path:abc}")).getString("action").equals("read"));
    check(limited.action("android_shell",new JSONObject("{cmd:pwd}")).getString("op").equals("android_shell"));
    check(full.action("demo-echo",new JSONObject("{args:{op:write,text:abc}}")).getJSONArray("actions")
        .getJSONObject(0).getString("op").equals("demo.echo"));
    try { inspect.action("write",new JSONObject()); throw new AssertionError(); }
    catch(ModelFailure rejected){ check(rejected.code.equals("unsupported_tool")); }
    try { project.action("project_read",new JSONObject("{action:edit}")); throw new AssertionError(); }
    catch(JSONException rejected){ check(true); }
    JSONObject offered=new JSONObject("{tools:[{type:function,name:project_read},{type:function,name:exec_command},{type:custom,name:apply_patch}]}");
    project.scope(offered);
    check(offered.getJSONArray("tools").length()==1);
    JSONObject item=new JSONObject("{type:function_call,name:exec_command,arguments:'{}',call_id:id}");
    nativeResponse.put("output",new JSONArray().put(item));
    try { project.checked(ChatWire.events(nativeResponse.toString().getBytes())); throw new AssertionError(); }
    catch(ModelFailure rejected){ check(rejected.code.equals("unsupported_tool")); }
    item.put("name","project_read");
    check(new String(project.checked(ChatWire.events(nativeResponse.toString().getBytes()))).contains("project_read"));
    byte[] plain=ChatWire.events(new JSONObject("{id:r,status:completed,output:[{type:message,role:assistant,content:[{type:output_text,text:answer}]}]}").toString().getBytes());
    check(ChatWire.textOnly(plain));
    check(!ChatWire.textOnly(java.util.Arrays.copyOf(plain,plain.length/2)));
    check(!ChatWire.textOnly(ChatWire.events(nativeResponse.toString().getBytes())));
    check(!ChatWire.textOnly(("data: {type:'response.output_item.added',item:{type:function_call}}\n"+new String(plain)).getBytes()));
    String valid="data: {\"type\":\"response.output_text.delta\",\"delta\":\"ok\"}\n\n";
    try {ChatWire.validate(valid.getBytes());throw new AssertionError();}catch(ModelFailure f){check(f.code.equals("incomplete_stream"));}
    check(ChatWire.validate((valid+"data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n").getBytes()).equals("ok"));
    // Follow-up roles and tool/result pairing belong to Core's input, including
    // after upstream context compaction. The bridge cannot invent prior turns.
    JSONArray history=core.getJSONArray("input");
    history.put(new JSONObject("{type:message,role:assistant,content:'first'}"))
        .put(new JSONObject("{type:message,role:user,content:'follow up'}"));
    JSONArray follow=codec.encode(core,"synthetic").getJSONArray("messages");
    check(follow.length()==3 && follow.getJSONObject(1).getString("role").equals("assistant"));
    check(follow.getJSONObject(2).getString("content").equals("follow up"));
    history.put(new JSONObject("{type:function_call,call_id:a,name:exec_command,arguments:'{}'}"))
        .put(new JSONObject("{type:function_call,call_id:b,name:exec_command,arguments:'{}'}"))
        .put(new JSONObject("{type:function_call_output,call_id:b,output:'second'}"))
        .put(new JSONObject("{type:function_call_output,call_id:a,output:'first'}"));
    JSONArray batch=codec.encode(core,"synthetic").getJSONArray("messages");
    check(batch.length()==6 && batch.getJSONObject(3).getJSONArray("tool_calls").length()==2);
    check(batch.getJSONObject(4).getString("tool_call_id").equals("b") && batch.getJSONObject(4).getString("content").equals("second"));
    check(batch.getJSONObject(5).getString("tool_call_id").equals("a") && batch.getJSONObject(5).getString("content").equals("first"));
    // A visual receipt must not split two outstanding calls or lose the image on a follow-up.
    JSONArray visual=new JSONArray("[{type:input_text,text:frame},{type:input_image,image_url:'data:image/png;base64,AQ==',detail:high}]");
    history.getJSONObject(history.length()-2).put("output",visual);
    history.put(new JSONObject("{type:message,role:user}").put("content",visual));
    JSONArray withImage=codec.encode(core,"synthetic").getJSONArray("messages");
    check(withImage.length()==8 && withImage.getJSONObject(5).getString("tool_call_id").equals("a"));
    check(!withImage.getJSONObject(4).getString("content").contains("base64"));
    for(int index:new int[]{6,7}) {
      JSONObject row=withImage.getJSONObject(index);
      check(row.getString("role").equals("user"));
      JSONObject image=row.getJSONArray("content").getJSONObject(1).getJSONObject("image_url");
      check(image.getString("detail").equals("high") && image.getString("url").endsWith("AQ=="));
    }
    core.put("input",new JSONArray().put(history.getJSONObject(2)));
    check(codec.encode(core,"synthetic").getJSONArray("messages").length()==1);
    NativeTools enabled=new NativeTools(true,false,false,new JSONArray(
        "[{skill:git,action:status,help:read},{skill:web,action:open,help:open},{operation:'model.info',help:info}]"));
    JSONObject selection=new JSONObject("{namespace:git,action:status,args:{}}");
    check(enabled.action("skill_call",selection).getString("op").equals("skill"));
    check(enabled.action("app_operation",new JSONObject("{name:'model.info',args:{}}")).getString("op").equals("invoke"));
    try {full.action("skill_call",new JSONObject("{namespace:git,action:status,args:{}}"));throw new AssertionError();}
    catch(ModelFailure rejected){check(rejected.code.equals("unsupported_tool"));}
    try {enabled.action("skill_call",new JSONObject("{namespace:web,action:open,args:{workspaceEdits:{}}}"));throw new AssertionError();}
    catch(JSONException rejected){check(true);}
    StringBuilder visibleText=new StringBuilder();
    String data=event(new JSONObject("{content:visible,reasoning_content:private}"),null)+event(new JSONObject(),"stop")+done;
    JSONObject withoutUsage=ModelAdapter.stream(new ByteArrayInputStream(data.getBytes()),false,null,visibleText::append);
    check("visible".equals(visibleText.toString()) && withoutUsage.isNull("usage"));
    String masked="data: {type:'response.reasoning_text.delta',delta:hidden}\n\n";
    String completed="data: {type:'response.completed',response:{status:completed,id:abc,usage:{input_tokens:91},output:[{type:message}]}}\n\n";
    visibleText.setLength(0);
    JSONObject responseEvent=ChatWire.receive(new ByteArrayInputStream((masked+valid+completed).getBytes()),visibleText::append);
    check("ok".equals(visibleText.toString()) && responseEvent.getJSONObject("usage").getInt("input_tokens")==91);
    try {ChatWire.receive(new ByteArrayInputStream(valid.getBytes()),null);throw new AssertionError();}
    catch(ModelFailure stopped){check(stopped.code.equals("incomplete_stream"));}
    for (boolean projectMode : new boolean[]{false,true}) {
      NativeTools scopedTools=new NativeTools(true,projectMode,false,new JSONArray("[{skill:notes,action:run,entry:report}]"));
      NativeTools detached=new NativeTools(true,projectMode,false,null);
      check(scopedTools.definitions.toString().equals(detached.definitions.toString()));
      for(NativeTools scope:new NativeTools[]{scopedTools,detached}) {
        JSONObject request=new JSONObject("{instructions:'core',tools:[{type:function,name:skill_call,parameters:{type:object}}],input:[{type:message,role:user,content:question}]}");
        scope.scope(request);
        check(request.getJSONArray("tools").length()==(scope==scopedTools?1:0));
        check(request.getString("instructions").startsWith("core") && request.getJSONArray("input").length()==1);
        JSONObject wireBody=new ChatWire().encode(request,"test");
        check(!wireBody.toString().contains("Quartz marker"));
        check(wireBody.getJSONArray("messages").length()==2);
        try {scope.action("skill_call",new JSONObject("{namespace:notes,action:status,args:{}}")); throw new AssertionError();}
        catch(ModelFailure rejected){check(true);}
      }
    }
    for(boolean granted:new boolean[]{true,false}) for(boolean restricted:new boolean[]{true,false}) {
      for(boolean app:new boolean[]{false,true}) {
        NativeTools direct=new NativeTools(granted,app,restricted,true,new JSONArray(
            "[{skill:web,action:search},{skill:web,action:fetch},{skill:web,action:fill}]"));
        check(direct.permits("skill_call")==!restricted);
        if(!restricted) {
          JSONObject offer=new JSONObject().put("tools", new JSONArray(direct.definitions.toString()));
          direct.scope(offer);
          check(offer.toString().contains("fetch {url}") && !offer.toString().contains("open {url}"));
          for(String op:new String[]{"search","fetch","open","fill"}) {
            boolean allowed=op.equals("search") || op.equals("fetch");
            try {
              JSONObject target=direct.action("skill_call",new JSONObject("{namespace:web,args:{}}").put("action",op));
              check(allowed && target.getString("action").equals(op));
            } catch(ModelFailure rejected) { check(!allowed && rejected.code.equals("unsupported_tool")); }
          }
        }
        NativeTools workflows=new NativeTools(granted,app,restricted,true,new JSONArray(
            "[{skill:skill_creator,action:routine},{skill:skill_creator,action:run_routine},{skill:skill_creator,action:save_routine}]"));
        check(workflows.permits("skill_call")==!restricted);
        if(!restricted) {
          check("routine".equals(workflows.action("skill_call",new JSONObject(
              "{namespace:skill_creator,action:routine,args:{owner:current}}")).getString("action")));
          for(String action:new String[]{"run_routine","save_routine"}) {
            try { workflows.action("skill_call",new JSONObject("{namespace:skill_creator,action:"+action+",args:{}}")); throw new AssertionError(); }
            catch(ModelFailure rejected){check(rejected.code.equals("unsupported_tool"));}
          }
        }
        NativeTools research=new NativeTools(granted,app,restricted,true,new JSONArray(
            "[{skill:web,action:open},{skill:web,action:read},{skill:web,action:click},{skill:git,action:read}]"));
        check(research.permits("skill_call")==!restricted);
        if(!restricted) {
          check("skill".equals(research.action("skill_call",new JSONObject("{namespace:web,action:read,args:{}}")).getString("op")));
          for(String denied:new String[]{"{namespace:web,action:click,args:{}}","{namespace:git,action:read,args:{}}"}) {
            try { research.action("skill_call",new JSONObject(denied)); throw new AssertionError(); }
            catch(ModelFailure rejected){check(rejected.code.equals("unsupported_tool"));}
          }
        }
      }
      NativeTools plannedApp=new NativeTools(granted,true,restricted,true,new JSONArray());
      JSONObject offeredPlan=new JSONObject().put("tools",new JSONArray(plannedApp.definitions.toString()));
      plannedApp.scope(offeredPlan);
      String catalog=offeredPlan.getJSONArray("tools").toString();
      check(!plannedApp.checkout && plannedApp.workspaceRead==(granted && !restricted));
      for(String read:new String[]{"workspace_list","workspace_read"})
        check(plannedApp.permits(read)==plannedApp.workspaceRead && catalog.contains(read)==plannedApp.workspaceRead);
      for(String mutation:new String[]{"vivy_application","workspace_open","workspace_create_android","project_install","project_edit","skill_call"})
        check(!plannedApp.permits(mutation) && !catalog.contains(mutation));
    }
    for(boolean app:new boolean[]{false,true}) {
      for(boolean room:new boolean[]{false,true}) {
        NativeTools parent=new NativeTools(true,app,false,null);
        if(room)parent.detachedWorkspace(true);
        parent.delegation(room);
        JSONObject schema=null;
        for(int index=0;index<parent.definitions.length();index++){
          JSONObject def=parent.definitions.getJSONObject(index);
          if("task_delegate".equals(def.getString("name")))schema=def.getJSONObject("inputSchema");
        }
        check(schema!=null && schema.getJSONObject("properties").has("nextGoal")==room);
        JSONArray mandatory=schema.getJSONArray("required");
        check(schema.getJSONObject("properties").has("mode") && mandatory.length()==2 &&
            Set.of(mandatory.getString(0),mandatory.getString(1)).equals(Set.of("slot","goal")));
        check(parent.permits("task_status"));
        parent.action("task_delegate",new JSONObject("{path:'/local/test',slot:s,goal:inspect}"));
        parent.action("task_delegate",new JSONObject("{path:'',slot:s,goal:inspect,mode:research}"));
      }
      NativeTools reader=new NativeTools(true,app,true,null);
      check(reader.bundledSkillConfig().isEmpty());
      reader.restrictResearch();
      check(reader.bundledSkillConfig().equals("[skills.bundled]\nenabled=false\n"));
      if(app){
        JSONObject search=reader.action("project_search",new JSONObject("{query:first,also:[second]}"));
        check(search.getString("action").equals("search") && search.getJSONArray("also").getString(0).equals("second"));
        JSONObject groupRead=reader.action("project_read",new JSONObject("{path:first,also:[second,third]}"));
        check(groupRead.getString("action").equals("read") && groupRead.getJSONArray("paths").length()==3);
        check(reader.action("project_read",new JSONObject("{path:first,offset:2}")).getInt("offset")==2);
        for(String invalid:List.of("{path:a,also:[]}","{path:a,also:[b],offset:0}",
            "{path:a,also:[1]}","{path:a,also:[a,b,c,d,e,f,g,h]}")){
          try{reader.action("project_read",new JSONObject(invalid));throw new AssertionError();}
          catch(JSONException expected){}
        }
      }
      reader.detachedWorkspace(false);
      reader.delegation();
      check(reader.definitions.length()==3 && !reader.planning && !reader.checkout);
      for(String allowed:new String[]{"list","read","search"})
        check(reader.permits((app?"project_":"")+allowed));
      for(String blocked:new String[]{"task_delegate","task_status","request_user_input","workspace_read",
          "session_history","attachment_read","skill_call","app_operation","project_edit","project_install",
          "install_update","exec_command","write","check_build","schedule","apply_patch"}) {
        item.put("name",blocked);
        try {reader.checked(ChatWire.events(nativeResponse.toString().getBytes()));throw new AssertionError();}
        catch(ModelFailure rejected){check(rejected.code.equals("unsupported_tool"));}
        try {reader.action(blocked,new JSONObject());throw new AssertionError();}
        catch(ModelFailure rejected){check(rejected.code.equals("unsupported_tool"));}
      }
    }
    for (NativeTools plan : new NativeTools[]{full,project,limited,inspect,independent}) {
      String profile=plan.definitions.toString();
      plan.planning=true;
      JSONObject planning=new JSONObject("{tools:[{type:function,name:request_user_input},{type:function,name:core_info},{type:custom,name:apply_patch},{type:function,name:exec_command},{type:function,name:project_edit}]}");
      plan.scope(planning);
      check(!plan.permits("workspace_create_android"));
      if(plan==full)check(planning.optString("instructions").contains("standalone app"));
      if(plan==limited)check(!planning.optString("instructions").contains("standalone app"));
      check(planning.getJSONArray("tools").length()==2 && plan.permits("core_info") && plan.permits("request_user_input"));
      for(String blocked:new String[]{"apply_patch","exec_command","agent_test","verify_live","skill_call","project_edit","write","install_update","workspace_open","app_operation","project_install"}) {
        item.put("name",blocked);
        try {plan.checked(ChatWire.events(nativeResponse.toString().getBytes()));throw new AssertionError();}
        catch(ModelFailure rejected){check(rejected.code.equals("unsupported_tool"));}
        try {plan.action(blocked,new JSONObject());throw new AssertionError();}
        catch(ModelFailure rejected){check(rejected.code.equals("unsupported_tool"));}
      }
      plan.planning=false;
      check(profile.equals(plan.definitions.toString()));
    }
    check(ChatWire.officialEfforts("api.deepseek.com","unknown").length==0);
    check(ChatWire.officialEfforts("api.deepseek.com.example","deepseek-flash")==null);
    check(ChatWire.officialEfforts("api.openai.com","gpt-5.5").length==4);
    JSONObject catalog=new JSONObject("{data:[{id:other,supported_reasoning_levels:[low]},{id:active,supported_reasoning_levels:[{effort:max},max,invalid]}]}");
    check(java.util.Arrays.equals(ChatWire.advertisedEfforts(catalog,"active"),new String[]{"max"}));
    check(ChatWire.advertisedEfforts(catalog,"missing").length==0);
    JSONObject profile=new JSONObject(), otherProfile=new JSONObject();
    check(ChatWire.manualEfforts(profile,"model-a").length==0);
    ChatWire.setManualEfforts(profile,"model-a",new String[]{"high","low","high"});
    ChatWire.setManualEfforts(profile,"model-b",new String[]{"minimal"});
    profile=new JSONObject(profile.toString());
    check(java.util.Arrays.equals(ChatWire.manualEfforts(profile,"model-a"),new String[]{"low","high"}));
    check(java.util.Arrays.equals(ChatWire.manualEfforts(profile,"model-b"),new String[]{"minimal"}));
    check(ChatWire.manualEfforts(profile,"model-c").length==0);
    check(ChatWire.manualEfforts(otherProfile,"model-a").length==0);
    check(ChatWire.declaredEfforts(new JSONObject("{data:[{id:active}]}"),"active")==null);
    check(ChatWire.declaredEfforts(catalog,"missing")==null);
    check(ChatWire.declaredEfforts(new JSONObject("{data:[{id:active,supported_reasoning_efforts:[]}]}"),"active").length==0);
    check(ChatWire.declaredEfforts(new JSONObject("{data:[{id:active,supported_reasoning_levels:[unknown]}]}"),"active").length==0);
    try {ChatWire.setManualEfforts(profile,"model-b",new String[]{"unknown"});throw new AssertionError();}
    catch(IllegalArgumentException expected){check(ChatWire.manualEfforts(profile,"model-b")[0].equals("minimal"));}
    ChatWire.setManualEfforts(profile,"model-b",new String[0]);
    check(ChatWire.manualEfforts(profile,"model-b").length==0);
    check(ChatWire.manualEfforts(profile,"model-a").length==2);
    for(String level:new String[]{"","none","minimal","low","medium","high","xhigh","max"}) {
      JSONObject req=new JSONObject("{tools:[],input:[],reasoning:{effort:medium}}");
      ChatWire.applyEffort(req,level);
      JSONObject sent=new ChatWire().encode(req,"deepseek-flash");
      check(level.isEmpty()?!req.has("reasoning"):level.equals(req.getJSONObject("reasoning").getString("effort")));
      check(level.isEmpty()?!sent.has("reasoning_effort"):level.equals(sent.getString("reasoning_effort")));
      ChatWire.deepSeekThinking(sent);
      if(level.isEmpty())check(!sent.has("thinking"));
      else if(level.equals("none"))check(!sent.has("reasoning_effort") && sent.getJSONObject("thinking").getString("type").equals("disabled"));
      else check(sent.getString("reasoning_effort").equals(level) && sent.getJSONObject("thinking").getString("type").equals("enabled"));
    }
    ChatWire group=new ChatWire();
    JSONObject root=new JSONObject("{tools:[{type:namespace,name:collaboration,tools:[{type:function,name:spawn_agent,parameters:{type:object}}]}],input:[]}");
    JSONObject groupRequest=group.encode(root,"test");
    check(group.names.contains("spawn_agent") && groupRequest.getJSONArray("tools").length()==1);
    JSONObject spawn=new JSONObject("{choices:[{message:{tool_calls:[{id:worker1,type:function,function:{name:spawn_agent,arguments:'{}'}}]},finish_reason:tool_calls}]}");
    String envelope=new String(group.decode(spawn),"UTF-8");
    check(envelope.contains("collaboration") && envelope.contains("\"encrypted_function_args\":[]"));
    root.getJSONArray("input").put(new JSONObject("{type:agent_message,author:delegate,recipient:parent,content:[{type:input_text,text:verified}]}"));
    JSONObject relay=group.encode(root,"test").getJSONArray("messages").getJSONObject(0);
    check(relay.getString("role").equals("user") && relay.getString("content").contains("verified") && relay.getString("content").contains("delegate"));
    root.put("tools",new JSONArray());
    group.encode(root,"test");
    try {group.decode(spawn);throw new AssertionError();}
    catch(ModelFailure rejected){check(rejected.code.equals("unsupported_tool"));}
    System.out.println("Protocol checks: "+checks);
  }
}
