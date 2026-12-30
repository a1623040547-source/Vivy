package app.vivy.android;

import java.io.*;
import java.util.*;
import org.json.*;

// The thread, instructions, tool definitions and call history belong to Core.
// This codec never creates a tool call or evaluates a proposed operation.
final class ChatWire {
  private static ModelFailure responseError(JSONObject event,boolean plan) {
    JSONObject response=event.optJSONObject("response");
    JSONObject error=response==null?event.optJSONObject("error"):response.optJSONObject("error");
    String code=(error==null?event:error).optString("code");
    if (!plan && code.startsWith("subscription_sharing_")) return new ModelFailure("protocol");
    return new ModelFailure(switch(code) {
      case "subscription_sharing_usage_limit_exceeded" -> "plan_limit";
      case "subscription_sharing_usage_unavailable" -> "unavailable";
      case "subscription_sharing_user_not_eligible" -> "plan_unavailable";
      case "server_error","overloaded" -> "unavailable";
      case "rate_limit_exceeded" -> "rate_limit";
      case "insufficient_quota" -> "quota";
      case "authentication_error","invalid_api_key" -> "auth";
      default -> "protocol";
    });
  }
  // Attachment bytes belong to one approved HTTPS exchange, never the rollout.
  static void appendMedia(JSONObject request,Object content,boolean responses) throws JSONException {
    JSONArray rows=request.getJSONArray(responses?"input":"messages");
    if(!responses) { rows.put(message("user",content)); return; }
    JSONArray parts=new JSONArray();
    if(content instanceof String text) parts.put(new JSONObject().put("type","input_text").put("text",text));
    else {
      JSONArray blocks=(JSONArray)content;
      for(int i=0;i<blocks.length();i++) {
        JSONObject block=blocks.getJSONObject(i);
        if(block.has("image_url")) parts.put(new JSONObject().put("type","input_image")
            .put("image_url",block.getJSONObject("image_url").getString("url")));
        else if(!block.getString("text").isEmpty())
          parts.put(new JSONObject().put("type","input_text").put("text",block.getString("text")));
      }
    }
    rows.put(message("user",parts).put("type","message"));
  }

  private static ModelFailure incomplete(JSONObject response) {
    JSONObject details = response.optJSONObject("incomplete_details");
    String reason = details == null ? "" : details.optString("reason");
    return new ModelFailure(switch (reason) {
      case "max_output_tokens" -> "truncated";
      case "content_filter" -> "refusal";
      default -> "incomplete_stream";
    });
  }

  // The UI can see public text as it arrives. Calls are committed to Core
  // only after the provider completes and the session scope has been checked.
  static JSONObject receive(InputStream input,java.util.function.Consumer<String> progress) throws Exception {
    return receive(input,progress,false);
  }

  static JSONObject receive(InputStream input,java.util.function.Consumer<String> progress,boolean plan) throws Exception {
    ModelAdapter.Transfer meter=input instanceof ModelAdapter.Transfer t?t:new ModelAdapter.Transfer(input,true);
    BufferedReader reader=new BufferedReader(new InputStreamReader(meter,
        java.nio.charset.StandardCharsets.UTF_8.newDecoder()));
    JSONArray output=new JSONArray();
    StringBuilder data=new StringBuilder();
    while(true) {
      String line=reader.readLine();
      if(line!=null && !line.isEmpty()) {
        if(data.length()+line.length()>ModelAdapter.Transfer.EVENT)throw ModelAdapter.limit("event");
        if(line.startsWith("data:")) data.append(line.substring(5)).append('\n');
        continue;
      }
      if(data.length()>0) {
        String raw=data.toString().trim();
        data.setLength(0);
        if(raw.equals("[DONE]"))break;
        if(raw.isEmpty())continue;
        JSONObject event;
        try {event=new JSONObject(raw);}
        catch(JSONException broken) {
          if(line==null)throw new ModelFailure("incomplete_stream");
          throw broken;
        }
        switch(event.optString("type")) {
          case "response.output_text.delta" -> { meter.retain(event.getString("delta").length()); if(progress!=null) progress.accept(event.getString("delta")); }
          case "response.output_item.done" -> { meter.retain(raw.length()); output.put(event.getJSONObject("item")); }
          case "response.completed" -> {
            JSONObject result=event.getJSONObject("response");
            if(!"completed".equals(result.optString("status")))throw incomplete(result);
            if(result.optJSONArray("output")==null || result.getJSONArray("output").length()==0)
              result.put("output",output);
            if(result.getJSONArray("output").length()==0)throw new ModelFailure("empty");
            return result;
          }
          case "response.incomplete" -> throw incomplete(event.getJSONObject("response"));
          case "response.failed","error" -> throw responseError(event,plan);
        }
      }
      if(line==null)break;
    }
    throw new ModelFailure("incomplete_stream");
  }

