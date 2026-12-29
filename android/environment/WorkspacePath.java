package app.vivy.android;

import java.io.IOException;
import java.util.*;
import org.json.JSONObject;

/** Stable virtual paths. Mount identity chooses storage, the remaining path selects files. */
final class WorkspacePath {
  static final String HOST = "/vivy", DEVICE = "@device";
  final String mount, project, root, path;

  private WorkspacePath(String mount, String project, String relative) throws IOException {
    if (!relative.isEmpty() && !ProjectFiles.safe(relative)
        && !(project.isEmpty() && SkillAssembly.skillFolder(relative))) throw new IOException("Invalid directory");
    this.mount = mount;
    this.project = project;
    this.root = relative.isEmpty() ? "" : relative + "/";
    this.path = mount + (relative.isEmpty() ? "" : "/" + relative);
  }

  static WorkspacePath resolve(String input) throws IOException {
    if (input.isEmpty() || input.equals(HOST)) return new WorkspacePath(HOST,"","");
    if (input.startsWith(HOST + "/")) return new WorkspacePath(HOST,"", input.substring(HOST.length()+1));
    boolean local = input.startsWith("/local/");
    String value = local ? input.substring(7) : input.startsWith("/shared/") ? input.substring(8) : input;
    int split = value.indexOf('/');
    String pkg = split < 0 ? value : value.substring(0,split);
    if (!ProjectBuild.validId(pkg) || split == value.length()-1) throw new IOException("Invalid mount");
    return new WorkspacePath((local ? "/local/" : "/shared/") + pkg,pkg,
        split < 0 ? "" : value.substring(split+1));
  }

  boolean host() { return project.isEmpty(); }
  boolean local() { return mount.startsWith("/local/"); }
  String stored() {
    if (path.equals(HOST)) return "";
    return !host() && !local() && root.isEmpty() ? project : path;
  }
  String leaf() { return path.substring(path.lastIndexOf('/')+1); }
  void check(String file) throws IOException {
    if (!file.startsWith(root) || file.length() <= root.length()
        || (!ProjectFiles.safe(file) && !(host() && SkillAssembly.skillFile(file))))
      throw new IOException("File is outside the current directory " + path);
  }

  JSONObject snapshot(JSONObject files) throws Exception {
    if (root.isEmpty()) return files;
    JSONObject result = new JSONObject();
    for (Iterator<String> it = files.keys(); it.hasNext();) {
      String file = it.next();
      if (file.startsWith(root)) result.put(file.substring(root.length()),files.getString(file));
    }
    if (result.length() == 0) throw new IOException("Directory unavailable");
    return result;
  }

  List<String> folders(JSONObject files) {
    SortedSet<String> folders = new TreeSet<>();
    for (Iterator<String> it = files.keys(); it.hasNext();) {
      String file = it.next();
      if (!file.startsWith(root)) continue;
      int slash = file.indexOf('/',root.length());
      if (slash > root.length()) {
        String directory=file.substring(0,slash);
        if (ProjectFiles.safe(directory) || (host() && SkillAssembly.skillFolder(directory)))
          folders.add(file.substring(root.length(),slash));
      }
    }
    return new ArrayList<>(folders);
  }
}
