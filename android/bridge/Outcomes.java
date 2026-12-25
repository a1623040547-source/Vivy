package app.vivy.android;

import java.util.*;
import java.util.regex.Pattern;
import org.json.*;

// A check can prove only what the host can observe. A rendered control, its
// binding and a completed external operation are three different observations.
final class Outcomes {
  private final Main a;

  Outcomes(Main host) {
    a = host;
  }

  private static final Pattern PHOTO =
      Pattern.compile(
          "(?:选择|选取|附加|上传|添加|发送|附上|打开)(?:一张|真实|系统|本地|手机|相册|实际|的){0,4}(?:图片|照片|图像|相册)|选图|(?:图片|照片|图像)(?:选择|上传|附加|发送)(?:器|按钮|入口|功能)|attachment\\.pick|\\b(?:pick|select|attach|upload|choose|send)(?:"
              + " an?| the| real| local| actual| system){0,4}"
              + " (?:image|picture|photo)s?\\b|\\b(?:image|photo) picker\\b",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern INPUT =
      Pattern.compile(
          "输入框|输入栏|输入区|输入条|composer|input (?:box|field|bar)|text field", Pattern.CASE_INSENSITIVE);
  private static final Pattern REMOVE =
      Pattern.compile(
          "(?:删除|移除|隐藏|去掉|不要|取消|remove|hide|delete|disable|without).{0,14}(?:按钮|入口|选图|图片|照片|picker|button|attachment)",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern SEND =
      Pattern.compile(
          "发送.{0,5}(?:图像|照片|图片)|(?:图像|照片|图片).{0,4}(?:上传|发送)|上传.{0,6}(?:图片|照片)|\\b(?:send|upload)\\b.{0,24}\\b(?:image|picture|photo)s?\\b",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern SIDE =
      Pattern.compile(
          "左侧|左边|最左|框内左|框左|\\bleft\\b|composerstart|右侧|右边|最右|框内右|框右|\\bright\\b|composerend",
          Pattern.CASE_INSENSITIVE);

  static String placement(String text) {
    String line = text.toLowerCase(Locale.ROOT);
    if (!INPUT.matcher(line).find()) return "";
    java.util.regex.Matcher side = SIDE.matcher(line);
    String latest = "";
    while (side.find()) latest = side.group();
    if (!latest.isEmpty())
      return latest.matches(".*左.*|left|composerstart") ? "composerStart" : "composerEnd";
    if (line.matches("(?s).*(?:按钮|控件|入口|button|control).*(?:上方|上面|above|composerabove).*"))
      return "composerAbove";
    return "";
  }

  // Recognize explicit requirements independently of any proposed tests.
  // Preserve a structured contract even if a later planning turn omits it.
  void capture() throws Exception {
    if (a.task.optBoolean("manual")) return;
    JSONArray rules = a.task.optJSONArray("contracts");
    if (rules == null) rules = new JSONArray();
    String request = a.task.optString("objective", a.task.optString("requirement"));
    String requested = placement(request);
    add(rules, request, "request");
    JSONObject cp = a.task.optJSONObject("checkpoint");
    JSONObject work = cp == null ? null : cp.optJSONObject("work");
    JSONArray goals = work == null ? null : work.optJSONArray("criteria");
    if (goals != null)
      for (int i = 0; i < Math.min(8, goals.length()); i++)
        add(rules, goals.optString(i), "criterion " + (i + 1));
    // A user correction takes precedence over an older plan.
    if (!requested.isEmpty())
      for (int i = rules.length() - 1; i >= 0; i--) {
        JSONObject item = rules.getJSONObject(i);
        if (item.has("placement") && !requested.equals(item.optString("placement"))) {
          item.remove("placement");
          if (!item.has("operation")) rules.remove(i);
        }
      }
    a.task.put("contracts", rules);
  }

  private void add(JSONArray rules, String text, String source) throws Exception {
    if (REMOVE.matcher(text).find()) return;
    String place = placement(text);
    String op = PHOTO.matcher(text).find() ? "attachment.pick" : "";
    if (place.isEmpty() && op.isEmpty()) return;
    JSONObject item = new JSONObject().put("source", source);
    if (!place.isEmpty()) item.put("placement", place);
    if (!op.isEmpty()) {
      item.put("operation", op);
      if (SEND.matcher(text).find()) item.put("send", true);
    }
    for (int i = 0; i < rules.length(); i++) if (rules.optString(i).equals(item.toString())) return;
    if ("request".equals(source))
      for (int i = rules.length() - 1; i >= 0; i--) {
        if ("request".equals(rules.getJSONObject(i).optString("source"))) rules.remove(i);
      }
    if (rules.length() < 18) rules.put(item);
  }

  JSONObject report() throws Exception {
    capture();
    JSONArray left = a.task.optJSONArray("pendingExternal");
    return new JSONObject()
        .put("requirements", a.task.optJSONArray("contracts"))
        .put("pending", left == null ? new JSONArray() : left)
        .put("observed", a.task.optJSONArray("observedExternal"));
  }

  void enforce(JSONArray checks, JSONArray live) throws Exception {
    capture();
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
    return "zh".equals(a.getResources().getConfiguration().getLocales().get(0).getLanguage())
        || Pattern.compile("[\u3400-\u9fff]").matcher(a.task.optString("objective")).find();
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
      boolean complete = observedAll && !last.optBoolean("missingBrief") && !incomplete(last.optJSONObject("coverage"));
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