  static byte[] events(byte[] raw) throws Exception {
    String value=new String(raw,"UTF-8").trim();
    if(!value.startsWith("{"))return raw;
    JSONObject response=new JSONObject(value);
    if(!"completed".equals(response.optString("status")))throw incomplete(response);
    JSONArray output=response.getJSONArray("output");
    StringBuilder s=new StringBuilder(event("response.created",new JSONObject()
        .put("response",new JSONObject().put("id",response.getString("id")))));
    for(int i=0;i<output.length();i++)s.append(event("response.output_item.done",
        new JSONObject().put("output_index",i).put("item",output.get(i))));
    return s.append(event("response.completed",new JSONObject().put("response",response))).toString().getBytes("UTF-8");
  }

  static String validate(byte[] stream) throws Exception {
    StringBuilder text=new StringBuilder(), items=new StringBuilder();
    for(String line:new String(stream,"UTF-8").split("\n")) {
      if(!line.startsWith("data:"))continue;
      String payload=line.substring(5).trim();
      if(payload.equals("[DONE]"))break;
      JSONObject event=new JSONObject(payload);
      switch(event.optString("type")) {
        case "response.output_text.delta" -> text.append(event.getString("delta"));
        case "response.output_text.done" -> { if(text.length()==0)text.append(event.optString("text")); }
        case "response.output_item.done" -> {
          JSONObject item=event.getJSONObject("item");
          if("message".equals(item.optString("type")))items.append(text(item.get("content")));
        }
        case "response.completed" -> {
          if(!"completed".equals(event.getJSONObject("response").optString("status")))throw new ModelFailure("incomplete_stream");
          return text.length()==0 ? items.toString() : text.toString();
        }
        case "response.incomplete" -> throw incomplete(event.getJSONObject("response"));
          case "response.failed","error" -> throw responseError(event,false);
      }
    }
    throw new ModelFailure("incomplete_stream");
  }

  // A failed socket write may already have delivered some events. Reuse
  // only a complete text-only answer, never a possible tool invocation.
  static boolean textOnly(byte[] stream) {
    try {
      boolean message=false;
      for(String line:new String(stream,"UTF-8").split("\n")) {
        if(!line.startsWith("data:"))continue;
        String body=line.substring(5).trim();
        if(body.equals("[DONE]"))break;
        JSONObject event=new JSONObject(body);
        String type=event.getString("type");
        if(type.equals("response.output_item.done") || type.equals("response.output_item.added")) {
          if(!"message".equals(event.getJSONObject("item").getString("type")))return false;
        } else if(type.equals("response.completed")) {
          JSONArray output=event.getJSONObject("response").getJSONArray("output");
          if(output.length()!=1 || !"message".equals(output.getJSONObject(0).getString("type")))return false;
          message=true;
        } else if(!type.matches("response[.](created|in_progress|content_part[.](added|done)|output_text[.](delta|done))"))return false;
      }
      return message && !validate(stream).isBlank();
    } catch(Exception malformed){return false;}
  }

