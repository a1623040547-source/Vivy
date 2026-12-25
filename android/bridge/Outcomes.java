package app.vivy.android;

import java.util.*;
import org.json.*;

// A check can prove only what the host can observe. A rendered control, its
// binding and a completed external operation are three different observations.
final class Outcomes {
  private final Main a;

  Outcomes(Main host) {
    a = host;
  }

  JSONObject report() throws Exception {
    JSONArray left = a.task.optJSONArray("pendingExternal");
    return new JSONObject()
        .put("requirements", a.task.optJSONArray("contracts"))
        .put("pending", left == null ? new JSONArray() : left)
        .put("observed", a.task.optJSONArray("observedExternal"));
  }

  void enforce(JSONArray checks, JSONArray live) throws Exception {
    JSONArray rules = a.task.optJSONArray("contracts");
    Set<String> targets = new LinkedHashSet<>(),
        operations = new LinkedHashSet<>(),
        pending = new LinkedHashSet<>();
    if (rules != null)
      for (int i = 0; i < rules.length(); i++) {
        JSONObject rule = rules.getJSONObject(i);
        if (rule.has("placement")) targets.add(rule.getString("placement"));
        if (rule.has("operation")) operations.add(rule.getString("operation"));
      }
    Map<String, Set<String>> placed = new HashMap<>(), bound = new HashMap<>();
    for (JSONArray steps : Arrays.asList(checks, live))
      for (int i = 0; i < steps.length(); i++) {
        JSONObject step = steps.getJSONObject(i);
        String op = step.optString("op"), key = step.optString("selector").replaceFirst("^#", "");
        if (!op.matches("placed|bound")) continue;
        String operation = step.optString("operation");
        if ("bound".equals(op) && external(operation)) pending.add(operation);
        if (step.has("scope")) continue;
        if ("placed".equals(op))
          placed.computeIfAbsent(step.getString("placement"), k -> new HashSet<>()).add(key);
        else bound.computeIfAbsent(operation, k -> new HashSet<>()).add(key);
      }
    pending.addAll(operations);
    if (requiresSend()) pending.add("attachment.send");
    a.task.put("pendingExternal", new JSONArray(pending));
    ArrayList<String> missing = new ArrayList<>();
    for (String target : targets)
      if (!placed.containsKey(target)) missing.add("placed placement=" + target);
    for (String operation : operations)
      if (!bound.containsKey(operation)) missing.add("bound operation=" + operation);
    for (String check : missing) a.verification.missing(check);
    for (String target : targets)
      for (String op : operations)
        if (placed.containsKey(target)
            && bound.containsKey(op)
            && Collections.disjoint(placed.get(target), bound.get(op)))
          a.verification.missing("Use one control for " + target + " and " + op);
  }

  private static boolean external(String op) {
    return "attachment.pick".equals(op)
        || "attachment.file".equals(op)
        || "model.request".equals(op);
  }

  private boolean requiresSend() {
    JSONArray rules = a.task.optJSONArray("contracts");
    if (rules != null)
      for (int i = 0; i < rules.length(); i++)
        if (rules.optJSONObject(i).optBoolean("send")) return true;
    return false;
  }

  private static void addTarget(JSONObject targets, String op, String id) throws Exception {
    JSONArray ids = targets.optJSONArray(op);
    if (ids == null) targets.put(op, ids = new JSONArray());
    for (int i = 0; i < ids.length(); i++) if (id.equals(ids.optString(i))) return;
    ids.put(id);
  }

  private static boolean persistent(ScreenSpec spec, String key) {
    String place = spec.getPlacements().get(key);
    if (place == null
        || place.equals("home")
        || !spec.getRoots().containsKey(place)
        || spec.getRepeatParent().containsKey(key)) return false;
    for (ScreenSpec.Component node = spec.getCustom().get(key); node != null; ) {
      if (!node.getVisibleWhen().isEmpty()) return false;
      ScreenSpec.Component parent = null;
      for (ScreenSpec.Component item : spec.getComponents())
        if (item.getChildren().contains(node.getId())) {
          parent = item;
          break;
        }
      node = parent;
    }
    return true;
  }

  private static JSONArray names(JSONObject targets) {
    JSONArray names = targets.names();
    return names == null ? new JSONArray() : names;
  }

  // Keep checks which require opening a panel or satisfying a condition in
  // their original scenario. Replay only persistent controls on the idle screen.
  void requireLive(JSONArray request, JSONArray live) throws Exception {
    ScreenSpec spec = a.preview.getSpec();
    boolean send = requiresSend();
    JSONObject targets = new JSONObject();
    for (JSONArray steps : Arrays.asList(request, live))
      for (int i = 0; i < steps.length(); i++) {
        JSONObject step = steps.getJSONObject(i);
        String op = step.optString("op");
        if (!op.matches("placed|bound")) continue;
        String key = step.getString("selector").replaceFirst("^#", "");
        String operation = step.optString("operation");
        if (op.equals("bound") && external(operation)) {
          String control = key.split("\\[", 2)[0];
          addTarget(targets, operation, control);
          if (send && operation.equals("attachment.pick"))
            addTarget(targets, "attachment.send", control);
        }
        if (steps == request
            && !step.has("scope")
            && (persistent(spec, key)
                || "placed".equals(op) && step.optString("placement").startsWith("composer")))
          include(live, step);
      }
    for (ScreenSpec.Component node : spec.getComponents()) {
      String id = node.getId();
      if (!node.getKind().equals("native") || !external(node.getValue())) continue;
      ScreenSpec.Component old = a.live.getSpec().getCustom().get(id);
      String place = spec.getPlacements().get(id);
      if (old != null
          && old.getKind().equals(node.getKind())
          && old.getValue().equals(node.getValue())
          && old.getArgs().toString().equals(node.getArgs().toString())
          && Objects.equals(place, a.live.getSpec().getPlacements().get(id))) continue;
      addTarget(targets, node.getValue(), id);
      if (persistent(spec, id)) {
        include(
            live,
            new JSONObject()
                .put("op", "bound")
                .put("selector", id)
                .put("operation", node.getValue()));
        include(
            live, new JSONObject().put("op", "placed").put("selector", id).put("placement", place));
      }
    }
    JSONArray requested = a.task.optJSONArray("pendingExternal");
    if (requested != null)
      for (int n = 0; n < requested.length(); n++) {
        String op = requested.getString(n);
        if (!targets.has(op)) a.verification.missing("Unobserved binding " + op);
      }
    a.task.put("externalTargets", targets).put("pendingExternal", names(targets));
  }

