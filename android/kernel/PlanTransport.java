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

  // Only the tools already scoped by Core for this request are allowed here.
  // SIWC does not offer Responses tool_search, even with client execution.
  private static void direct(JSONObject tool) {
    tool.remove("defer_loading");
    JSONArray members=tool.optJSONArray("tools");
    if(members!=null)for(int i=0;i<members.length();i++){
      JSONObject member=members.optJSONObject(i);
      if(member!=null)member.remove("defer_loading");
    }
  }

  static void prepare(JSONObject body) throws Exception {
    for(String key:("background conversation max_output_tokens max_tool_calls metadata moderation multi_agent prompt "+
        "prompt_cache_retention safety_identifier temperature top_logprobs top_p truncation user previous_response_id").split(" "))
      body.remove(key);
    body.put("store",false).put("stream",true);
    if(body.opt("input") instanceof String) body.put("input",new JSONArray().put(
        new JSONObject().put("role","user").put("content",body.getString("input"))));
    JSONArray input=body.getJSONArray("input");
    for(int i=0;i<input.length();i++) {
      JSONObject item=input.getJSONObject(i);
      if("system".equals(item.optString("role")))item.put("role","developer");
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
    if(extras.length()>0)input.put(new JSONObject().put("type","additional_tools").put("tools",extras));
  }
}