  final Set<String> names=new HashSet<>();
  private final Set<String> collaboration=new HashSet<>();
  private final Set<String> custom=new HashSet<>();
  interface Continuation {
    String read(String key) throws Exception;
    void write(String key,String value) throws Exception;
  }
  Continuation state;
  private final Map<String,String> cache=new HashMap<>();
  private final Map<String,Integer> occurrences=new HashMap<>();
  private String key(JSONObject msg) throws Exception {
    JSONArray calls=msg.optJSONArray("tool_calls");
    String identity=calls==null ? "message:"+msg.optString("content","")
        : "call:"+calls.getJSONObject(0).getString("id");
    String id=UUID.nameUUIDFromBytes(identity.getBytes("UTF-8")).toString();
    return id+"-"+occurrences.merge(id,1,Integer::sum);
  }
  private void restore(JSONObject msg) throws Exception {
    String k=key(msg), value=cache.get(k);
    if(value==null && state!=null)value=state.read(k);
    if(value!=null) {
      cache.put(k,value);
      msg.put("reasoning_content",value);
    }
  }

  static void identity(JSONObject source,String host,String model) throws JSONException {
    String instructions=source.optString("instructions","");
    String intro="You are Codex, a coding agent based on GPT-5.";
    if(instructions.startsWith(intro)) instructions=instructions.substring(intro.length()).trim();
    source.put("instructions","Runtime metadata: Codex is the agent harness. Configured provider host: "
        +host+"; configured model ID: "+model+". Upstream model identity is not independently verified.\n"+instructions);
  }

  static void applyEffort(JSONObject request,String level) throws JSONException {
    JSONObject reasoning=request.optJSONObject("reasoning");
    if(reasoning!=null) {
      reasoning.remove("effort");
      if(reasoning.length()==0)request.remove("reasoning");
    }
    if(!level.isEmpty())request.put("reasoning",(reasoning==null?new JSONObject():reasoning).put("effort",level));
  }

  static void deepSeekThinking(JSONObject body) throws JSONException {
    if(!body.has("reasoning_effort"))return;
    boolean off="none".equals(body.optString("reasoning_effort"));
    if(off)body.remove("reasoning_effort");
    body.put("thinking",new JSONObject().put("type",off?"disabled":"enabled"));
  }

  static final class EffortOptions {
    final String[] levels;
    final boolean fallback;
    EffortOptions(String[] levels,boolean fallback) {
      this.levels=levels;
      this.fallback=fallback;
    }
    void require(String effort) throws ModelFailure {
      if(!Arrays.asList(levels).contains(effort))throw new ModelFailure("effort_unavailable");
    }
  }

  // Shared only by transports of one host. No credentials or requests in the cache.
  static final class EffortCatalog {
    private static final long TTL=java.util.concurrent.TimeUnit.MINUTES.toNanos(5);
    private final Map<String,Entry> entries=new java.util.concurrent.ConcurrentHashMap<>();
    private static final class Entry {
      EffortOptions options;
      long fetched;
      final Map<String,Long> rejected=new HashMap<>();
    }

    // Worker threads only. A menu refresh and a cold send can share the same fetch.
    EffortOptions get(String profile,boolean refresh,java.util.concurrent.Callable<EffortOptions> load) throws Exception {
      long entered=System.nanoTime();
      Entry e=entries.computeIfAbsent(profile,k->new Entry());
      synchronized(e){
        long age=entered-e.fetched;
        if(e.options==null || age>=TTL || (refresh && age>0)){
          e.options=null;
          e.options=load.call();
          e.fetched=System.nanoTime();
        }
        if(e.rejected.isEmpty())return e.options;
        long now=System.nanoTime();
        e.rejected.values().removeIf(time->now-time>=TTL);
        List<String> levels=new ArrayList<>(Arrays.asList(e.options.levels));
        levels.removeAll(e.rejected.keySet());
        return new EffortOptions(levels.toArray(new String[0]),e.options.fallback);
      }
    }

