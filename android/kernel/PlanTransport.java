package app.vivy.android;

import org.json.*;

// SIWC accepts a subset of Responses. Keep the regular API-key route unchanged.
final class PlanTransport {
  static final String RESPONSES="https://api.openai.com/v1/responses";
  static final String MODELS="https://api.openai.com/v1/models";

  static void authorize(JSONObject cfg,String url,boolean post,boolean foreground) throws Exception {
    if(!cfg.optBoolean("chatgpt") || !RESPONSES.equals(cfg.getString("url"))
        || !(post?RESPONSES:MODELS).equals(url) || !cfg.getString("pin").isEmpty())
      throw new ModelFailure("auth");
    if(!foreground && !cfg.optBoolean("background"))throw new ModelFailure("plan_background");
  }

  static JSONArray visible(JSONObject response) throws Exception {
    JSONArray rows=response.getJSONArray("models"),out=new JSONArray();
    for(int i=0;i<rows.length();i++) {
      JSONObject row=rows.getJSONObject(i);
      if(!"list".equals(row.optString("visibility")))continue;
      String slug=row.optString("slug");
      if(!slug.matches("[A-Za-z0-9._:/-]{1,120}"))continue;
      String title=row.optString("display_name").trim();
      if(title.isEmpty())title=slug;
      out.put(row.put("display_name",title).put("id",slug).put("name",title));
    }
    return out;
  }

  // Public input/output must never contain the provider's free-form body, identifiers
  // supplied by tools, request values or reflected conversation content.
  static JSONObject diagnostic(JSONObject body,String response) {
    JSONObject summary=new JSONObject();
    try {
      String model=body.optString("model");
      summary.put("protocol","siwc_responses_sse")
          .put("model",model.matches("(?:gpt-[0-9]|o[0-9])[a-z0-9.\\-]{0,42}") ? model : "other");
      JSONArray input=body.optJSONArray("input");
      JSONObject items=new JSONObject(),tools=new JSONObject();
      countTools(body.optJSONArray("tools"),tools);
      if(input!=null)for(int i=0;i<input.length();i++){
        JSONObject row=input.optJSONObject(i);
        if(row==null)continue;
        String kind=row.optString("type","message");
        if("message".equals(kind))kind=row.optString("role","message");
        if(!kind.matches("user|assistant|developer|system|message|function_call|function_call_output|custom_tool_call|custom_tool_call_output|reasoning|additional_tools|web_search_call|item_reference"))kind="other";
        items.put(kind,items.optInt(kind)+1);
        if("additional_tools".equals(kind))countTools(row.optJSONArray("tools"),tools);
      }
      summary.put("items",items).put("tools",tools);
      JSONObject reasoning=body.optJSONObject("reasoning");
      if(reasoning!=null && reasoning.optString("effort").matches("none|minimal|low|medium|high|xhigh"))
        summary.put("effort",reasoning.getString("effort"));
      JSONObject raw=new JSONObject(response);
      JSONObject e=raw.optJSONObject("error");
      if(e==null)e=raw;
      String code=e.isNull("code")?e.optString("type"):e.optString("code");
      if(code.matches("invalid_request_error|invalid_request|invalid_parameter|invalid_value|invalid_type|invalid_tool|invalid_function_parameters|invalid_json_schema|unsupported_parameter|unsupported_value|missing_required_parameter|model_not_found|context_length_exceeded|invalid_api_key|rate_limit_exceeded|insufficient_quota|bad_request|server_error|subscription_sharing_(usage_limit_exceeded|user_not_eligible|usage_unavailable)"))
        summary.put("code",code);
      String param=e.optString("param").replaceAll("\\[([0-9]{1,6})\\]",".$1");
      StringBuilder safe=new StringBuilder();
      for(String field:param.split("\\.")){
        if(!field.matches("model|instructions|input|role|content|text|tools|additional_tools|name|type|parameters|properties|strict|description|items|required|format|schema|tool_choice|reasoning|effort|summary|include|store|stream|parallel_tool_calls|service_tier|prompt_cache_key|[0-9]{1,6}"))break;
        if(safe.length()>100)break;
        if(safe.length()>0)safe.append('.');
        safe.append(field);
      }
      if(safe.length()>0)summary.put("param",safe.toString());
      String message=e.optString("message",raw.optString("detail")).toLowerCase(java.util.Locale.ROOT);
      boolean pair = message.contains("reasoning") && message.contains("item")
          && (message.contains("without") || message.contains("missing") || message.contains("must be paired"));
      String category=pair?"reasoning history mismatch":
          message.contains("schema")?"invalid tool or output schema":
          message.contains("model") && (message.contains("access")||message.contains("available")||message.contains("support"))?"model unavailable":
          message.contains("reasoning")?"reasoning option rejected":
          message.contains("additional_tools")?"additional tools rejected":
          message.contains("tool_search")?"tool search rejected":
          message.contains("function_call")||message.contains("call_id")?"tool history rejected":
          message.contains("tool")?"tool definition rejected":
          message.contains("unsupported")||message.contains("not supported")?"unsupported parameter or value":
          message.contains("required")?"missing required field":
          message.contains("invalid")?"invalid request field":"unclassified";
      summary.put("messageClass",category);
    } catch(JSONException ignored) { /* HTML/empty or truncated error: retain request shape only. */ }
    return summary;
  }

