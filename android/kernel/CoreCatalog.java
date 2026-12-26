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
  private void visit(String key,Set<String> out) {
    JSONObject m=installed.get(key);
    if(m==null||!out.add(key))return;
    JSONArray children=m.optJSONArray("members");
    if(children!=null)for(int i=0;i<children.length();i++)visit(children.optString(i),out);
  }
  JSONObject query(JSONObject request,JSONArray definitions,String build)throws JSONException {
    String key=request.optString("member");
    String q=request.optString("query").trim().toLowerCase(Locale.ROOT);
    int offset=Math.max(0,request.optInt("offset")),matched=0;
    JSONObject result=new JSONObject().put("catalog",ID).put("build",version);
    JSONArray rows=new JSONArray();
    Set<String> reachable=new LinkedHashSet<>();
    for(JSONObject m:installed.values())if(m.optBoolean("selected"))visit(m.optString("id"),reachable);
    visit(ID,reachable);
    Set<String> scoped=new HashSet<>(reachable);
    reachable.addAll(installed.keySet());
    for(String id:reachable) {
      JSONObject m=installed.get(id);
      if(!key.isEmpty()&&!key.equals(id))continue;
      if(!q.isEmpty()&&!(id+" "+m.optString("name")+" "+m.optString("description")+" "+m.optString("hostTools")+(scoped.contains(id)?" "+m.optString("resources"):"")).toLowerCase(Locale.ROOT).contains(q))continue;
      if(matched++<offset)continue;
      if(rows.length()>=6){result.put("next",offset+rows.length());break;}
      boolean ok=switch(id) {
        case "agent" -> connected;
        case "build" -> !external&&!inspect&&!build.isEmpty();
        default -> true;
      };
      JSONObject row=new JSONObject().put("id",id).put("available",ok).put("name",m.optString("name"))
          .put("version",m.optString("version")).put("summary",m.optString("description"))
          .put("guideBytes",m.optString("agentGuide").getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
      if(!ok)row.put("reason",id.equals("agent")?"connection_required":external?"external_project":inspect?"inspection":"unavailable");
      if(!key.isEmpty()) {
        row.put("workspace",m.opt("workspace"));
        row.put("agentGuide",m.opt("agentGuide")).put("members",m.opt("members"));
        if(!scoped.contains(id)){
          if(!inspect && (checkout || external)) {
            JSONObject specs=m.optJSONObject("actionSpecs"), visible=new JSONObject();
            if(specs!=null) for(Iterator<String> it=specs.keys();it.hasNext();){
              String name=it.next();
              if(specs.getJSONObject(name).optBoolean("discoverable"))visible.put(name,specs.get(name));
            }
            if(visible.length()>0)row.put("actionSpecs",visible).put("operations",visible.names());
          }
          rows.put(row.put("selected",false));
          continue;
        }
        for(String field:new String[]{"requires","resources"})row.put(field,m.opt(field));
        if(id.equals("environment"))row.put("mode",external?"document":checkout?"checkout":"host").put("inspection",inspect);
        if(id.equals("agent"))row.put("status",status);
        if(id.equals("build")&&ok)row.put("state",new JSONObject(build));
        if(m.optBoolean("selected")){
          row.put("selected",true);
          for(String field:new String[]{"actions","actionSpecs","scripts","tools"})row.put(field.equals("actions")?"operations":field,m.opt(field));
        }
        JSONArray actions=new JSONArray(),refs=m.optJSONArray("hostTools");
        if(refs!=null)for(int i=0;i<definitions.length();i++){
          JSONObject action=definitions.getJSONObject(i);
          for(int j=0;j<refs.length();j++)if(refs.optString(j).equals(action.optString("name")))actions.put(action);
        }
        row.put("actions",actions);
        if(checkout&&id.equals("environment"))row.put("native","Use available Codex workspace tools in the current checkout.");
      }
      rows.put(row);
    }
    if(rows.length()==0)return result.put("error","no_matching_member");
    result.put("members",rows);
    if(!seen.add(UUID.nameUUIDFromBytes(result.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString()) && !request.optBoolean("refresh"))return new JSONObject().put("unchanged",true)
        .put("member",key).put("version",version).put("matched",rows.length());
    return result;
  }
}
