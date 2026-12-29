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
