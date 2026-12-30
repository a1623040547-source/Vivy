package app.vivy.android;

import java.util.*;
import org.json.*;

// Volatile opt-in for one revision of one account. Never persisted in a project or checkpoint.
final class ResearchRoute {
  private static final Set<String> READERS=Set.of("project_list","project_read","project_search");
  private static final long TTL=10*60*1000L;
  record Catalog(String profile,String current,List<String> candidates,long checked,Map<String,Long> windows) {
    Catalog(String profile,String current,List<String> candidates,long checked){
      this(profile,current,candidates,checked,Map.of());
    }
    Catalog checkedAt(long time){return new Catalog(profile,current,candidates,time,windows);}
    long window(String id){return windows.getOrDefault(id,0L);}
    // A known reduction invalidates an earlier comparison. Missing metadata
    // cannot tell us how many tokens the provider will accept.
    boolean covers(String id,long tested){
      return window(id)==0 || window(id)>=tested;
    }
    boolean covers(Catalog tested,String id){
      return current.equals(tested.current) && covers(current,tested.window(current)) &&
          covers(id,tested.window(id));
    }
    Catalog retainWindows(String id,long base,long candidate) {
      if(!covers(current,base) || !covers(id,candidate))throw new IllegalArgumentException();
      if((base==0 || window(current)>0) && (candidate==0 || window(id)>0))return this;
      Map<String,Long> merged=new HashMap<>(windows);
      if(base>0)merged.putIfAbsent(current,base);
      if(candidate>0)merged.putIfAbsent(id,candidate);
      return new Catalog(profile,current,candidates,checked,Map.copyOf(merged));
    }
    boolean accepts(String id,String live,long now) {
      return profile.equals(live) && candidates.contains(id) && now>=checked && now-checked<TTL;
    }
  }
  // Workers retain this exact object after their first price check. A revoked
  // grant must never become active again, even if its score is still valid.
  static final class Evidence {
    private final Catalog catalog;
    private final ResearchTrial.Pair pair;
    private volatile boolean revoked;
    Evidence(Catalog catalog,ResearchTrial.Pair pair) {
      this.catalog=catalog;
      this.pair=pair;
    }
    Catalog catalog(){return catalog;}
    ResearchTrial.Pair pair(){return pair;}
    boolean revoked(){return revoked;}
    boolean ready(String profile,long now) {
      return pair.qualified() && pair.alternative().correct()==ResearchTrial.TASKS &&
          catalog.current().equals(pair.current()) && catalog.accepts(pair.candidate(),profile,now);
    }
    boolean available(Catalog latest,String profile,long now) {
      // Refreshing can disqualify an old result, never extend its lifetime.
      return !revoked && ready(profile,now) && latest!=null && latest.covers(catalog,pair.candidate()) &&
          latest.accepts(pair.candidate(),profile,now);
    }
  }
  private static volatile Evidence active;
  static synchronized boolean enable(Evidence result,Catalog latest,String profile,long now){
    if(result==null || !result.available(latest,profile,now))return false;
    if(active!=null && active!=result)active.revoked=true;
    active=result;
    return true;
  }
  static synchronized void disable(Evidence expected){
    if(expected==null)return;
    expected.revoked=true;
    if(active==expected)active=null;
  }
  static Evidence enabled(String profile,long now){
    Evidence result=active;
    return result!=null && !result.revoked && result.ready(profile,now)?result:null;
  }

  // A failed price/availability check has not generated anything. The original
  // request can go straight to its pinned default without replaying a tool.
  interface Refresh { Catalog get() throws Exception; }
  static Evidence select(Evidence approval,String profile,long now,boolean allowed,Refresh refresh){
    if(approval==null || !allowed || enabled(profile,now)!=approval)return null;
    try {
      if(refresh==null)return approval;
      Catalog fresh=refresh.get();
      long checked=Math.max(now,fresh.checked());
      if(approval.available(fresh,profile,checked) && enabled(profile,checked)==approval)return approval;
    } catch(Exception ignored){ /* Unknown prices disqualify this model. */ }
    disable(approval);
    return null;
  }

  // A delegated worker starts a blank thread. Capture the parent's explicit
  // setting once, preserving the exact source of an already reserved slot.
  static void bindEffort(JSONObject identity, JSONObject task, String prior) throws JSONException {
    String level=prior==null?task.optString("effort"):new JSONObject(prior).optString("manualEffort");
    if(!level.isEmpty())identity.put("manualEffort",level);
  }

  // Connection identity is already sealed in the order lease.
  static String workerEffort(JSONObject identity,String local) {
    return local.isEmpty()?identity.optString("manualEffort"):local;
  }

