package app.vivy.android;

import app.vivy.android.GitHub.Failure;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** One GitHub branch, one project snapshot. Call on an IO thread. */
final class GitPublisher {
  private GitPublisher() {}

  static JSONObject publish(String token, String repository, String branch, String prefix,
      String message, Map<String, byte[]> files, boolean dryRun) {
    return publish(token, repository, branch, prefix, message, files, dryRun, null);
  }

  static JSONObject publish(String token, String repository, String branch, String prefix,
      String message, Map<String, byte[]> files, boolean dryRun, String expectedHead) {
    return publish(token, repository, branch, prefix, message, files, dryRun, expectedHead, null);
  }

  static JSONObject publish(String token, String repository, String branch, String prefix,
      String message, Map<String, byte[]> files, boolean dryRun, String expectedHead, Boolean expectedPrivate) {
    GitPublisher run = new GitPublisher();
    try {
      return run.perform(token, repository, branch, prefix, message, files, dryRun,
          expectedHead, expectedPrivate);
    } catch (Failure failure) {
      return run.failed(failure.code, failure.http);
    } catch (IOException transport) {
      return run.failed("network", 0);
    } catch (Exception malformed) {
      return run.failed("api", 0);
    }
  }

  private GitHub api;
  private String repo, branch, prefix, message;
  private String parent = "", tree = "", checkpoint;
  private boolean newBranch, empty, initialized, publishing, privateRepo;
  private GitFiles local;
  private final Map<String, JSONObject> remote = new HashMap<>();
  private final Map<String, String> changed = new LinkedHashMap<>();
  private int added;

  private JSONObject failed(String code, int http) {
    if (publishing && (http == 0 || http >= 500)) code = "unconfirmed";
    else if (initialized) code = "partial";
    return GitHub.error(code, http);
  }

  private static String sha(JSONObject obj) throws Exception {
    String id = obj.getString("sha");
    if (!id.matches("[0-9a-f]{40}")) throw new Failure("api");
    return id;
  }

  static void branchName(String name) throws Failure {
    if (name.isEmpty() || name.length() > 240 || name.startsWith("-") || name.contains("..")
        || name.startsWith("refs/")) throw new Failure("invalid");
    for (String part : name.split("/", -1))
      if (!part.matches("[\\p{L}\\p{N}_-][\\p{L}\\p{N}_.-]*") || part.endsWith(".")
          || part.endsWith(".lock")) throw new Failure("invalid");
  }

  private JSONObject perform(String token, String repository, String target, String directory,
      String description, Map<String, byte[]> files, boolean dryRun, String expected,
      Boolean expectedPrivate) throws Exception {
    GitHub.checkToken(token);
    repo = repository == null ? "" : repository.trim()
        .replaceFirst("^https://github\\.com/", "").replaceFirst("/$", "").replaceFirst("\\.git$", "");
    if (!GitHub.validName(repo)) throw new Failure("invalid");
    branch = target == null ? "" : target.trim();
    if (!branch.isEmpty()) branchName(branch);
    prefix = directory == null ? "" : directory.trim().replaceFirst("/$", "");
    if (!prefix.isEmpty()) GitFiles.validatePath(prefix);
    message = description == null ? "" : description.trim();
    if (message.isEmpty()) message = "Update Android project";
    if (message.length() > 2000 || message.indexOf('\0') >= 0) throw new Failure("invalid");
    GitFiles.publicText(repo + "\n" + branch + "\n" + message, token);
    local = new GitFiles(files, prefix, token);
    api = new GitHub(repo, token);
    JSONObject metadata = api.get("");
    if (!repo.equalsIgnoreCase(metadata.getString("full_name"))) throw new Failure("conflict");
    if (!(metadata.opt("private") instanceof Boolean)) throw new Failure("api");
    privateRepo = metadata.getBoolean("private");
    // A private module is mounted as editable source, never as a public Git blob.
    if (!privateRepo) for (Map.Entry<String, byte[]> file : files.entrySet()) {
      if ((file.getKey().equals("skill.json") || file.getKey().endsWith("/skill.json"))
          && new JSONObject(new String(file.getValue(), java.nio.charset.StandardCharsets.UTF_8))
              .has("sourceModule")) throw new Failure("private_module");
    }
    if (expectedPrivate != null && privateRepo != expectedPrivate) throw new Failure("conflict");
    JSONObject permissions = metadata.optJSONObject("permissions");
    if (permissions != null && !Boolean.TRUE.equals(permissions.opt("push"))) throw new Failure("denied");
    String main = metadata.getString("default_branch");
    if (branch.isEmpty()) branch = main;
    branchName(branch);
    parent = ref(branch);
    newBranch = parent.isEmpty();
    if (newBranch) {
      if (api.empty()) {
        empty = true;
        if (!main.equals(branch)) throw new Failure("empty_branch");
      } else {
        branchName(main);
        parent = ref(main);
        if (parent.isEmpty() || branch.equals(main)) throw new Failure("conflict");
      }
    }
    checkpoint = newBranch && !empty ? "new:" + parent : parent;
    if (expected != null && !expected.equals(checkpoint)) throw new Failure("conflict");
    if (!empty) {
      JSONObject commit = api.get("/git/commits/" + parent);
      if (!parent.equals(sha(commit))) throw new Failure("conflict");
      tree = sha(commit.getJSONObject("tree"));
      remote.putAll(entries(tree));
    }
    compare();
    boolean unchanged = changed.isEmpty() && !newBranch;
    if (unchanged) {
      if (!parent.equals(ref(branch))) throw new Failure("conflict");
      return result(dryRun ? "preview" : "unchanged", parent).put("verified", true);
    }
    if (dryRun) return result("preview", parent);
    if (metadata.optBoolean("archived") || metadata.optBoolean("disabled"))
      throw new Failure("protected");
    String first = empty ? initialize() : null;
    String commit = changed.size() > (empty ? 1 : 0) ? commit(first) : parent;
    if (!parent.equals(commit) || newBranch && !empty) advance(commit);
    verifyHead(commit);
    return result("published", commit).put("verified", true);
  }

