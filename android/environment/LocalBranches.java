package app.vivy.android;

import java.io.IOException;
import java.util.function.BooleanSupplier;
import org.json.*;

/** Session-scoped local branches over the private project Git history. */
final class LocalBranches {
  private static final String PREFIX = "branches/";
  private static final int MAX_MESSAGE = 120;

  private LocalBranches() {}

  private static JSONObject failure(String code, String hint) throws Exception {
    return new JSONObject().put("ok", false).put("code", code)
        .put("data", new JSONObject().put("hint", hint));
  }

  private static JSONObject ok(JSONObject data) throws Exception {
    return new JSONObject().put("ok", true).put("data", data);
  }

  private static boolean root(Main host) {
    try {
      JSONObject target = host.space.target();
      return !target.optBoolean("unavailable") && target.optString("root").isEmpty()
          && WorkspacePath.HOST.equals(target.getString("path"));
    } catch (Exception unavailable) {
      return false;
    }
  }

  private static String shortName(String name) {
    return name != null && name.startsWith(PREFIX) ? name.substring(PREFIX.length()) : "";
  }

  private static String name(String raw) {
    String value = raw == null ? "" : raw.trim();
    if (!value.startsWith(PREFIX)) value = PREFIX + value;
    if (value.length() <= PREFIX.length() || !LocalHistory.validRef(value)) return "";
    return value;
  }

  private static String message(String raw, String fallback) {
    String value = raw == null ? "" : raw.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
    if (value.isEmpty()) value = fallback;
    int count = value.codePointCount(0, value.length());
    return count <= MAX_MESSAGE ? value : value.substring(0, value.offsetByCodePoints(0, MAX_MESSAGE));
  }

  private static boolean bool(Object value, boolean fallback) throws IOException {
    if (value == null || value == JSONObject.NULL) return fallback;
    if (value instanceof Boolean) return (Boolean) value;
    if ("true".equalsIgnoreCase(value.toString())) return true;
    if ("false".equalsIgnoreCase(value.toString())) return false;
    throw new IOException("Invalid boolean");
  }

  private static LocalHistory repo(Main host) throws Exception {
    return new LocalHistory(host, host.space.target().getString("id"));
  }

  private static JSONObject unsupported() throws Exception {
    return new JSONObject().put("supported", false).put("reason", "root")
        .put("writable", false).put("blocked", "unsupported").put("items", new JSONArray());
  }

  static boolean dirty(Main host, LocalHistory repo, Versions versions) throws Exception {
    String selected = versions.get("branch", "");
    if (selected.isEmpty()) return !EnvironmentStore.same(versions.draft, versions.live);
    String head = repo.head(selected);
    if (head.isEmpty()) return true;
    return !EnvironmentStore.same(versions.draft, versions.store.read(head));
  }

  /** Read-only branch list for the Git skill page and Agent actions. */
  static JSONObject list(Main host) throws Exception {
    return list(host, false, false);
  }

  /** Page reads must never depend on automatic Agent access. */
  static JSONObject listPage(Main host, boolean pageBusy) throws Exception {
    return list(host, true, pageBusy);
  }

  private static JSONObject list(Main host, boolean page, boolean pageBusy) throws Exception {
    if (!root(host)) return unsupported();
    Versions versions = host.versions;
    LocalHistory repo = repo(host);
    String selected = versions.get("branch", "");
    JSONArray source = repo.branches();
    JSONArray items = new JSONArray();
    for (int i = 0; i < source.length(); i++) {
      JSONObject row = source.getJSONObject(i);
      String ref = row.optString("name");
      if (!ref.startsWith(PREFIX) || !LocalHistory.validRef(ref)) continue;
      items.put(new JSONObject().put("name", ref)
          .put("displayName", shortName(ref)).put("ref", ref)
          .put("revision", row.getString("revision"))
          .put("time", row.optLong("time")).put("message", row.optString("message"))
          .put("current", ref.equals(selected)));
    }
    String hint = blocker(host, page);
    if (hint.isEmpty() && page && pageBusy) hint = "busy";
    return new JSONObject()
        .put("supported", true).put("project", host.space.target().optString("projectName"))
        .put("active", versions.id).put("current", selected)
        .put("name", selected).put("displayName", shortName(selected))
        .put("dirty", dirty(host, repo, versions)).put("revision", versions.draftDigest())
        .put("writable", hint.isEmpty()).put("blocked", hint).put("items", items);
  }

