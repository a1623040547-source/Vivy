package app.vivy.android;

import java.util.*;
import org.json.*;

/** Read-only aliases for pre-nesting host chat bindings. Never rebase files or a saved task. */
final class SkillMounts {
  static final String PREFIX = "/vivy/application/skills/";
  private final Map<String,String> forward = new HashMap<>(), reverse = new HashMap<>();

  SkillMounts(JSONObject installed) {
    try {
      Map<String,String> roots = SkillAssembly.roots(installed.keys());
      for (Map.Entry<String,String> entry : roots.entrySet()) {
        String id = entry.getKey(), dir = entry.getValue();
        String old = "application/skills/" + id + "/";
        if (old.equals(dir) || contains(installed, old)) continue;
        String parent = dir.substring(0, dir.length() - ("skills/" + id + "/").length());
        JSONObject owner = new JSONObject(installed.getString(parent + "skill.json"));
        JSONObject child = new JSONObject(installed.getString(dir + "skill.json"));
        if (!parent.equals(roots.get(owner.getString("id"))) || !id.equals(child.getString("id"))) continue;
        JSONArray members = owner.optJSONArray("members");
        boolean member = false;
        for (int i = 0; members != null && i < members.length(); i++)
          if (id.equals(members.optString(i))) member = true;
        if (!member) continue;
        for (Iterator<String> it = installed.keys(); it.hasNext();) {
          String file = it.next();
          if (!SkillAssembly.owns(dir,file)) continue;
          for (int end = file.lastIndexOf('/'); end >= dir.length()-1; end = file.lastIndexOf('/',end-1)) {
            String prior = PREFIX + id + file.substring(dir.length()-1,end);
            String now = "/vivy/" + file.substring(0,end);
            forward.put(prior,now);
            reverse.put(now,prior);
          }
        }
      }
    } catch (JSONException | IllegalArgumentException invalid) {
      forward.clear();
      reverse.clear();
    }
  }

  private static boolean contains(JSONObject source, String dir) {
    for (Iterator<String> it = source.keys(); it.hasNext();) if (it.next().startsWith(dir)) return true;
    return false;
  }

  String resolve(String stored, JSONObject working) {
    String moved = forward.get(stored);
    if (moved == null) return stored;
    if (working != null) {
      int slash = stored.indexOf('/', PREFIX.length());
      String oldRoot = stored.substring("/vivy/".length(), slash < 0 ? stored.length() : slash) + "/";
      if (contains(working, oldRoot) || !contains(working, moved.substring("/vivy/".length()) + "/")) return stored;
    }
    return moved;
  }

  String previous(String path) { return reverse.getOrDefault(path,path); }
}