  private static void countTools(JSONArray rows,JSONObject counts) throws JSONException {
    if(rows==null)return;
    for(int i=0;i<rows.length();i++){
      JSONObject item=rows.optJSONObject(i);
      if(item==null)continue;
      String type=item.optString("type");
      if(!type.matches("function|custom|namespace|web_search"))type="other";
      counts.put(type,counts.optInt(type)+1);
      if("namespace".equals(type))countTools(item.optJSONArray("tools"),counts);
    }
  }

  // SIWC does not offer Responses tool_search, even with client execution.
  private static void direct(JSONObject tool) {
    tool.remove("defer_loading");
    JSONArray members=tool.optJSONArray("tools");
    if(members!=null)for(int i=0;i<members.length();i++){
      JSONObject member=members.optJSONObject(i);
      if(member!=null)member.remove("defer_loading");
    }
  }

  // An explicit provider rejection and a matching historical item are both mandatory.
  // Return only an index. Never retain the server's message or a user-supplied identifier.
  static int orphan(JSONObject body,String response) {
    try {
      JSONObject error=new JSONObject(response).getJSONObject("error");
      if(!"invalid_request_error".equals(error.optString("type")) ||
          !(error.isNull("code") || "invalid_request_error".equals(error.optString("code"))))return -1;
      var match=java.util.regex.Pattern.compile(
          "Item '([A-Za-z0-9_-]{1,160})' of type 'web_search_call' was provided without its required 'reasoning' item(?:[: ]+'[A-Za-z0-9_-]{1,160}')?[.]?",
          java.util.regex.Pattern.CASE_INSENSITIVE).matcher(error.getString("message").trim());
      if(!match.matches())return -1;
      String id=match.group(1);
      JSONArray rows=body.getJSONArray("input");
      int index=-1;
      boolean reasoning=false;
      for(int i=0;i<rows.length();i++){
        JSONObject row=rows.getJSONObject(i);
        if("user".equals(row.optString("role")))reasoning=false;
        if("reasoning".equals(row.optString("type")))reasoning=true;
        if(id.equals(row.optString("call_id")))return -1;
        if(!id.equals(row.optString("id")))continue;
        if(index>=0 || reasoning || !"web_search_call".equals(row.optString("type")) ||
            !"completed".equals(row.optString("status")) || row.has("role") || row.has("content"))return -1;
        index=i;
      }
      String param=error.optString("param","input");
      return index>=0 && index<rows.length()-1 &&
          (param.equals("input") || param.equals("input["+index+"]"))?index:-1;
    }catch(JSONException invalid){return -1;}
  }

  interface Post { byte[] send(JSONObject request) throws Exception; }

  static byte[] sendOnceRepaired(JSONObject request,Post post) throws Exception {
    try { return post.send(request); }
    catch(ModelFailure rejected){
      if(rejected.http!=400 || rejected.orphanSearch<0)throw rejected;
      JSONObject copy=new JSONObject(request.toString());
      if(copy.getJSONArray("input").remove(rejected.orphanSearch)==null)throw rejected;
      return post.send(copy);
    }
  }

  static void prepare(JSONObject body) throws Exception {
    for(String key:("client_metadata background conversation max_output_tokens max_tool_calls metadata moderation multi_agent prompt "+
        "prompt_cache_retention safety_identifier temperature top_logprobs top_p truncation user previous_response_id").split(" "))
      body.remove(key);
    body.put("store",false).put("stream",true);
    if(body.opt("input") instanceof String) body.put("input",new JSONArray().put(
        new JSONObject().put("role","user").put("content",body.getString("input"))));
    JSONArray input=body.getJSONArray("input");
    for(int i=0;i<input.length();i++) {
      JSONObject item=input.getJSONObject(i);
      if("system".equals(item.optString("role")))item.put("role","developer");
      // Local harness message IDs are not Responses output IDs or item references.
      // Keep native tool call IDs, reasoning and assistant output IDs intact.
      if("message".equals(item.optString("type","message")) &&
          item.optString("role").matches("user|developer"))item.remove("id");
    }
    JSONArray tools=body.optJSONArray("tools");
    if(tools==null)return;
    JSONArray keep=new JSONArray(),extras=new JSONArray();
    for(int i=0;i<tools.length();i++) {
      JSONObject tool=tools.getJSONObject(i);
      switch(tool.getString("type")) {
        case "tool_search" -> { /* discovery happens locally in the scoped catalog */ }
        case "custom","function" -> { direct(tool); extras.put(tool); }
        case "namespace" -> { direct(tool); keep.put(tool); }
        case "web_search" -> keep.put(tool);
        default -> throw new ModelFailure("unsupported_tool");
      }
    }
    body.put("tools",keep);
    if(extras.length()>0)input.put(new JSONObject().put("type","additional_tools").put("role","developer").put("tools",extras));
  }
}