    void reject(String profile,String level){
      Entry e=entries.computeIfAbsent(profile,k->new Entry());
      synchronized(e){
        e.options=null;
        e.rejected.put(level,System.nanoTime());
      }
    }
  }

  static String[] officialEfforts(String host,String model) {
    if("api.deepseek.com".equalsIgnoreCase(host)) {
      if(model.matches("deepseek-(flash|v4-pro)"))return new String[]{"none","low","high","max"};
      return new String[0];
    }
    if("api.openai.com".equalsIgnoreCase(host)) {
      if(model.matches("gpt-5\\.[245]"))return new String[]{"low","medium","high","xhigh"};
      if(model.matches("o3|o4-mini|gpt-5|gpt-5\\.1"))return new String[]{"low","medium","high"};
    }
    return null;
  }

  // OpenAI-compatible wire values, not a claim that a particular model accepts them.
  static final List<String> MANUAL_EFFORTS=Collections.unmodifiableList(Arrays.asList(
      "none","minimal","low","medium","high","xhigh","max"));

  static String[] manualEfforts(JSONObject cfg,String id) {
    JSONObject map=cfg.optJSONObject("manualEfforts");
    JSONArray saved=map==null?null:map.optJSONArray(id);
    Set<String> present=new HashSet<>();
    for(int i=0;saved!=null && i<saved.length();i++)present.add(saved.optString(i));
    List<String> ordered=new ArrayList<>(MANUAL_EFFORTS);
    ordered.retainAll(present);
    return ordered.toArray(new String[0]);
  }

  static void setManualEfforts(JSONObject cfg,String id,String[] levels) throws JSONException {
    if(id.isEmpty())throw new IllegalArgumentException("Missing model");
    JSONObject map=cfg.optJSONObject("manualEfforts");
    if(map==null)map=new JSONObject();
    Set<String> values=new LinkedHashSet<>(Arrays.asList(levels));
    if(!MANUAL_EFFORTS.containsAll(values))throw new IllegalArgumentException("Unknown effort");
    if(values.isEmpty())map.remove(id);
    else map.put(id,new JSONArray(values));
    if(map.length()==0)cfg.remove("manualEfforts");
    else cfg.put("manualEfforts",map);
  }

  // null = not declared. A present but empty list must NOT enable manual fallback.
  static String[] declaredEfforts(JSONObject catalogue,String id) {
    JSONArray rows=catalogue.optJSONArray("data");
    for(int i=0;rows!=null && i<rows.length();i++) {
      JSONObject row=rows.optJSONObject(i);
      if(row==null || !id.equals(row.optString("id")))continue;
      JSONArray levels=row.optJSONArray("supported_reasoning_levels");
      if(levels==null)levels=row.optJSONArray("supported_reasoning_efforts");
      if(levels==null)return null;
      Set<String> result=new LinkedHashSet<>();
      for(int j=0;j<levels.length();j++) {
        JSONObject option=levels.optJSONObject(j);
        String level=option==null?levels.optString(j):option.optString("effort");
        if(level.matches("none|minimal|low|medium|high|xhigh|max|ultra|persistent"))result.add(level);
      }
      return result.toArray(new String[0]);
    }
    return null;
  }

  static String[] advertisedEfforts(JSONObject catalogue,String id) {
    String[] levels=declaredEfforts(catalogue,id);
    return levels==null?new String[0]:levels;
  }

