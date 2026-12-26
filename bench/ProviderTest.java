package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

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
  static void reject(String data,String code) throws Exception {
    try {
      new ModelAdapter.Dialogue().decision(parse(data),"synthetic");
      throw new AssertionError("expected "+code);
    } catch(ModelFailure f){check(f.code.equals(code));}
  }
  public static void main(String[] ignored) throws Exception {
    JSONObject combined=new JSONObject(), screen=new JSONObject("{caption:'news',radius:8,icons:[1]}");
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
    reject(event(new JSONObject().put("content","<tool_call>{}</tool_call>"),"stop")+done,"invalid_decision");
    reject(event(new JSONObject().put("content","<tool_call>{"),"stop")+done,"invalid_decision");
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
    ModelAdapter.Dialogue progress=new ModelAdapter.Dialogue();
    String mixedStream=event(new JSONObject().put("content","Checking ").put("reasoning_content","private-marker"),null)
        +event(delta(0,"android_shell","{\"cmd\":\"pwd\"}").put("content","files."),null)+end;
    JSONObject decision=progress.decision(parse(mixedStream),"synthetic");
    check(progress.commentary.equals("Checking files.") && !decision.toString().contains("private-marker"));
    check(!decision.has("commentary") && decision.getString("cmd").equals("pwd"));
    check(ModelAdapter.Tool.specs(true).length()==ModelAdapter.Tool.specs(false).length());
    for (ModelAdapter.Tool tool: ModelAdapter.Tool.values()) {
      if (tool.op==null) continue;
      JSONObject args=new JSONObject();
      for(String key:tool.fields) args.put(key,(tool==ModelAdapter.Tool.export_apk || tool==ModelAdapter.Tool.install_update) ? new JSONObject("{size:17}") : "example");
      String wire=prefix+event(delta(0,tool.name(),args.toString()),null)+end;
      check(new ModelAdapter.Dialogue().decision(parse(wire),"synthetic").getString("op").equals(tool.op));
      args.put("op","deliver");
      reject(prefix+event(delta(0,tool.name(),args.toString()),null)+end,"invalid_decision");
    }
    JSONObject changed = new JSONObject("{size:17,label:'new'}");
    for (Object bad : new Object[]{null, JSONObject.NULL, "", "new", new JSONObject(),
        new JSONObject("{size:17}"), new JSONObject("{size:'17',label:'new'}"),
        new JSONObject("{size:17,label:' '}"),new JSONObject("{size:17,title:'new'}"),
        new JSONObject("{size:17,label:'new',extra:0}"),new JSONObject("{sourceOnly:true}")})
      check(!DraftExport.matches("r","r",true,changed,bad));
    JSONObject sourceOnly = new JSONObject("{sourceOnly:true}");
    check(!DraftExport.matches("r","r",true,new JSONObject(),sourceOnly));
    check(DraftExport.matches("r","r",false,new JSONObject(),sourceOnly));
    check(!DraftExport.matches("r","new",true,changed,changed));
    check(!DraftExport.matches("","",true,changed,changed));
    for (String op : new String[]{"export_apk","install_update"})
    for (String entry : new String[]{op,"vivy_action"}) {
      for (int attempt=0;attempt<2;attempt++) {
        JSONObject args = new JSONObject().put("expected",attempt==0 ? sourceOnly : changed);
        if (entry.equals("vivy_action")) args.put("op",op);
        String wire=prefix+event(delta(0,entry,args.toString()),null)+end;
        JSONObject operation=new ModelAdapter.Dialogue().decision(parse(wire),"synthetic");
        check(operation.getString("op").equals(op));
        check(DraftExport.matches("r","r",true,changed,operation.opt("expected"))==(attempt==1));
      }
    }
    reject(prefix+event(delta(0,"export_apk","{}"),null)+end,"invalid_decision");
    reject(prefix+event(delta(0,"export_apk","{\"expected\":\"\"}"),null)+end,"invalid_decision");
    check(new ModelAdapter.Dialogue().decision(parse(prefix+event(delta(0,"list_source","{}"),null)+end),"synthetic")
        .getString("op").equals("list"));
    reject(prefix+event(delta(0,"list_source","{\"path\":\"extra\"}"),null)+end,"invalid_decision");
    JSONObject argsForExtension = new JSONObject().put("op","sample.measure").put("value","Mixed");
    JSONObject routed = new ModelAdapter.Dialogue().decision(parse(prefix +
        event(delta(0,"vivy_action",argsForExtension.toString()),null)+end),"synthetic");
    check(routed.getString("op").equals("batch") && routed.getJSONArray("actions").length()==1);
    JSONObject local=routed.getJSONArray("actions").getJSONObject(0);
    check(local.getString("op").equals("sample.measure") && local.getString("value").equals("Mixed"));
    reject(prefix+event(delta(0,"vivy_action","{op:'sample..invalid'}"),null)+end,"invalid_decision");
    ModelAdapter.Dialogue creating=new ModelAdapter.Dialogue();
    creating.decision(parse(prefix+event(delta(0,"write_source",new JSONObject("{path:'note',value:'body'}").toString()),null)+end),"synthetic");
    JSONObject afterWrite=new JSONObject("{messages:[{role:'system',content:'rules'},{role:'user',content:'goal'},{role:'assistant',content:'copy'},{role:'user',content:'receipt'}]}");
    creating.encode(afterWrite,"{evidence:{changedPreviewSettings:{}}}");
    for (ModelAdapter.Tool tool : new ModelAdapter.Tool[]{ModelAdapter.Tool.install_update,ModelAdapter.Tool.export_apk}) {
      JSONObject shape=afterWrite.getJSONArray("tools").getJSONObject(tool.ordinal()).getJSONObject("function")
          .getJSONObject("parameters").getJSONObject("properties").getJSONObject("expected");
      check(shape.getJSONArray("required").getString(0).equals("sourceOnly"));
    }
    ModelAdapter.Dialogue scoped=new ModelAdapter.Dialogue();
    JSONObject edit = new JSONObject("{path:'note',find:'x',replace:'y'}");
    scoped.decision(parse(prefix+event(delta(0,"edit_source",edit.toString()),null)+end),"synthetic");
    JSONObject scopedBody=new JSONObject("{messages:[{role:'system',content:'rules'},{role:'user',content:'goal'},{role:'assistant',content:'copy'},{role:'user',content:'receipt'}]}");
    scoped.encode(scopedBody,"{evidence:{changedPreviewSettings:{caption:'never-prefill',height:42,active:true}}}");
    JSONObject expectedShape=scopedBody.getJSONArray("tools").getJSONObject(ModelAdapter.Tool.export_apk.ordinal())
        .getJSONObject("function").getJSONObject("parameters").getJSONObject("properties").getJSONObject("expected");
    check(!expectedShape.toString().contains("never-prefill") && !expectedShape.toString().contains("42"));
    check(!expectedShape.getBoolean("additionalProperties") && expectedShape.getJSONArray("required").length()==3);
    JSONObject keys=expectedShape.getJSONObject("properties");
    check(keys.getJSONObject("caption").getString("type").equals("string"));
    check(keys.getJSONObject("height").getString("type").equals("number"));
    check(keys.getJSONObject("active").getString("type").equals("boolean"));
    JSONObject follow = new JSONObject("{messages:[{role:'system',content:'rules'},{role:'user',content:'goal'},{role:'assistant',content:'copy'},{role:'user',content:'receipt'}]}");
    scoped.encode(follow,new JSONObject().put("draftReview",new JSONObject().put("status","draft only")).toString());
    JSONArray draftRows=follow.getJSONArray("messages");
    check(draftRows.getJSONObject(draftRows.length()-1).getString("content").contains("draft only"));
    check(draftRows.getJSONObject(draftRows.length()-2).getString("role").equals("tool"));
    check(draftRows.getJSONObject(1).getString("content").equals("goal"));
    // Raw local Qwen fixtures from the isolated Android runs, never dispatched.
    ModelAdapter.Dialogue multi=new ModelAdapter.Dialogue();
    for (String sample:new String[]{"mixed","search"}) {
      String wire=java.nio.file.Files.readString(java.nio.file.Path.of("bench/direct/wire/"+sample+".json"));
      try {
        JSONObject request=multi.decision(parse(wire),"synthetic");
        check(sample.equals("search") && request.getString("op").equals("search"));
      } catch (ModelFailure error) {
        check(sample.equals("mixed") && error.code.equals("unsupported_tool"));
      }
    }
    ModelAdapter.Dialogue pages = new ModelAdapter.Dialogue();
    JSONObject page=delta(0,"read_source","{\"path\":\"file\",\"start\":22,\"end\":26}");
    JSONObject range=pages.decision(parse(prefix+event(page,null)+end),"synthetic");
    check(range.getInt("start")==22 && range.getInt("end")==26);
    reject(prefix+event(delta(0,"read_source","{\"path\":\"file\",\"start\":3,\"end\":2}"),null)+end,"invalid_decision");
    reject(prefix+event(delta(0,"read_source","{\"path\":\"file\",\"start\":\"3\"}"),null)+end,"invalid_decision");
    JSONObject reads=delta(0,"search_source","{\"pattern\":\"one\"}");
    reads.getJSONArray("tool_calls").put(delta(1,"read_source","{\"path\":").getJSONArray("tool_calls").getJSONObject(0).put("id","call_2"));
    JSONObject continuation=delta(1,"","\"b\"}");
    continuation.getJSONArray("tool_calls").getJSONObject(0).put("id","call_2");
    String batchWire=prefix+event(reads,null)+event(continuation,null)+end;
    ModelAdapter.Dialogue grouped=new ModelAdapter.Dialogue();
    check(grouped.decision(parse(batchWire),"synthetic").getJSONArray("actions").length()==2);
    JSONObject messages=new JSONObject("{messages:[{role:'system',content:'rules'},{role:'user',content:'query'},{role:'assistant',content:'copy'},{role:'user',content:'obs'}]}");
    grouped.encode(messages,"{result:['first','second']}");
    JSONArray output=messages.getJSONArray("messages");
    check(output.length()==5 && output.getJSONObject(3).getString("tool_call_id").equals("call_1")
        && output.getJSONObject(4).getString("tool_call_id").equals("call_2")
        && output.getJSONObject(4).getString("content").equals("second"));
    reads.getJSONArray("tool_calls").getJSONObject(1).put("id","call_1");
    reject(prefix+event(reads,null)+end,"invalid_decision");
    String flat = new JSONObject().put("op","read").put("path","目录/a").toString();
    String typed = prefix+event(delta(0,"vivy_action",flat),null)+end;
    JSONObject read = new ModelAdapter.Dialogue().decision(
        ModelAdapter.stream(new ByteArrayInputStream(typed.getBytes(StandardCharsets.UTF_8)),false),"synthetic");
    check(read.getString("op").equals("read") && read.getString("path").equals("目录/a"));
    ModelAdapter.Dialogue single = new ModelAdapter.Dialogue();
    JSONObject initial = new JSONObject();
    ModelAdapter.encode("openai","o1-mini",initial,"original task");
    single.encode(initial,"");
    single.decision(parse(typed),"synthetic");
    JSONObject next = new JSONObject();
    ModelAdapter.encode("openai","o1-mini",next,"worker copy");
    single.encode(next,"checked");
    JSONArray sentSingle = next.getJSONArray("messages");
    check(sentSingle.length()==3 && sentSingle.getJSONObject(0).getString("content").equals("original task")
        && sentSingle.getJSONObject(1).has("tool_calls")
        && sentSingle.getJSONObject(2).getString("content").equals("checked"));
    // Past conversation rows are not worker calls. Preserve them when a
    // structured function/result pair replaces its worker representation.
    ModelAdapter.Dialogue history = new ModelAdapter.Dialogue();
    JSONArray rows = new JSONArray();
    for (String role : new String[]{"system","user","user","assistant","user"})
      rows.put(new JSONObject().put("role",role).put("content","turn"+rows.length()));
    JSONObject firstBody = new JSONObject().put("messages",rows);
    history.encode(firstBody,"");
    history.decision(ModelAdapter.stream(new ByteArrayInputStream(typed.getBytes(StandardCharsets.UTF_8)),false),"synthetic");
    JSONObject secondBody = new JSONObject().put("messages",rows
      .put(new JSONObject().put("role","assistant").put("content","worker copy"))
      .put(new JSONObject().put("role","user").put("content","current")));
    history.encode(secondBody,"ok");
    JSONArray encoded = secondBody.getJSONArray("messages");
    check(encoded.length()==7 && encoded.getJSONObject(3).getString("content").equals("turn3")
      && encoded.getJSONObject(4).getString("content").equals("turn4"));
    check(encoded.getJSONObject(5).has("tool_calls") && "tool".equals(encoded.getJSONObject(6).getString("role"))
      && !encoded.toString().contains("worker copy"));
    JSONObject parallel=delta(0,"edit_source","{}");
    parallel.getJSONArray("tool_calls").put(delta(1,"export_apk","{}").getJSONArray("tool_calls").get(0));
    parallel.getJSONArray("tool_calls").getJSONObject(0).put("id","edit2");
    parallel.getJSONArray("tool_calls").getJSONObject(1).put("id","export3");
    try {
      history.decision(parse(prefix+event(parallel,null)+end),"synthetic");
      throw new AssertionError("Parallel calls were dispatched");
    } catch (ModelFailure rejected) {
      check(rejected.code.equals("unsupported_tool"));
      JSONArray retry=(JSONArray)rejected.corrected(rows,true);
      check(retry.getJSONObject(0).getString("content").contains("unsupported_tool"));
      check(!retry.toString().contains("JSON object") && rows.getJSONObject(0).getString("content").equals("turn0"));
      JSONObject retryBody=new JSONObject().put("messages",retry);
      history.encode(retryBody,"ok");
      JSONArray sent=retryBody.getJSONArray("messages");
      check(sent.length()==10 && sent.getJSONObject(6).getString("role").equals("tool"));
      for (int i=8;i<10;i++) {
        JSONObject receipt=sent.getJSONObject(i);
        check(receipt.getString("tool_call_id").equals(i==8?"edit2":"export3"));
        check(!new JSONObject(receipt.getString("content")).getBoolean("executed"));
      }
      check(!history.retryAllowed());
      JSONObject solo=delta(0,"edit_source",edit.toString());
      solo.getJSONArray("tool_calls").getJSONObject(0).put("id","solo");
      check(history.decision(parse(prefix+event(solo,null)+end),"synthetic").getString("op").equals("patch"));
      check(sent.getJSONObject(4).getString("content").equals("turn4") && !sent.toString().contains("current"));
      check(rejected.corrected(rows,false).toString().contains("JSON object"));
    }
    ModelAdapter.Dialogue mixedEdits=new ModelAdapter.Dialogue();
    JSONObject editsWire=delta(0,"edit_source",edit.toString());
    JSONArray groupCalls=editsWire.getJSONArray("tool_calls");
    groupCalls.put(delta(1,"write_source","{\"path\":\"b\",\"value\":\"next\"}").getJSONArray("tool_calls").getJSONObject(0).put("id","b"));
    JSONArray edits=mixedEdits.decision(parse(prefix+event(editsWire,null)+end),"synthetic").getJSONArray("actions");
    check(edits.length()==2 && edits.getJSONObject(0).getString("op").equals("patch") && edits.getJSONObject(1).getString("op").equals("write"));
    JSONObject patch=delta(0,"apply_patch","{\"input\":\"patch text\"}");
    check(new ModelAdapter.Dialogue().decision(parse(prefix+event(patch,null)+end),"synthetic").getString("input").equals("patch text"));
    JSONObject shellInput=delta(0,"android_shell",new JSONObject().put("cmd","wc -l").put("stdin_path","android/app/Main.java").toString());
    check(new ModelAdapter.Dialogue().decision(parse(prefix+event(shellInput,null)+end),"synthetic").getString("stdin_path").endsWith("Main.java"));
    reject(prefix+event(delta(0,"android_shell","{cmd:'cat',stdin_path:5}"),null)+end,"invalid_decision");
    ModelAdapter.Dialogue serial=new ModelAdapter.Dialogue();
    JSONObject initialRows=new JSONObject("{messages:[{role:'system',content:'rules'},{role:'user',content:'goal'}]}");
    serial.encode(initialRows,"");
    for (int attempt=0;attempt<2;attempt++) {
      JSONObject writes=delta(0,"edit_source",edit.toString());
      JSONArray calls=writes.getJSONArray("tool_calls");
      calls.getJSONObject(0).put("id","a"+attempt);
      calls.put(delta(1,"install_update","{}").getJSONArray("tool_calls").getJSONObject(0).put("id","b"+attempt));
      try {
        serial.decision(parse(prefix+event(writes,null)+end),"synthetic");
        throw new AssertionError("Unverified install escaped");
      } catch (ModelFailure e) {
        check(e.code.equals("unsupported_tool") && serial.retryAllowed()==(attempt==0));
        if (attempt==0) {
          JSONObject retry=new JSONObject("{messages:[{role:'system',content:'rules'},{role:'user',content:'goal'}]}");
          serial.encode(retry,"");
          JSONArray payload=retry.getJSONArray("messages");
          check(payload.length()==5 && payload.getJSONObject(1).getString("content").equals("goal"));
          for (int i=3;i<5;i++) {
            JSONObject receipt=new JSONObject(payload.getJSONObject(i).getString("content"));
            check(!receipt.getBoolean("executed") && receipt.getString("instruction").contains("alone"));
          }
        }
      }
    }
    for(int cut=0;cut<=arguments.length();cut++){
      ModelAdapter.Dialogue d=new ModelAdapter.Dialogue();
      String wire=prefix+event(delta(0,"vivy_",arguments.substring(0,cut)),null)
        +event(delta(0,"action",arguments.substring(cut)).put("reasoning_content","2"),null)+end;
      InputStream one=new ByteArrayInputStream(wire.getBytes(StandardCharsets.UTF_8)) {
        public synchronized int read(byte[] b,int o,int n){return super.read(b,o,Math.min(1,n));}
      };
      JSONObject response=ModelAdapter.stream(one,false);
      check(response.getJSONObject("usage").getInt("completion_tokens")==12);
      JSONObject action=d.decision(response,"synthetic");
      check(action.getString("path").equals("目录/a") && !action.has("reasoning_content"));
      JSONObject body=new JSONObject();
      ModelAdapter.encode("deepseek","model",body,"inspect");
      d.encode(body,"checked");
      JSONArray m=body.getJSONArray("messages");
      check(m.getJSONObject(0).getString("reasoning_content").equals("r2"));
      check(m.getJSONObject(1).getString("tool_call_id").equals("call_1"));
      check(m.getJSONObject(1).getString("content").equals("checked"));
    }
    reject(prefix+event(new JSONObject(),"stop")+done,"reasoning_only");
    reject(event(new JSONObject(),"stop")+done,"empty");
    reject(prefix+event(delta(0,"vivy_action",arguments),"length")+done,"truncated");
    reject(prefix+event(new JSONObject(),"content_filter")+done,"refusal");
    reject(prefix+event(delta(1,"vivy_action",arguments),null)+end,"unsupported_tool");
    reject(prefix+event(delta(0,"shell",arguments),null)+end,"unsupported_tool");
    reject(prefix+event(delta(0,"vivy_action",arguments),null),"incomplete_stream");
    reject(prefix+event(delta(0,"vivy_action",arguments),null)+done,"incomplete_stream");
    reject(prefix+event(delta(0,"vivy_action","{"),null)+end,"invalid_decision");
    JSONObject msg=delta(0,"vivy_action",arguments).put("content",JSONObject.NULL);
    String regular=new JSONObject().put("choices",new JSONArray().put(new JSONObject()
        .put("finish_reason","tool_calls").put("message",msg))).toString();
    check(new ModelAdapter.Dialogue().decision(parse(regular),"synthetic").getString("op").equals("read"));
    JSONObject answer=new ModelAdapter.Dialogue().decision(parse(prefix+event(new JSONObject().put("content","回答"),"stop")+done),"synthetic");
    check(answer.getString("text").equals("回答"));
    System.out.println("Protocol assertions: "+checks);
  }
}