  static boolean eligible(NativeTools tools,String effort,JSONObject request,boolean media)throws Exception {
    if(!tools.researchOnly || !tools.external || tools.checkout || tools.planning || tools.noteOnly ||
        !effort.isEmpty() || media || request.has("model_override"))return false;
    Set<String> expected=new HashSet<>(READERS);
    JSONArray specs=request.getJSONArray("tools");
    for(int i=0;i<specs.length();i++){
      JSONObject tool=specs.getJSONObject(i);
      if(!"function".equals(tool.opt("type")) || !expected.remove(tool.optString("name")))return false;
    }
    return expected.isEmpty() && directLookup(request.optJSONArray("input"));
  }

  // The paired trial covers successful lookups. A miss or a partial receipt
  // needs another retrieval decision. Keep the receipt for the default model
  // without revoking the trial for unrelated tasks.
  private static boolean directLookup(JSONArray input) {
    if(input==null)return true;
    int start=input.length();
    while(start>0){
      JSONObject row=input.optJSONObject(start-1);
      if(row!=null && "user".equals(row.opt("role")))break;
      start--;
    }
    Map<String,String> calls=new HashMap<>();
    Set<String> seen=new HashSet<>();
    for(int i=start;i<input.length();i++){
      JSONObject row=input.optJSONObject(i);
      if(row==null)continue;
      String type=row.optString("type");
      if(!type.equals("function_call") && !type.equals("function_call_output"))continue;
      if(!(row.opt("call_id") instanceof String id) || id.isBlank())return false;
      if(type.equals("function_call")){
        if(!seen.add(id))return false;
        calls.put(id,row.optString("name"));
        continue;
      }
      String tool=calls.remove(id);
      if(tool==null || !READERS.contains(tool))return false;
      Object output=row.opt("output");
      if(output instanceof JSONArray parts && parts.length()==1 && parts.optJSONObject(0)!=null)
        output=parts.optJSONObject(0).opt("text");
      if(!(output instanceof String text))return false;
      try {
        JSONObject receipt=new JSONObject(text);
        if(receipt.has("error") || receipt.optBoolean("partial"))return false;
        if("project_search".equals(tool) && (receipt.optBoolean("more") ||
            receipt.getJSONArray("matches").length()==0))return false;
        if("project_read".equals(tool) && !receipt.isNull("next"))return false;
      }catch(JSONException incomplete){return false;}
    }
    return calls.isEmpty();
  }

  // Optional declarations can rule out a text tool exchange. Missing or
  // unrecognized metadata still requires the normal paired tool trial.
  private static boolean excludes(JSONArray values,String required) {
    if(values==null || values.length()==0)return false;
    for(int i=0;i<values.length();i++){
      Object value=values.opt(i);
      if(!(value instanceof String name) || name.isBlank() || required.equals(name))return false;
    }
    return true;
  }

  // Unknown, partial, duplicated or nonzero prices can never authorize a switch.
  static Catalog catalog(String profile,JSONObject cfg,JSONObject response,long now)throws Exception {
    String current=ConnectionBook.safe(cfg,"model");
    Set<String> seen=new HashSet<>(),accepted=new LinkedHashSet<>();
    Map<String,Long> windows=new HashMap<>();
    JSONArray rows=response.getJSONArray("data");
    if(cfg.optBoolean("chatgpt") || response.optBoolean("has_more") || response.has("nextPageToken") ||
        rows.length()>1000)throw new ModelFailure("unsupported");
    for(int i=0;i<rows.length();i++){
      JSONObject row=rows.getJSONObject(i);
      String id=row.optString("id","");
      if(!id.matches("[a-zA-Z0-9][a-zA-Z0-9_.:/-]{0,99}"))continue;
      if(!seen.add(id)){accepted.remove(id);continue;}
      if(id.contains(cfg.getString("token")) || (!cfg.optString("pin").isEmpty() && id.contains(cfg.optString("pin"))))continue;
      JSONObject prices=row.optJSONObject("pricing");
      if(prices==null || !prices.has("prompt") || !prices.has("completion") || !prices.has("request"))continue;
      boolean free=true;
      for(Iterator<String> it=prices.keys();it.hasNext();)
        if(!prices.optString(it.next(),"").matches("0([.]0+)?"))free=false;
      JSONObject architecture=row.optJSONObject("architecture");
      if(excludes(row.optJSONArray("supported_parameters"),"tools") ||
          excludes(row.optJSONArray("output_modalities"),"text") ||
          architecture!=null && excludes(architecture.optJSONArray("output_modalities"),"text"))continue;
      long context=row.optLong("context_window",row.optLong("context_length"));
      if(context>0)windows.put(id,context);
      JSONArray modes=row.optJSONArray("input_modalities");
      if(modes==null && architecture!=null)modes=architecture.optJSONArray("input_modalities");
      for(int j=0;free && modes!=null && j<modes.length();j++)
        if("text".equals(modes.opt(j)))accepted.add(id);
    }
    if(!accepted.remove(current))accepted.clear();
    return new Catalog(profile,current,List.copyOf(accepted),now,Map.copyOf(windows));
  }
}