  JSONObject encode(JSONObject source,String model) throws Exception {
    JSONArray history=source.getJSONArray("input"), messages=new JSONArray(), tools=new JSONArray();
    String instructions=source.optString("instructions","");
    if (!instructions.isEmpty()) messages.put(message("system",instructions));
    names.clear(); custom.clear(); collaboration.clear();
    JSONArray specs=new JSONArray(), offered=source.getJSONArray("tools");
    for(int i=0;i<offered.length();i++) {
      JSONObject spec=offered.getJSONObject(i);
      if("namespace".equals(spec.optString("type")) && "collaboration".equals(spec.optString("name"))) {
        JSONArray members=spec.getJSONArray("tools");
        for(int j=0;j<members.length();j++) {
          JSONObject member=members.getJSONObject(j);
          collaboration.add(member.getString("name"));
          specs.put(member);
        }
      } else specs.put(spec);
    }
    for(int i=0;i<specs.length();i++) {
      JSONObject spec=specs.getJSONObject(i);
      boolean raw="custom".equals(spec.optString("type"));
      if(!raw && !"function".equals(spec.optString("type")))continue;
      String name=spec.getString("name");
      if(!names.add(name))throw new ModelFailure("unsupported_tool");
      if(raw)custom.add(name);
      JSONObject fn=new JSONObject().put("name",name).put("description",spec.optString("description"))
           .put("parameters",raw ? new JSONObject("{type:object,properties:{input:{type:string}},required:[input],additionalProperties:false}")
              : spec.getJSONObject("parameters"));
      if(raw)fn.put("description",fn.getString("description")+" Supply the raw tool input in input. "+spec.opt("format"));
      tools.put(new JSONObject().put("type","function").put("function",fn));
    }
    occurrences.clear();
    JSONObject pending=null;
    ChatHistory converted=new ChatHistory(messages);
    for(int i=0;i<history.length();i++) {
      JSONObject row=history.getJSONObject(i);
      if(!ChatHistory.output(row.getString("type")) && !"reasoning".equals(row.optString("type")))converted.flush();
      switch(row.getString("type")) {
        case "agent_message" -> {
          pending=null;
          JSONObject note=new JSONObject().put("author",row.getString("author"))
              .put("recipient",row.getString("recipient")).put("text",text(row.get("content")));
          messages.put(message("user","Codex agent message (delegation or result, not a new user request): "+note));
        }
        case "message" -> {
          pending=null;
          String role=row.getString("role");
          JSONObject m=message(role.equals("developer")?"system":role,
              role.equals("user")?ChatHistory.user(row.get("content")):text(row.get("content")));
          messages.put(m);
          if(role.equals("assistant") && i+1<history.length()
              && history.getJSONObject(i+1).optString("type").matches("function_call|custom_tool_call")
              && !"final_answer".equals(row.optString("phase"))) pending=m.put("tool_calls",new JSONArray());
        }
        case "function_call","custom_tool_call" -> {
          String id=row.getString("call_id");
          if(pending==null) {
            pending=message("assistant",JSONObject.NULL).put("tool_calls",new JSONArray());
            messages.put(pending);
          }
          JSONObject fn=new JSONObject().put("name",row.getString("name")).put("arguments",
              row.has("input") ? new JSONObject().put("input",row.getString("input")).toString() : row.getString("arguments"));
          pending.getJSONArray("tool_calls").put(new JSONObject().put("id",id).put("type","function").put("function",fn));
        }
        case "function_call_output","custom_tool_call_output" -> {
          pending=null;
          converted.receipt(row);
        }
        case "reasoning" -> { }
        default -> throw new IOException("Unsupported input item");
      }
    }
    converted.flush();
    for(int i=0;i<messages.length();i++) {
      JSONObject m=messages.getJSONObject(i);
      if("assistant".equals(m.optString("role")))restore(m);
    }
    JSONObject body=new JSONObject().put("model",model).put("messages",messages).put("tools",tools).put("stream",true);
    JSONObject reasoning=source.optJSONObject("reasoning");
    if(reasoning!=null && !reasoning.isNull("effort"))body.put("reasoning_effort",reasoning.getString("effort"));
    return body;
  }

  private static JSONObject message(String role,Object value)throws JSONException {
    return new JSONObject().put("role",role).put("content",value);
  }

