package app.vivy.android;

import java.util.*;
import org.json.*;

/** Version rows order the evidence. A withdrawal applies to one module only. */
final class InstalledModules {
  static Map<String,String> pinned(JSONObject tree) throws JSONException {
    Map<String,String> found=new TreeMap<>();
    JSONObject pins=new JSONObject(tree.optString(SkillScope.FILE,"{}"));
    for(Iterator<String> it=pins.keys();it.hasNext();) {
      String id=it.next();
      if(!id.matches(SkillImport.ID) || !(pins.get(id) instanceof String))continue;
      String path=SkillAssembly.path(tree.keys(),id);
      if(path==null)continue;
      JSONObject spec=new JSONObject(tree.getString(path));
      if(id.equals(spec.optString("id")) && "compiled".equals(spec.optString("runtime"))
          && pins.getString(id).equals(spec.optString("version")))found.put(id,pins.getString(id));
    }
    return found;
  }

  // A displayed version can cover several reviewed Git revisions. Bind recovery
  // to the exact packaged tree, never the order of entries in the catalog.
  static JSONObject edition(JSONObject line,JSONObject members,String name,String version) throws Exception {
    if(line==null)return null;
    String active=members==null?"":members.optString(name);
    if(!active.isEmpty()){
      if((!active.equals(version) && !active.startsWith(version+"+")) || !line.has(active))
        throw new SkillImport.Conflict("binding");
      return line.getJSONObject(active);
    }
    // Local adaptations always have an explicit state. They cannot be the
    // origin of a legacy snapshot with no state, even after a cancelled build.
    for(Iterator<String> it=line.keys();it.hasNext();){
      String tag=it.next();
      if(tag.startsWith(version+"+") && !line.getJSONObject(tag).has("adaptedFrom"))
        throw new SkillImport.Conflict("unknown_base");
    }
    return line.optJSONObject(version);
  }

  static boolean matchesReview(JSONObject pair,JSONObject source,JSONObject after) throws JSONException {
    if(!pair.has("adaptedFrom"))return true;
    JSONArray paths=pair.optJSONArray("retained");
    if(paths==null || paths.length()==0)return false;
    for(int i=0;i<paths.length();i++){
      String path=paths.getString(i);
      if(!after.has(path) || !Objects.equals(source.opt(path),after.opt(path)))return false;
    }
    return true;
  }

  static void withdrawals(JSONObject limits,JSONObject before,JSONObject next,long row) throws JSONException {
    for(String id:pinned(before).keySet())if(SkillAssembly.path(next.keys(),id)==null)limits.put(id,row);
  }

  static Map<String,String> missing(JSONObject limits,JSONObject current,Map<String,String> pins,long row) {
    Map<String,String> result=new TreeMap<>();
    for(Map.Entry<String,String> pin:pins.entrySet()){
      String id=pin.getKey();
      if(row>limits.optLong(id,0) && SkillAssembly.path(current.keys(),id)==null)result.put(id,pin.getValue());
    }
    return result;
  }
}
