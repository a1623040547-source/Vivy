package app.vivy.android;

import org.json.*;
import java.nio.charset.StandardCharsets;

/** One synthetic, read-only trial. Never dispatch model output to the tool runtime. */
final class RoutingTrial {
  interface TrialTransport {
    byte[] send(JSONObject request,ChatWire wire) throws Exception;
  }
  enum Outcome { WRONG_TOOL, WRONG_RESULT, PASSED }
  record Result(Outcome outcome,int replies,long millis) {}

  private static JSONObject lookup(String kind) throws Exception {
    return new JSONObject().put("type","function").put("name","lookup_"+kind)
        .put("description","Read a saved "+kind+" by its exact name.")
        .put("parameters",new JSONObject("{type:object,properties:{name:{type:string}},required:[name],additionalProperties:false}"));
  }

  static JSONArray outputs(byte[] stream) throws Exception {
    for(String line:new String(stream,StandardCharsets.UTF_8).split("\n")){
      if(!line.startsWith("data:"))continue;
      JSONObject event=new JSONObject(line.substring(5).trim());
      if("response.completed".equals(event.optString("type")))
        return event.getJSONObject("response").getJSONArray("output");
    }
    throw new ModelFailure("incomplete_stream");
  }

  // A completed call with malformed argument text is a scored model error.
  // Keep transport and response-envelope failures outside this boundary.
  static JSONObject arguments(JSONObject call) throws JSONException {
    String text=call.getString("arguments");
    try {
      JSONTokener tokens=new JSONTokener(text);
      Object args=tokens.nextValue();
      return args instanceof JSONObject object && tokens.nextClean()==0 ? object : null;
    } catch(JSONException malformed) {
      return null;
    }
  }

  private static String selected(JSONArray items) throws Exception {
    String id="";
    for(int i=0;i<items.length();i++){
      JSONObject item=items.getJSONObject(i);
      if("reasoning".equals(item.optString("type")))continue;
      if(!id.isEmpty() || !"function_call".equals(item.optString("type")) ||
          !"lookup_routine".equals(item.optString("name")))return "";
      id=item.optString("call_id","");
      if(!id.matches("[a-zA-Z0-9_-]{1,128}"))return "";
      JSONObject args=arguments(item);
      if(args==null || args.length()!=1 || !"contrast".equals(args.opt("name")))return "";
    }
    return id;
  }

  static Result run(TrialTransport exchange) throws Exception {
    ChatWire wire=new ChatWire();
    JSONArray input=new JSONArray().put(new JSONObject().put("role","user").put("type","message")
        .put("content","Look up the saved routine named contrast. Reply with only its code."));
    JSONObject request=new JSONObject().put("input",input)
        .put("tools",new JSONArray().put(lookup("skill")).put(lookup("routine")));
    long start=System.nanoTime();
    byte[] first=exchange.send(request,wire);
    ChatWire.validate(first);
    String id=selected(outputs(first));
    if(id.isEmpty())return new Result(Outcome.WRONG_TOOL,1,(System.nanoTime()-start)/1_000_000);
    input.put(new JSONObject().put("type","function_call").put("name","lookup_routine")
        .put("call_id",id).put("arguments","{\"name\":\"contrast\"}"));
    input.put(new JSONObject().put("type","function_call_output").put("call_id",id)
        .put("output","{\"code\":\"amber-37\"}"));
    byte[] last=exchange.send(request,wire);
    return new Result(exactAnswer(last,"amber-37") ? Outcome.PASSED : Outcome.WRONG_RESULT,
        2,(System.nanoTime()-start)/1_000_000);
  }

  // A reasoning item is not a second answer. Never accept another tool call.
  static boolean exactAnswer(byte[] last,String expected)throws Exception {
    boolean correct=expected.equals(ChatWire.validate(last).trim());
    JSONArray items=outputs(last);
    int messages=0;
    for(int i=0;i<items.length();i++){
      String type=items.getJSONObject(i).getString("type");
      if("message".equals(type))messages++;
      else if(!"reasoning".equals(type))correct=false;
    }
    return correct && messages==1;
  }
}