  private static String text(Object value)throws Exception {
    if(value instanceof String s)return s;
    JSONArray blocks=(JSONArray)value;
    StringJoiner out=new StringJoiner("\n");
    for(int i=0;i<blocks.length();i++) out.add(blocks.getJSONObject(i).getString("text"));
    return out.toString();
  }

  private static String event(String type,JSONObject data)throws JSONException {
    return "data: "+data.put("type",type)+"\n\n";
  }

  byte[] decode(JSONObject response)throws Exception {
    JSONObject choice=response.getJSONArray("choices").getJSONObject(0);
    JSONObject msg=choice.getJSONObject("message");
    JSONArray calls=msg.optJSONArray("tool_calls"), output=new JSONArray();
    boolean acts=calls!=null && calls.length()>0;
    String finish=choice.optString("finish_reason");
    if (finish.equals("length") || finish.equals("max_tokens") || finish.equals("max_output_tokens"))
      throw new ModelFailure("truncated");
    if (finish.equals("content_filter") || finish.equals("safety")) throw new ModelFailure("refusal");
    if (!finish.equals(acts?"tool_calls":"stop")) throw new ModelFailure("incomplete_stream");
    String value=msg.isNull("content")?"":msg.getString("content");
    if(!value.trim().isEmpty()) output.put(message("assistant",new JSONArray().put(
        new JSONObject().put("type","output_text").put("text",value)))
        .put("type","message").put("id","msg_"+UUID.randomUUID())
        .put("phase",acts?"commentary":"final_answer"));
    Set<String> ids=new HashSet<>();
    if(acts)for(int i=0;i<calls.length();i++){
      JSONObject call=calls.getJSONObject(i),fn=call.getJSONObject("function");
      String id=call.getString("id"),name=fn.getString("name");
      if(!ids.add(id))throw ModelFailure.rejected(ModelFailure.RejectedCall.DUPLICATE_ID);
      if(!names.contains(name))throw ModelFailure.rejected(ModelFailure.RejectedCall.NAME);
      if(custom.contains(name)){
        JSONObject args=new JSONObject(fn.getString("arguments"));
        if(args.length()!=1 || !(args.opt("input") instanceof String))throw new ModelFailure("protocol");
        output.put(new JSONObject().put("type","custom_tool_call").put("id","ctc_"+UUID.randomUUID())
            .put("call_id",id).put("name",name).put("input",args.getString("input")));
      } else output.put(new JSONObject().put("type","function_call").put("id","fc_"+UUID.randomUUID())
          .put("call_id",id).put("namespace",collaboration.contains(name)?"collaboration":null)
          // Chat Completions supplied plain JSON. Core distinguishes this
          // from opaque Responses arguments by the explicit empty array.
          .put("encrypted_function_args",collaboration.contains(name)?new JSONArray():null)
          .put("name",name).put("arguments",fn.getString("arguments")));
    }
    if(output.length()==0)throw new ModelFailure("empty");
    if(msg.opt("reasoning_content") instanceof String opaque) {
      String k=key(msg);
      if(state!=null)state.write(k,opaque);
      cache.put(k,opaque);
    }
    JSONObject rsp=new JSONObject().put("id","resp_"+UUID.randomUUID());
    StringBuilder s=new StringBuilder(event("response.created",new JSONObject().put("response",rsp)));
    for(int i=0;i<output.length();i++)s.append(event("response.output_item.done",
        new JSONObject().put("output_index",i).put("item",output.get(i))));
    JSONObject usage=response.optJSONObject("usage");
    if(usage!=null)rsp.put("usage",new JSONObject().put("input_tokens",usage.optInt("prompt_tokens"))
        .put("output_tokens",usage.optInt("completion_tokens")).put("total_tokens",usage.optInt("total_tokens")));
    s.append(event("response.completed",new JSONObject().put("response",rsp.put("status","completed").put("output",output))));
    return s.toString().getBytes("UTF-8");
  }
}
