package app.vivy.android;

import java.util.*;
import org.json.*;

// Volatile opt-in for one revision of one account. Never persisted in a project or checkpoint.
final class ResearchRoute {
  private static final Set<String> READERS=Set.of("project_list","project_read","project_search");
  private static final long TTL=10*60*1000L;
  // The journal stores only the opaque candidate reference, never a provider config.
  record Target(String account,String binding,String model,String label,String cost,String price,String origin) {
    JSONObject resolve(ConnectionBook book)throws Exception {
      JSONObject cfg=book.entries.optJSONObject(account);
      if(cfg==null || !binding.equals(bind(account,cfg)))throw new ModelFailure("changed");
      return cfg;
    }
  }
  record Catalog(String profile,String current,List<String> candidates,long checked,Map<String,Long> windows,
      Map<String,Target> targets,int unavailable,Map<String,String> issues) {
    Catalog(String profile,String current,List<String> candidates,long checked,Map<String,Long> windows,
        Map<String,Target> targets,int unavailable){
      this(profile,current,candidates,checked,windows,targets,unavailable,Map.of());
    }
    Catalog(String profile,String current,List<String> candidates,long checked){
      this(profile,current,candidates,checked,Map.of(),Map.of(),0);
    }
    Catalog checkedAt(long time){return new Catalog(profile,current,candidates,time,windows,targets,unavailable,issues);}
    String label(String id){return targets.containsKey(id)?targets.get(id).label():id.startsWith("@")?"":id;}
    String cost(String id){return targets.containsKey(id)?targets.get(id).cost():"unknown";}
    Target target(String id)throws ModelFailure {
      Target target=targets.get(id);
      if(target==null)throw new ModelFailure("changed");
      return target;
    }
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
      return new Catalog(profile,current,candidates,checked,Map.copyOf(merged),targets,unavailable,issues);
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
    private final String namespace=UUID.randomUUID()+"-";
    Target target()throws ModelFailure {return catalog.target(pair.candidate());}
    long candidateWindow(){return catalog.window(pair.candidate());}

    ChatWire scopedWire(ChatWire source){
      ChatWire wire=new ChatWire();
      ChatWire.Continuation store=source.state;
      if(store!=null)wire.state=new ChatWire.Continuation(){
        public String read(String id)throws Exception{return store.read(namespace+id);}
        public void write(String id,String value)throws Exception{store.write(namespace+id,value);}
      };
      return wire;
    }
    Evidence(Catalog catalog,ResearchTrial.Pair pair) {
      this.catalog=catalog;
      this.pair=pair;
    }
    Catalog catalog(){return catalog;}
    ResearchTrial.Pair pair(){return pair;}
    boolean revoked(){return revoked;}
    boolean ready(String profile,long now) {
      return pair.qualified() && pair.alternative().correct()==ResearchTrial.TASKS &&
          pair.alternative().receipts()==ResearchTrial.TASKS && pair.baseline().receipts()>=0 &&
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
  private static boolean completeSearch(JSONObject receipt) throws JSONException {
    JSONArray matches=receipt.getJSONArray("matches");
    if(receipt.optBoolean("more") || matches.length()==0 ||
        (receipt.has("misses") && receipt.getJSONArray("misses").length()>0))return false;
    if(!receipt.has("filenameHints"))return true;
    // A filename alone is not evidence for a literal in a grouped lookup.
    Set<String> found=new HashSet<>();
    for(int i=0;i<matches.length();i++){
      JSONArray terms=matches.getJSONObject(i).getJSONArray("terms");
      for(int j=0;j<terms.length();j++)found.add(terms.getString(j));
    }
    JSONArray hints=receipt.getJSONArray("filenameHints");
    for(int i=0;i<hints.length();i++)
      if(!found.contains(hints.getJSONObject(i).getString("term")))return false;
    return true;
  }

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
        if("project_search".equals(tool) && !completeSearch(receipt))return false;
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

  private static String digest(JSONArray fields)throws Exception {
    return Gateway.hash(fields.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  private static String bind(String account,JSONObject cfg)throws Exception {
    JSONArray fields=new JSONArray().put(account);
    for(String field:List.of("url","pin","token","model","chatgpt","background"))
      fields.put(cfg.optString(field));
    return digest(fields);
  }

  interface Fetch { JSONObject models(JSONObject cfg)throws Exception; }

  // Explicit discovery scans the book. A live worker refreshes only its approved pair.
  static Catalog discover(String profile,ConnectionBook book,Fetch fetch,long now,String selectedAccount)throws Exception {
    String active=book.active(),current=ConnectionBook.safe(book.selected(),"model");
    Map<String,String> accounts=new LinkedHashMap<>();
    accounts.put(active,ConnectionBook.label(book.selected()));
    accounts.putAll(book.alternatives());
    Map<String,Target> targets=new HashMap<>();
    Map<String,Long> windows=new HashMap<>();
    List<String> candidates=new ArrayList<>();
    Map<String,String> issues=new LinkedHashMap<>();
    for(var entry:accounts.entrySet()){
      String id=entry.getKey();
      if(selectedAccount!=null && !id.equals(active) && !id.equals(selectedAccount))continue;
      JSONObject cfg=book.entries.getJSONObject(id);
      Catalog local;
      String origin;
      try {
        if(!cfg.optString("url").startsWith("https://") || cfg.optString("token").isEmpty())
          throw new ModelFailure("unsupported");
        java.net.URL endpoint=new java.net.URL(cfg.getString("url"));
        if(endpoint.getHost().isEmpty() || endpoint.getUserInfo()!=null || endpoint.getQuery()!=null ||
            endpoint.getRef()!=null)throw new ModelFailure("configuration");
        origin="https://"+endpoint.getHost();
        local=catalog(profile,cfg,fetch.models(cfg),now);
      } catch(Exception failed) {
        if(id.equals(active))throw failed;
        String reason=failed instanceof ModelFailure mf?mf.code:"network";
        issues.put(entry.getValue(),reason);
        continue;
      }
      if(id.equals(active) && !local.targets.containsKey(current))throw new ModelFailure("unavailable");
      if(local.targets.isEmpty())issues.put(entry.getValue(),"incompatible");
      String baseline=id.equals(active)?local.target(current).price:targets.get(current).price;
      String binding=bind(id,cfg);
      String name=entry.getValue();
      for(String model:local.targets.keySet()){
        Target info=local.target(model);
        String label=name.isEmpty()||name.equals(model)?model:name+" · "+model;
        Target target=new Target(id,binding,model,label,info.cost,info.price,origin);
        if(id.equals(active) && model.equals(current)){
          targets.put(current,target);
          windows.put(current,local.window(model));
          continue;
        }
        // Reusing a score or confirming a stale selection must never silently
        // change the account, endpoint, credential, model, or published rates.
        String ref="@"+digest(new JSONArray().put(binding).put(model).put(info.price).put(baseline));
        targets.put(ref,target);
        windows.put(ref,local.window(model));
        candidates.add(ref);
      }
    }
    return new Catalog(profile,current,List.copyOf(candidates),now,Map.copyOf(windows),Map.copyOf(targets),issues.size(),Collections.unmodifiableMap(issues));
  }

  private static Target describe(String id,JSONObject prices,boolean plan)throws Exception {
    if(plan)return new Target("","",id,id,"subscription","subscription","");
    JSONArray values=new JSONArray();
    boolean paid=false,complete=prices!=null && prices.has("prompt") && prices.has("completion") && prices.has("request");
    if(prices!=null){
      Set<String> keys=new TreeSet<>();
      prices.keys().forEachRemaining(keys::add);
      for(String key:keys){
        String raw=prices.optString(key,"");
        try {
          var value=new java.math.BigDecimal(raw);
          if(value.signum()<0)complete=false;
          if(value.signum()>0)paid=true;
          raw=value.stripTrailingZeros().toString();
        } catch(NumberFormatException bad){complete=false;}
        values.put(key).put(raw);
      }
    }
    return new Target("","",id,id,paid?"paid":complete?"zero":"unknown",digest(values),"");
  }

  static Catalog catalog(String profile,JSONObject cfg,JSONObject response,long now)throws Exception {
    String current=ConnectionBook.safe(cfg,"model");
    Set<String> seen=new HashSet<>();
    Map<String,Target> targets=new LinkedHashMap<>();
    Map<String,Long> windows=new HashMap<>();
    JSONArray rows=response.getJSONArray("data");
    if(response.optBoolean("has_more") || !response.isNull("nextPageToken") && !"".equals(response.opt("nextPageToken")) || rows.length()>4096)
      throw new ModelFailure("unsupported");
    for(int i=0;i<rows.length();i++){
      JSONObject row=rows.optJSONObject(i);
      if(row==null || !(row.opt("id") instanceof String id))continue;
      if(!id.matches("[a-zA-Z0-9._:/-]{1,120}"))continue;
      if(!seen.add(id)){targets.remove(id);continue;}
      if(id.contains(cfg.getString("token")) || (!cfg.optString("pin").isEmpty() && id.contains(cfg.optString("pin"))))continue;
      JSONObject architecture=row.optJSONObject("architecture");
      JSONArray modes=row.optJSONArray("input_modalities");
      if(modes==null && architecture!=null)modes=architecture.optJSONArray("input_modalities");
      if(excludes(modes,"text") || excludes(row.optJSONArray("supported_parameters"),"tools") ||
          excludes(row.optJSONArray("output_modalities"),"text") ||
          architecture!=null && excludes(architecture.optJSONArray("output_modalities"),"text"))continue;
      long context=row.optLong("context_window",row.optLong("context_length"));
      if(context>0)windows.put(id,context);
      targets.put(id,describe(id,row.optJSONObject("pricing"),cfg.optBoolean("chatgpt")));
    }
    List<String> accepted=new ArrayList<>(targets.keySet());
    if(!accepted.remove(current))accepted.clear();
    return new Catalog(profile,current,List.copyOf(accepted),now,Map.copyOf(windows),
        Collections.unmodifiableMap(targets),0);
  }
}
