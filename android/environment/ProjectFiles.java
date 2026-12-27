package app.vivy.android;

import java.io.IOException;
import org.json.*;

final class ProjectFiles {
  static final String MANIFEST = "android/app/AndroidManifest.xml";

  private ProjectFiles() {}

  static boolean safe(String path) {
    return path.length() <= 256 && (
        path.matches("(?:[a-zA-Z0-9_][a-zA-Z0-9_.-]*/){0,9}[.]skill/skills[.]json")
        || path.matches("[a-zA-Z0-9_][a-zA-Z0-9_.-]*(/[a-zA-Z0-9_][a-zA-Z0-9_.-]*){0,10}"));
  }

  private static void path(String path) throws IOException {
    if (!safe(path)
        || !(path.endsWith("/.skill/skills.json") || path.equals(".skill/skills.json") || path.equals(MavenGraph.PATH) || path.equals("AGENTS.md") || path.startsWith("files/")
            || path.matches("android/(?!app/res/)(?:[A-Za-z0-9_-]+/)*AGENTS[.]md")
            || path.startsWith("android/")
                && Versions.editable(path)
                && path.matches(".*[.](java|kt|xml)")))
      throw new IOException(
          "Use a project Java, Kotlin or XML path under android/, application/native-libraries.json, a note under files/, .skill/skills.json, or AGENTS.md at the root or in a source folder.");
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
    return new JSONObject()
        .put("id", project)
        .put("packageId", project)
        .put("type", "android")
        .put("revision", e.rev)
        .put("name", e.title)
        .put("files", new JSONArray(ProjectSnapshot.paths(files)));
  }

  static JSONObject run(SpaceHistory h, SpaceHistory.Entry e, JSONObject q) throws Exception {
    JSONObject files = h.data(e);
    if ("list".equals(q.getString("action"))) return info(e.item.substring(4), e, files);
    JSONObject out = ProjectSnapshot.operate(files,e.rev,q,ProjectFiles::editable,null);
    if (!"edit".equals(q.getString("action"))) return out;
    SpaceHistory.Entry saved = h.save(e.item, e.title, files, e.rev, "");
    if (e.rev.equals(saved.rev)) throw new IOException("No project changes.");
    return out.put("revision", saved.rev).put("saved", true);
  }
}
