package app.vivy.android;

import org.json.JSONObject;

public final class ModuleSourceCheck {
  public static void main(String[] args) throws Exception {
    JSONObject files = new JSONObject();
    files.put("application/skills/local/skill.json", "{\"sourceModule\":\"example\"}");
    files.put("application/skills/local/native/Room.kt", "restricted");
    files.put("application/skills/local_extra/skill.json", "{}");
    for (String root : new String[]{"", "application/", "application/skills/",
        "application/skills/local/", "application/skills/local/native/"})
      if (!ModuleSource.intersects(files, root)) throw new AssertionError(root);
    for (String root : new String[]{"android/", "application/skills/local_extra/", "files/"})
      if (ModuleSource.intersects(files, root)) throw new AssertionError(root);
    files.remove("application/skills/local/skill.json");
    files.remove("application/skills/local/native/Room.kt");
    if (ModuleSource.intersects(files, "")) throw new AssertionError("public clone");
  }
}