  /** UI and Agent writes share this gate. UI callers add running/busy/pending checks. */
  static String blocker(Main host, boolean page) {
    try {
      if (!host.access.full()) return "denied";
      if (page) {
        if (host.running || host.busy) return "busy";
      } else if (host.task.optBoolean("readOnly") || host.task.optBoolean("planMode")) {
        return "denied";
      }
      if (host.hasCandidate() || host.workspaces.editing() != null || host.workspaces.busy()
          || host.attachments.hasPending() || host.attachments.awaitingRequest()
          || !host.tasks.queue.entries().isEmpty()
          || !host.versions.get("dialogue", "").isEmpty())
        return "busy";
      String status = host.task.optString("status");
      if (status.matches("Installing|Awaiting install|Checking activation|Review required|Paused"))
        return "busy";
      boolean settled = status.matches(
          "Activated|Awaiting evidence|Declined|Completed|Closed|Answered|Exported");
      boolean delivery = host.task.has("merge") || host.task.has("mergeHead")
          || host.task.has("reviewOf") || host.task.optBoolean("distribute")
          || host.task.optBoolean("deliveryStarted") || host.task.has("transfer")
          || host.task.has("deliveryRevision");
      if (!settled && delivery) return "busy";
      return "";
    } catch (Exception unavailable) {
      return "busy";
    }
  }

  private static JSONObject dirtyFailure(boolean selected) throws Exception {
    return failure("conflict", selected
        ? "Save the current branch before switching."
        : "Save or discard the current draft before switching.");
  }

  private static JSONObject save(Main host, String raw, String rawMessage, BooleanSupplier valid)
      throws Exception {
    if (!root(host)) return failure("denied", "Open the Vivy project root to manage local branches.");
    String name = name(raw);
    if (name.isEmpty())
      return failure("invalid", "Use letters, numbers, _, - and / in the branch name.");
    String ref = name;
    Versions versions = host.versions;
    String selected = versions.get("branch", "");
    if (selected.isEmpty())
      return failure("not_found", "Select a local branch before saving.");
    if (!selected.equals(ref))
      return failure("stale", "Only the selected branch can be saved from this conversation.");
    if (!valid.getAsBoolean()) return failure("stale", "Workspace changed. Read branches and try again.");
    LocalHistory repo = repo(host);
    String head = repo.head(ref);
    if (head.isEmpty()) return failure("not_found", "The selected branch no longer exists.");
    JSONObject working = versions.draft;
    if (EnvironmentStore.same(working, versions.store.read(head))) {
      JSONObject data = list(host).put("unchanged", true);
      return ok(data).put("unchanged", true);
    }
    try {
      repo.commit(ref, working, message(rawMessage, "Save " + shortName(name)), head);
    } catch (IOException advanced) {
      if (String.valueOf(advanced.getMessage()).contains("advanced"))
        return failure("conflict", "The branch changed while saving. Read branches and try again.");
      throw advanced;
    }
    if (!valid.getAsBoolean()) return failure("stale", "Workspace changed while saving.");
    JSONObject data = list(host).put("saved", true);
    return ok(data).put("saved", true);
  }

  private static JSONObject switchTo(Main host, String raw, BooleanSupplier valid) throws Exception {
    if (!root(host)) return failure("denied", "Open the Vivy project root to manage local branches.");
    String name = name(raw);
    if (name.isEmpty())
      return failure("invalid", "Use letters, numbers, _, - and / in the branch name.");
    String ref = name;
    if (!valid.getAsBoolean()) return failure("stale", "Workspace changed. Read branches and try again.");
    Versions versions = host.versions;
    LocalHistory repo = repo(host);
    String target = repo.head(ref);
    if (target.isEmpty()) return failure("not_found", "No such local branch.");
    JSONObject source = versions.store.read(target);
    if (source.length() > Versions.MAX_FILES
        || source.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
            > Versions.MAX_BYTES)
      return failure("too_large", "This branch exceeds the workspace budget.");
    String selected = versions.get("branch", "");
    if (selected.equals(ref)) {
      if (dirty(host, repo, versions)) return dirtyFailure(true);
      return ok(list(host).put("unchanged", true)).put("unchanged", true);
    }
    if (dirty(host, repo, versions)) return dirtyFailure(!selected.isEmpty());
    if (!valid.getAsBoolean()) return failure("stale", "Workspace changed while switching.");
    JSONObject before = versions.draft;
    versions.setDraft(source, ref);
    boolean changed = !EnvironmentStore.same(before, source);
    JSONObject data = list(host).put("switched", true);
    JSONObject reply = ok(data).put("switched", true);
    if (changed) reply.put("sourceEdited", true);
    return reply;
  }