  private String ref(String name) throws Exception {
    JSONObject ref;
    try {
      ref = api.get("/git/ref/heads/" + GitHub.path(name));
    } catch (Failure error) {
      if (error.http == 404 || error.http == 409) return "";
      throw error;
    }
    return reference(ref, name);
  }

  private String reference(JSONObject ref, String name) throws Exception {
    if (!("refs/heads/" + name).equals(ref.getString("ref"))) throw new Failure("conflict");
    return sha(ref.getJSONObject("object"));
  }

  private Map<String, JSONObject> entries(String id) throws Exception {
    JSONObject listing = api.get("/git/trees/" + id + "?recursive=1");
    if (!id.equals(sha(listing))) throw new Failure("api");
    if (listing.optBoolean("truncated")) throw new Failure("too_large");
    JSONArray items = listing.getJSONArray("tree");
    Map<String, JSONObject> map = new HashMap<>();
    for (int i = 0; i < items.length(); i++) {
      JSONObject entry = items.getJSONObject(i);
      if (map.put(entry.getString("path"), entry) != null) throw new Failure("api");
    }
    return map;
  }

  private void compare() throws Exception {
    for (Map.Entry<String, byte[]> file : local.files.entrySet()) {
      String path = file.getKey();
      for (int i = path.indexOf('/'); i > 0; i = path.indexOf('/', i + 1)) {
        JSONObject ancestor = remote.get(path.substring(0, i));
        if (ancestor != null && !"tree".equals(ancestor.getString("type")))
          throw new Failure("conflict");
      }
      JSONObject old = remote.get(path);
      String hash = GitFiles.blob(file.getValue());
      if (old == null) added++;
      else {
        if (!"blob".equals(old.getString("type")) || !old.getString("mode").matches("100(644|755)"))
          throw new Failure("conflict");
        if (hash.equals(sha(old))) continue;
      }
      changed.put(path, hash);
    }
  }

  // GitHub refuses the first ref in an empty repository. Seed its default branch
  // with a real project file. The remainder can then use the usual tree API.
  private String initialize() throws Exception {
    String readme = (prefix.isEmpty() ? "" : prefix + "/") + "README.md";
    String path = changed.containsKey(readme) ? readme : local.files.firstKey();
    if (!api.empty()) throw new Failure("conflict");
    JSONObject body = new JSONObject().put("message", message)
        .put("content", Base64.getEncoder().encodeToString(local.files.get(path)));
    publishing = true;
    JSONObject reply = api.send("PUT", "/contents/" + GitHub.path(path), body);
    JSONObject commit = reply.getJSONObject("commit");
    parent = sha(commit);
    tree = sha(commit.getJSONObject("tree"));
    if (!changed.get(path).equals(sha(reply.getJSONObject("content")))
        || commit.getJSONArray("parents").length() != 0) throw new Failure("conflict");
    initialized = true;
    publishing = false;
    return path;
  }

