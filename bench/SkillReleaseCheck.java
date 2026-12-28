package app.vivy.android;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

/** Review the local release with the host importer. Never load any imported classes. */
public final class SkillReleaseCheck {
  static void check(boolean ok) {
    if (!ok) throw new AssertionError("Skill release mismatch");
  }

  public static void main(String[] args) throws Exception {
    JSONObject spec = new JSONObject(Files.readString(Path.of(args[0]))).getJSONObject("skill");
    JSONObject live = new JSONObject(Files.readString(Path.of(args[1])));
    SkillImport item = SkillImport.patch(live, "local", Files.readAllBytes(Path.of(args[2])),
        Path.of(args[3]), args[4]);
    String path = spec.getString("manifest").replace("{id}", item.id);
    JSONObject meta = new JSONObject(item.files.get(path));
    check(spec.getString("projectRefs").equals(SkillScope.FILE));
    check(meta.getInt("schema") == spec.getInt("schema") && meta.getInt("hostApi") == spec.getInt("hostApi"));
    JSONObject result = new JSONObject(live.toString());
    if (item.dataOnly) {
      RuntimePackages packages = new RuntimePackages("{}").install(item);
      check(packages.active.has(path));
      check(!item.files.containsKey(SkillScope.FILE));
      check(packages.change(item.id, item.digest, null).records.length() == 0);
    } else item.files.forEach(result::put);
    check(new SkillScope(result, "").reason(item.id, item.version, item.dataOnly).isEmpty());
    System.out.println("Creator accepted " + item.id + " " + item.version + " " + item.digest
        + " dataOnly=" + item.dataOnly + " hostChanges=" + item.hostChanges + " files=" + item.files.size());
    if (args.length == 6) {
      JSONObject installed = new JSONObject(Files.readString(Path.of(args[5])));
      check(result.similar(installed));
      System.out.println("Installed source matched: " + result.length());
    }
    Map<String,String> incompatible = new TreeMap<>(item.files);
    incompatible.put(path, meta.put("hostApi", spec.getInt("hostApi") + 1).toString());
    try {
      new SkillImport(live, "incompatible", "test", incompatible);
      throw new AssertionError("Incompatible API accepted");
    } catch (IOException expected) {
      System.out.println("Rejected incompatible hostApi " + meta.getInt("hostApi"));
    }
    if (item.dataOnly) return; // Reinstall replaces the data record; it is not a source collision.
    try {
      new SkillImport(result, "repeat", item.digest, item.files);
      throw new AssertionError("Existing package overwritten");
    } catch (SkillImport.Conflict expected) {
      check("existing".equals(expected.getMessage()));
      System.out.println("Rejected duplicate ID");
    }
  }
}