  private static JSONObject create(
      Main host, String raw, String rawSource, String rawVersion, String rawMessage,
      Object rawSwitch, BooleanSupplier valid) throws Exception {
    if (!root(host)) return failure("denied", "Open the Vivy project root to manage local branches.");
    String name = name(raw);
    if (name.isEmpty())
      return failure("invalid", "Use letters, numbers, _, - and / in the branch name.");
    String ref = name;
    String sourceKind = rawSource == null || rawSource.trim().isEmpty()
        ? "draft" : rawSource.trim().toLowerCase(java.util.Locale.ROOT);
    if (sourceKind.equals("current")) sourceKind = "installed";
    if (!sourceKind.matches("draft|installed|history"))
      return failure("invalid", "Use source draft, installed or history.");
    boolean switchNow;
    try {
      switchNow = bool(rawSwitch, true);
    } catch (IOException invalid) {
      return failure("invalid", "switch must be true or false.");
    }
    if (!valid.getAsBoolean()) return failure("stale", "Workspace changed. Read branches and try again.");
    Versions versions = host.versions;
    LocalHistory repo = repo(host);
    if (!repo.head(ref).isEmpty()) return failure("conflict", "A local branch with that name already exists.");
    JSONObject source;
    String parent;
    if (sourceKind.equals("draft")) {
      String selected = versions.get("branch", "");
      if (selected.isEmpty()) parent = versions.store.ref(versions.id);
      else parent = repo.head(selected);
      if (parent == null || selected.length() > 0 && parent.isEmpty())
        return failure("stale", "The current branch no longer exists.");
      source = EnvironmentStore.copy(versions.draft);
    } else {
      if (sourceKind.equals("history")) {
        long version;
        try { version = Long.parseLong(rawVersion == null ? "" : rawVersion.trim()); }
        catch (NumberFormatException invalid) {
          return failure("invalid", "Provide the numeric version to branch from history.");
        }
        if (version <= 0)
          return failure("invalid", "Provide a positive numeric version to branch from history.");
        try {
          parent = versions.store.ref(version);
        } catch (IOException missing) {
          return failure("not_found", "No such version in local history.");
        }
      } else parent = versions.store.ref(versions.id);
      if (parent.isEmpty()) return failure("not_found", "The selected source version is unavailable.");
      source = versions.store.read(parent);
    }
    if (switchNow && !sourceKind.equals("draft") && dirty(host, repo, versions))
      return failure("conflict", "Save or discard the current draft before switching.");
    if (source.length() > Versions.MAX_FILES
        || source.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
            > Versions.MAX_BYTES)
      return failure("too_large", "This source exceeds the workspace budget.");
    String note = message(rawMessage, "Create " + shortName(name));
    try {
      if (!parent.isEmpty() && EnvironmentStore.same(source, versions.store.read(parent))) {
        repo.set(ref, parent, "");
      } else {
        repo.commit(ref, source, note, parent.isEmpty() ? new String[0] : new String[] {parent});
      }
    } catch (IOException exists) {
      String message = String.valueOf(exists.getMessage());
      if (message.contains("advanced") || message.contains("update-ref"))
        return failure("conflict", repo.head(ref).isEmpty()
            ? "The local branch changed while creating. Read branches and try again."
            : "A local branch with that name already exists.");
      throw exists;
    }
    JSONObject before = versions.draft;
    if (switchNow) {
      if (!valid.getAsBoolean()) {
        // The branch itself is safely created; the session draft stays untouched.
        JSONObject data = list(host).put("created", true);
        return ok(data).put("created", true);
      }
      versions.setDraft(source, ref);
    }
    JSONObject data = list(host).put("created", true).put("switched", switchNow);
    JSONObject reply = ok(data).put("created", true).put("switched", switchNow);
    if (switchNow && !EnvironmentStore.same(before, source)) reply.put("sourceEdited", true);
    return reply;
  }

  static synchronized JSONObject execute(Main host, JSONObject q, BooleanSupplier valid)
      throws Exception {
    String op = q.optString("action");
    if (op.equals("local_branches")) return ok(list(host));
    if (!valid.getAsBoolean()) return failure("stale", "Workspace changed. Try again.");
    if (!root(host)) return failure("denied", "Open the Vivy project root to manage local branches.");
    if (op.equals("save_branch"))
      return save(host, q.optString("name"), q.optString("message"), valid);
    if (op.equals("switch_branch"))
      return switchTo(host, q.optString("name"), valid);
    if (op.equals("create_branch"))
      return create(host, q.optString("name"), q.optString("source"), q.optString("version"),
          q.optString("message"), q.opt("switch"), valid);
    throw new IOException("Unknown branch action");
  }
}
