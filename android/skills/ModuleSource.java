package app.vivy.android;

import java.util.Iterator;
import org.json.JSONObject;

/** Inspect ownership before a workspace snapshot strips its parent directories. */
final class ModuleSource {
  private ModuleSource() {}

  static boolean intersects(JSONObject files, String root) throws Exception {
    for (Iterator<String> it = files.keys(); it.hasNext();) {
      String file = it.next();
      if (!file.startsWith("application/skills/") || !file.endsWith("/skill.json")) continue;
      String directory = file.substring(0, file.length() - "skill.json".length());
      if ((directory.startsWith(root) || root.startsWith(directory))
          && new JSONObject(files.getString(file)).has("sourceModule")) return true;
    }
    return false;
  }
}
