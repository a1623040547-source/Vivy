package app.vivy.android;

import java.util.*;
import org.json.*;

/** A task-local projection of installed manifests, never an execution grant. */
final class CoreCatalog {
  static final String ID="vivy_core";
  private final Map<String,JSONObject> installed=new LinkedHashMap<>();
  private final Set<String> seen=new HashSet<>();
  private final boolean external,inspect,checkout,connected;
  private final long version;
  private final String status;
  CoreCatalog(JSONArray entries,long version,boolean connected,String status,boolean external,boolean inspect,boolean checkout) {
    this.version=version; this.connected=connected; this.status=status;
    this.external=external; this.inspect=inspect; this.checkout=checkout;
    for(int i=0;i<entries.length();i++) {
      JSONObject m=entries.optJSONObject(i);
      if(m!=null)installed.put(m.optString("id"),m);
    }
  }
  // Discovery only. A real in-scope id always wins, and calls still use the returned id.
  private String resolveMember(String key) {
    if(!key.equalsIgnoreCase("ui") || installed.containsKey(key))return key;
    if(installed.containsKey("ui"))return "ui";
    JSONObject core=installed.get(ID);
    JSONArray members=core==null?null:core.optJSONArray("members");
    if(members!=null && installed.containsKey("mobile_design"))
      for(int i=0;i<members.length();i++)
        if("mobile_design".equals(members.optString(i)))return "mobile_design";
    return key;
  }
  private static boolean offers(JSONArray definitions,String name) {
    for(int i=0;i<definitions.length();i++)if(name.equals(definitions.optJSONObject(i).optString("name")))return true;
    return false;
  }
  private void visit(String key,Set<String> out) {
    JSONObject m=installed.get(key);
    if(m==null||!out.add(key))return;
    JSONArray children=m.optJSONArray("members");
    if(children!=null)for(int i=0;i<children.length();i++)visit(children.optString(i),out);
  }
  // Only identifiers from the turn's scoped directory. Never put manifest prose into instructions.
  String index() {
    StringJoiner ids=new StringJoiner(", ");
    for(String id:installed.keySet()) {
      if(!id.matches("[A-Za-z0-9_.-]{1,80}"))continue;
      if(ids.length()+id.length()>240)return ids+" (more via core_info)";
      ids.add(id);
    }
    return ids.toString();
  }
  private static final Set<String> CATEGORY=Set.of("skill","skills","app","apps","extension","extensions","application","applications");
  private static int score(String q,String id,JSONObject m) {
    if(q.isEmpty())return 1;
    if(id.equalsIgnoreCase(q))return 300;
    if(id.replace('-', '_').equalsIgnoreCase(q.replace('-', '_')))return 200;
    String text=(id+" "+m.optString("name")+" "+m.optString("description")+" "+
        m.optString("hostTools")+" "+m.optString("resources")+" "+m.optString("searchAliases")+" "+m.optString("nameZh")+" "+m.optString("descriptionZh")).toLowerCase(Locale.ROOT);
    if(text.contains(q))return 100;
    // Han phrases need no spaces. Match a complete local term inside a
    // compound query, never arbitrary fragments of descriptions or guides.
    String aliases=m.optString("searchAliases");
    if(!aliases.isEmpty())for(String term:aliases.split("[,，\\s]+")) {
      if(term.length()>=2 && q.contains(term) && term.matches("[一-鿿]+"))return 10;
    }
    int hits=0;
    boolean first=true,leading=false;
    // A category word alone cannot identify a named extension. Keep exact names
    // and phrases above, including names like "Skill Creator".
    String[] words=q.split("[^\\p{L}\\p{N}]+",16);
    for(String word:words) {
      if(words.length>1 && CATEGORY.contains(word))continue;
      if(word.length()<3)continue;
      if(text.contains(word)) {
        hits++;
        if(first)leading=true;
      }
      first=false;
    }
    // On equal coverage, prefer the leading search term over directory traversal order.
    return 2*hits+(leading?1:0);
  }
  static String missCode(JSONObject request) {
    if(request.optInt("offset")>0)return "empty_page";
    if(request.optString("member").trim().isEmpty())return "no_match";
    return request.optString("query").trim().isEmpty()?"missing_member":"filtered_member";
  }
  private static JSONObject publicSearch() throws JSONException {
    return new JSONObject().put("tool","skill_search").put("argument","query")
        .put("scope","Public extension name or capability only");
  }
  JSONObject query(JSONObject request,JSONArray definitions,String build)throws JSONException {
    String key=resolveMember(request.optString("member").trim());
    String q=request.optString("query").trim().toLowerCase(Locale.ROOT);
    int offset=Math.max(0,request.optInt("offset")),matched=0;
    JSONObject result=new JSONObject().put("catalog",ID).put("build",version);
    JSONArray rows=new JSONArray();
    Set<String> reachable=new LinkedHashSet<>();
    visit(ID,reachable);
    reachable.addAll(installed.keySet());
    Map<String,Integer> scores=new HashMap<>();
    String preferred=resolveMember(q);
    for(String id:reachable)scores.put(id,preferred.equals(id)?300:score(q,id,installed.get(id)));
    List<String> ordered=new ArrayList<>(reachable);
    if(!q.isEmpty())ordered.sort(Comparator.comparingInt((String id)->scores.get(id)).reversed());
    for(String id:ordered) {
      JSONObject m=installed.get(id);
      if(!key.isEmpty()&&!key.equals(id))continue;
      if(scores.get(id)==0)continue;
      if(matched++<offset)continue;
      if(rows.length()>=6){result.put("next",offset+rows.length());break;}
      boolean ok=!m.has("reason") && switch(id) {
        case "agent" -> connected;
        case "build" -> !inspect && (external ? offers(definitions,"project_export") : !build.isEmpty());
        default -> true;
      };
      JSONObject row=new JSONObject().put("id",id).put("available",ok).put("name",m.optString("name"))
          .put("version",m.optString("version")).put("summary",m.optString("description"))
          .put("guideBytes",m.optString("agentGuide").getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
      if(m.has("reason")) { rows.put(row.put("reason",m.getString("reason")));continue; }
      if(!ok)row.put("reason",id.equals("agent")?"connection_required":external?"external_project":inspect?"inspection":"unavailable");
      if(!key.isEmpty()) {
        row.put("workspace",m.opt("workspace"));
        row.put("agentGuide",m.opt("agentGuide")).put("members",m.opt("members"));
        for(String field:new String[]{"requires","resources"})row.put(field,m.opt(field));
        if(id.equals("environment"))row.put("mode",checkout?"checkout":external?"document":"host").put("inspection",inspect);
        if(id.equals("agent"))row.put("status",status);
        if(id.equals("build")&&ok&&!external)row.put("state",new JSONObject(build));
        if(!inspect && ok){
          // The installed provider is not an inspection receipt for a search target.
          if(id.equals("skill_creator") && offers(definitions,"skill_search"))
            result.put("publicSearch",publicSearch().put("provider",id).put("targetChecked",false));
          row.put("authorization","Check current account, permissions and target at invocation.");
          for(String field:new String[]{"actions","actionSpecs","scripts","tools","entrySpecs"})row.put(field.equals("actions")?"operations":field,m.opt(field));
        }
        JSONArray actions=new JSONArray(),refs=m.optJSONArray("hostTools");
        if(!inspect && ok && refs!=null)for(int i=0;i<definitions.length();i++){
          JSONObject action=definitions.getJSONObject(i);
          for(int j=0;j<refs.length();j++)if(refs.optString(j).equals(action.optString("name")))actions.put(action);
        }
        row.put("actions",actions);
        if(checkout&&id.equals("environment"))row.put("native","Use available Codex workspace tools in the current checkout.");
      }
      rows.put(row);
    }
    if(rows.length()==0) {
      if(offset>0 && matched>0)
        return result.put("members",rows).put("matched",matched).put("end",true);
      // Rank failed identifier lookups too. Keep exact resolution and execution strict.
      if(q.isEmpty() && !key.isEmpty()){
        String requested=key.toLowerCase(Locale.ROOT);
        for(String id:ordered)scores.put(id,score(requested,id,installed.get(id)));
        ordered.sort(Comparator.comparingInt((String id)->scores.get(id)).reversed());
      }
      JSONArray suggestions=new JSONArray();
      for(String id:ordered)if(scores.get(id)>0 && suggestions.length()<6)suggestions.put(id);
      String retry="Use an exact member id alone, or omit member and search by one keyword. Use {} to list.";
      if(offset==0 && (key.isEmpty()!=q.isEmpty())) {
        if(!key.isEmpty() && !ordered.isEmpty() && scores.get(ordered.get(0))>=200)
          retry="Use core_info with the exact installed member id from suggestedIds.";
        else if(suggestions.length()==0 && offers(definitions,"skill_search")) {
          result.put("publicSearch",publicSearch());
          retry="No local match. For a public extension use skill_search with query. Never send private context.";
        }
      }
      if(!key.isEmpty() && !q.isEmpty() && installed.containsKey(key)) {
        result.remove("publicSearch");
        result.put("retryArguments",new JSONObject().put("member",key));
        retry="Member installed. Retry with member alone.";
      }
      return result.put("error","no_matching_member").put("suggestedIds",suggestions).put("retry",retry);
    }
    result.put("members",rows);
    if(!seen.add(UUID.nameUUIDFromBytes(result.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString()) && !request.optBoolean("refresh")) {
      result.remove("members");
      if(!key.isEmpty())result.put("memberVersion",rows.getJSONObject(0).getString("version"));
      return result.put("unchanged",true).put("member",key).put("matched",rows.length());
    }
    return result;
  }
}
