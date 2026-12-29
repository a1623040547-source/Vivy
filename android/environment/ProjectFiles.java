package app.vivy.android;

import java.io.IOException;
import java.util.*;
import org.json.*;

final class ProjectFiles {
  static final String MANIFEST = "android/app/AndroidManifest.xml";

  private ProjectFiles() {}

  static boolean safe(String path) {
    return path.length() <= 256 && (
        path.matches("(?:[a-zA-Z0-9_][a-zA-Z0-9_.-]*/){0,9}[.]skill/skills[.]json")
        || path.matches("[.]routine/"+RoutineFiles.NAME+"[.]json")
        || path.matches("[a-zA-Z0-9_][a-zA-Z0-9_.-]*(/[a-zA-Z0-9_][a-zA-Z0-9_.-]*){0,10}"));
  }

  private static void path(String path) throws IOException {
    if (!safe(path)
        || !(path.endsWith("/.skill/skills.json") || path.equals(".skill/skills.json") || path.startsWith(".routine/") || path.equals(MavenGraph.PATH) || path.equals("AGENTS.md") || path.startsWith("files/")
            || path.matches("android/(?!app/res/)(?:[A-Za-z0-9_-]+/)*AGENTS[.]md")
            || path.startsWith("android/")
                && Versions.editable(path)
                && path.matches(".*[.](java|kt|xml)")))
      throw new IOException(
          "Use a project Java, Kotlin or XML path under android/, application/native-libraries.json, a note under files/, .routine/<name>.json, .skill/skills.json, or AGENTS.md at the root or in a source folder.");
  }

  static boolean editable(String key) {
    try { path(key); return true; }
    catch (IOException unsupported) { return false; }
  }

  static void validate(JSONObject source) throws Exception {
    if (source.length() > 240 || !source.has(MANIFEST))
      throw new IOException("Project requires an Android manifest and at most 240 files.");
    for (String p : (Iterable<String>) source::keys) {
      path(p);
      if (!(source.get(p) instanceof String)
          || source.getString(p).length() > 96000
          || source.getString(p).indexOf(0) >= 0)
        throw new IOException("Expected UTF-8 text up to 96000 characters.");
    }
  }

  static JSONObject info(String project, SpaceHistory.Entry e, JSONObject files) throws Exception {
    return ProjectInspection.info(project,e.rev,e.title,files);
  }

  static JSONObject run(SpaceHistory h, SpaceHistory.Entry e, JSONObject q) throws Exception {
    JSONObject files = h.data(e), out = new JSONObject().put("revision", e.rev);
    switch (q.getString("action")) {
      case "list": case "read": case "search":
        return ProjectInspection.inspect(e.item.substring(4),e.rev,e.title,files,q);
      case "edit":
        {
          if (!e.rev.equals(q.optString("revision")))
            throw new IOException("Project revision changed. Read it again.");
          JSONArray changes = q.getJSONArray("changes");
          if (changes.length() == 0 || changes.length() > 32)
            throw new IOException("Expected 1 to 32 changes.");
          Set<String> changed = new LinkedHashSet<>();
          for (int i = 0; i < changes.length(); i++) {
            JSONObject edit = changes.getJSONObject(i);
            String key = ProjectInspection.string(edit, "path");
            path(key);
            switch (ProjectInspection.string(edit, "op")) {
              case "write":
                files.put(key, ProjectInspection.string(edit, "body"));
                break;
              case "remove":
                ProjectInspection.load(files, key);
                files.remove(key);
                break;
              case "patch":
                {
                  String text = ProjectInspection.load(files, key), needle = ProjectInspection.string(edit, "find");
                  int start = text.indexOf(needle);
                  if (needle.isEmpty() || start < 0 || start != text.lastIndexOf(needle))
                    throw new IOException("Patch requires one unique match.");
                  files.put(
                      key,
                      text.substring(0, start)
                          + ProjectInspection.string(edit, "replace")
                          + text.substring(start + needle.length()));
                  break;
                }
              default:
                throw new IOException("Unsupported project operation.");
            }
            changed.add(key);
          }
          SpaceHistory.Entry saved = h.save(e.item, e.title, files, e.rev, "");
          if (e.rev.equals(saved.rev)) throw new IOException("No project changes.");
          return out.put("revision", saved.rev)
              .put("paths", new JSONArray(changed))
              .put("saved", true);
        }
      default:
        throw new IOException("Unsupported project operation.");
    }
  }
}