  private static void include(JSONArray live, JSONObject step) throws Exception {
    for (int i = 0; i < live.length(); i++) {
      JSONObject other = live.getJSONObject(i);
      if (step.optString("op").equals(other.optString("op"))
          && step.optString("selector").equals(other.optString("selector"))
          && step.optString("operation").equals(other.optString("operation"))
          && step.optString("placement").equals(other.optString("placement"))) return;
    }
    live.put(step);
  }

  private static boolean nonempty(JSONArray values) {
    return values != null && values.length() > 0;
  }

  static boolean incomplete(JSONObject coverage) {
    return coverage != null
        && (nonempty(coverage.optJSONArray("gaps"))
            || nonempty(coverage.optJSONArray("unobserved")));
  }

  boolean missing() {
    return nonempty(a.task.optJSONArray("criteriaGaps"))
        || nonempty(a.task.optJSONArray("unobserved"));
  }

  boolean chinese() {
    return "zh".equals(a.getResources().getConfiguration().getLocales().get(0).getLanguage());
  }

  String notice() {
    JSONArray left = a.task.optJSONArray("pendingExternal");
    boolean zh = chinese();
    List<String> labels = new ArrayList<>();
    JSONArray gaps = a.task.optJSONArray("criteriaGaps");
    if (nonempty(gaps)) {
      List<String> numbers = new ArrayList<>();
      for (int i = 0; i < gaps.length(); i++) numbers.add(gaps.optString(i));
      labels.add((zh ? "目标 " : "criteria ") + String.join(zh ? "、" : ", ", numbers));
    }
    if (nonempty(a.task.optJSONArray("unobserved")))
      labels.add(zh ? "部分行为" : "additional behavior");
    if (left == null) left = new JSONArray();
    for (int i = 0; i < left.length(); i++) {
      String op = left.optString(i);
      if ("attachment.pick".equals(op))
        labels.add(zh ? "选图并附加" : "selecting and attaching an image");
      else if ("attachment.file".equals(op))
        labels.add(zh ? "选择文件并附加" : "selecting and attaching a file");
      else if ("attachment.send".equals(op))
        labels.add(zh ? "带图请求的模型响应" : "a provider response to an image request");
      else if ("model.request".equals(op)) labels.add(zh ? "模型调用" : "a live model request");
    }
    if (labels.isEmpty()) return "";
    return zh
        ? String.join("、", labels) + "仍待实测。"
        : "Still unverified — " + String.join(" and ", labels) + ".";
  }

  // Called solely from the protected completion callback of a user gesture.
  // Never accept a worker's progress string, a synthetic click or an intent launch.
  void observed(String name, String source) {
    boolean sending = "attachment.send".equals(name);
    if (source == null || (!external(name) && !sending) || a.running != sending || a.hasCandidate())
      return;
    try {
      Versions v = a.versions;
      JSONObject last = new JSONObject(v.get("last.activation", "{}"));
      if (last.optLong("version") != v.id
          || !last.optBoolean("foregroundChecked")
          || !a.thread.equals(last.optString("thread"))) return;
      JSONObject targets = last.optJSONObject("targets");
      JSONArray ids = targets == null ? null : targets.optJSONArray(name);
      if (ids == null) return;
      int index = -1;
      for (int i = 0; i < ids.length(); i++) if (source.equals(ids.optString(i))) index = i;
      if (index < 0) return;
      ids.remove(index);
      if (ids.length() == 0) targets.remove(name);
      JSONArray pending = names(targets);
      last.put("pending", pending);
      JSONArray done = last.optJSONArray("observed");
      if (done == null) done = new JSONArray();
      done.put(name);
      boolean observedAll = pending.length() == 0;
      boolean complete = observedAll && !incomplete(last.optJSONObject("coverage"));
      last.put("observed", done)
          .put("passed", complete)
          .put("externalEffectsTested", observedAll)
          .put("stage", complete ? "observed" : "awaitingEvidence");
      v.put("last.activation", last.toString());
      AcceptanceLedger.update(a,last);
      if (last.has("build")) {
        JSONObject handoff = new JSONObject(v.get("upgrade", "{}"));
        if ("awaitingEvidence".equals(handoff.optString("state"))
            && handoff.optLong("version") == v.code)
          v.put(
              "upgrade",
              handoff
                  .put("verification", last)
                  .put("state", complete ? "verified" : "awaitingEvidence")
                  .toString());
      }
      if (a.task.optLong("candidate") == v.id
          && "Awaiting evidence".equals(a.task.optString("status"))) {
        a.task
            .put("externalTargets", targets)
            .put("pendingExternal", pending)
            .put("observedExternal", done)
            .put("verification", last);
        if (complete) a.task.put("status", "Activated");
        v.put("task", a.task.toString());
      }
    } catch (Exception error) {
      a.message("Could not save the observation.");
    }
  }
}