  private String commit(String skip) throws Exception {
    JSONArray edits = new JSONArray();
    for (Map.Entry<String, String> file : changed.entrySet()) {
      String path = file.getKey();
      if (path.equals(skip)) continue;
      String mode = remote.containsKey(path) ? remote.get(path).getString("mode") :
          path.equals("gradlew") || path.endsWith("/gradlew") || path.endsWith(".sh") ? "100755" : "100644";
      JSONObject edit = new JSONObject().put("path", path).put("mode", mode).put("type", "blob");
      byte[] bytes = local.files.get(path);
      String text = new String(bytes, StandardCharsets.UTF_8);
      if (text.indexOf('\0') < 0 && Arrays.equals(text.getBytes(StandardCharsets.UTF_8), bytes))
        edit.put("content", text);
      else {
        JSONObject upload = new JSONObject().put("encoding", "base64")
            .put("content", Base64.getEncoder().encodeToString(bytes));
        String hash = sha(api.send("POST", "/git/blobs", upload));
        if (!file.getValue().equals(hash)) throw new Failure("api");
        edit.put("sha", hash);
      }
      edits.put(edit);
    }
    JSONObject patch = new JSONObject().put("base_tree", tree).put("tree", edits);
    String nextTree = sha(api.send("POST", "/git/trees", patch));
    Map<String, JSONObject> next = entries(nextTree);
    for (Map.Entry<String, String> item : changed.entrySet()) {
      JSONObject file = next.get(item.getKey());
      if (file == null || !item.getValue().equals(sha(file))) throw new Failure("api");
    }
    for (Map.Entry<String, JSONObject> item : remote.entrySet()) {
      JSONObject old = item.getValue();
      if ("tree".equals(old.getString("type")) || changed.containsKey(item.getKey())) continue;
      JSONObject other = next.get(item.getKey());
      if (other == null || !sha(old).equals(sha(other))
          || !old.getString("mode").equals(other.getString("mode"))) throw new Failure("conflict");
    }
    JSONObject request = new JSONObject().put("message", message).put("tree", nextTree)
        .put("parents", new JSONArray().put(parent));
    JSONObject reply = api.send("POST", "/git/commits", request);
    JSONArray parents = reply.getJSONArray("parents");
    if (parents.length() != 1 || !parent.equals(sha(parents.getJSONObject(0)))
        || !nextTree.equals(sha(reply.getJSONObject("tree")))) throw new Failure("api");
    return sha(reply);
  }

  private void advance(String id) throws Exception {
    boolean create = newBranch && !empty;
    if (!create && !parent.equals(ref(branch))) throw new Failure("conflict");
    JSONObject change = new JSONObject().put("sha", id);
    if (create) change.put("ref", "refs/heads/" + branch);
    else change.put("force", false);
    String url = create ? "/git/refs" : "/git/refs/heads/" + GitHub.path(branch);
    publishing = true;
    try {
      api.send(create ? "POST" : "PATCH", url, change);
    } catch (Failure error) {
      if (error.http > 0 && error.http < 500) throw error;
    } catch (IOException | JSONException | ClassCastException uncertain) {
      // The write may have reached the server. Only the read below may resolve it.
    }
  }

  private void verifyHead(String id) throws Failure {
    publishing = true;
    String head;
    try {
      head = ref(branch);
    } catch (Exception missingEvidence) {
      throw new Failure("unconfirmed");
    }
    if (!id.equals(head)) throw new Failure("unconfirmed");
    publishing = false;
  }

  private JSONObject result(String status, String id) throws JSONException {
    String url = "https://github.com/" + repo;
    if (!id.isEmpty()) url += "/commit/" + id;
    return new JSONObject().put("ok", true).put("status", status).put("repository", repo)
        .put("private", privateRepo)
        .put("branch", branch).put("prefix", prefix).put("files", local.files.size())
        .put("bytes", local.bytes).put("added", added).put("updated", changed.size() - added)
        .put("unchanged", local.files.size() - changed.size()).put("empty", empty)
        .put("newBranch", newBranch).put("head", "preview".equals(status) ? checkpoint : id)
        .put("commit", id).put("url", url);
  }
}
