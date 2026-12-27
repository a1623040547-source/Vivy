package app.vivy.android;

import java.util.*;
import org.json.*;

/** Project files reference installed IDs only. A descendant cannot override a denial or a pin. */
final class SkillScope {
  static final String FILE=".skill/skills.json";
  private final Map<String,String> versions=new LinkedHashMap<>();
  private final Set<String> blocked=new HashSet<>();
  private boolean invalid;

  SkillScope(JSONObject source,String root) {
    String prefix="";
    read(source,FILE);
    for(String part:root.split("/")) if(!part.isEmpty()){
      prefix+=part+"/";
      read(source,prefix+FILE);
    }
  }

  private void read(JSONObject source,String path) {
    if(!source.has(path))return;
    try {
      JSONObject refs=new JSONObject(source.getString(path));
      if(refs.length()>128)throw new JSONException("Too many references");
      for(Iterator<String> it=refs.keys();it.hasNext();) {
        String id=it.next();
        Object pin=refs.get(id);
        if(!id.matches("[a-z][a-z0-9_]{0,30}"))throw new JSONException("Invalid skill ID");
        if(Boolean.FALSE.equals(pin))blocked.add(id);
        else if(pin instanceof String version && !version.isEmpty() && version.length()<=64) {
          String previous=versions.putIfAbsent(id,version);
          if(previous!=null && !previous.equals(version))blocked.add(id);
        } else throw new JSONException("Invalid version");
      }
    } catch(JSONException bad) { invalid=true; }
  }

  // Restoring an interrupted turn must never admit a new or replaced package.
  static void resume(JSONObject task,JSONObject available)throws JSONException {
    JSONObject original=task.optJSONObject("skillBindings"), retained=new JSONObject();
    if(original!=null)for(Iterator<String> it=available.keys();it.hasNext();) {
      String id=it.next(), binding=available.getString(id);
      if(!binding.isEmpty() && binding.equals(original.optString(id)))retained.put(id,binding);
    }
    task.put("skillBindings",retained);
  }

  String reason(String id,String version,boolean global) {
    if(invalid)return "invalid_skill_references";
    if(blocked.contains(id))return "disabled_or_conflicting_reference";
    if(!versions.containsKey(id))return global?"":"outside_project";
    return versions.get(id).equals(version)?"":"version_mismatch";
  }

  Set<String> requested(){return versions.keySet();}
}
