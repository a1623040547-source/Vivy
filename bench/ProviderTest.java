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
    String valid="data: {\"type\":\"response.output_text.delta\",\"delta\":\"ok\"}\n\n";
    try {ChatWire.validate(valid.getBytes());throw new AssertionError();}catch(ModelFailure f){check(f.code.equals("incomplete_stream"));}
    check(ChatWire.validate((valid+"data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n").getBytes()).equals("ok"));
    System.out.println("Protocol checks: "+checks);
  }
}
