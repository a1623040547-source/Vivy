package app.vivy.android;

import java.util.*;
import java.util.regex.*;
import org.json.*;

/**
 * A plan for one candidate. Policy files contain data, never executable expressions. When a rule or
 * suite is edited, also run its installed version on the same candidate.
 */
final class QualityPlan {
  static final String PREVIEW = "application/preview.json";
  private static final String POLICY = "application/quality/";
  private static final String TOOLS = "application/tools/";
  private static final String PROMPTS = "application/prompts/";
  private static final Pattern TOOL =
      Pattern.compile("application/tools/([a-z][a-z0-9_]{0,47})[.]json");
  private final Map<String, Set<String>> dependencies = new TreeMap<>();
  private final Map<String, String> wanted = new TreeMap<>();
  private final JSONObject tools = new JSONObject(), previousTools = new JSONObject();
  private final Map<String, Integer> workerOrder = new HashMap<>();
  final Map<String, String> previousTests = new TreeMap<>();
  final List<String> warnings = new ArrayList<>();
  private int ruleCount, previousRuleCount;
  private String origin;

  static QualityPlan compile(JSONObject source, JSONObject base, Collection<String> modules) {
    QualityPlan plan = new QualityPlan();
    for (String module : modules) plan.workerOrder.put(module, plan.workerOrder.size());
    try {
      plan.load(source, base);
      return plan;
    } catch (Exception problem) {
      String reason =
          problem instanceof IllegalArgumentException
              ? problem.getMessage()
              : "Invalid contract syntax";
      throw new IllegalArgumentException(plan.origin + " — " + reason);
    }
  }

  private static void require(boolean ok, String message) {
    if (!ok) throw new IllegalArgumentException(message);
  }

  private static String text(JSONObject item, String field) {
    Object s = item.opt(field);
    require(s instanceof String && !((String) s).trim().isEmpty(), "Missing string " + field);
    return (String) s;
  }

  private static Set<String> names(JSONObject item, String field) throws Exception {
    Set<String> result = new HashSet<>();
    if (!item.has(field)) return result;
    JSONArray list = item.getJSONArray(field);
    for (int i = 0; i < list.length(); i++) {
      Object id = list.get(i);
      require(
          id instanceof String && !((String) id).trim().isEmpty() && result.add((String) id),
          "Invalid or duplicate " + field + " entry");
    }
    return result;
  }

  private void want(String tool) {
    require(tool.matches("[a-z][a-zA-Z0-9_.]{0,63}"), "Invalid tool name");
    wanted.putIfAbsent(tool, origin);
  }

  void bindTools(String group, JSONArray steps) throws Exception {
    origin = group;
    for (int i = 0; i < steps.length(); i++) {
      JSONObject step = steps.getJSONObject(i);
      if ("tool".equals(step.optString("op"))) want(text(step, "selector"));
    }
  }

  boolean requiresTool(String name) {
    return wanted.containsKey(name);
  }

  private void load(JSONObject source, JSONObject base) throws Exception {
    Set<String> paths = new TreeSet<>();
    source.keys().forEachRemaining(paths::add);
    for (String path : paths) {
      origin = path;
      if (!path.endsWith(".json") || path.endsWith("/.skill/skills.json")) continue;
      if (path.startsWith(POLICY)) rules(source, source.getString(path), false);
      else if (path.startsWith(TOOLS)) {
        Matcher match = TOOL.matcher(path);
        require(match.matches(), "Use application/tools/<lowercase_name>.json");
        tools.put(path, source.getString(path));
        if (base.has(path) && !Objects.equals(source.opt(path), base.opt(path)))
          previousTools.put(path, base.getString(path));
        want("local." + match.group(1));
      }
    }
    for (Iterator<String> it = base.keys(); it.hasNext(); ) {
      String path = it.next();
      if (!path.endsWith(".json") || path.endsWith("/.skill/skills.json") || Objects.equals(source.opt(path), base.opt(path))) continue;
      origin = "baseline " + path;
      if (path.startsWith(POLICY)) rules(source, base.getString(path), true);
      if (path.startsWith("application/tests/")) previousTests.put(path, base.getString(path));
      if (!source.has(path) && path.startsWith(TOOLS)) warnings.add(path);
    }
    // An orphan hint cannot establish that dynamic code never loads a module.
    for (String path : paths) {
      if (!path.startsWith(PROMPTS) || !path.endsWith(".json") || path.endsWith("/.skill/skills.json")) continue;
      boolean linked = false;
      for (String module : workerOrder.keySet()) {
        if (source.optString(module).contains(path)) {
          linked = true;
          break;
        }
      }
      if (!linked) warnings.add(path);
    }
    checkGraph();
  }

  private void rules(JSONObject source, String raw, boolean previous) throws Exception {
    String group = origin;
    JSONObject file = new JSONObject(raw);
    JSONArray rules = file.getJSONArray("rules");
    require(file.length() == 1 && rules.length() > 0, "Expected a nonempty rules array");
    Set<String> ids = new HashSet<>();
    for (int n = 0; n < rules.length(); n++) {
      origin = group + " #" + (n + 1);
      JSONObject rule = rules.getJSONObject(n);
      String id = text(rule, "id");
      require(id.matches("[A-Za-z0-9_.-]{1,64}") && ids.add(id), "Bad or duplicate rule id");
      origin = group + " #" + id;
      if (previous) previousRuleCount++;
      else ruleCount++;
      require((previous ? previousRuleCount : ruleCount) <= 256, "Rule budget exceeded");
      String op = text(rule, "op");
      if ("tool".equals(op)) {
        require(rule.length() == 3, "Use id, op and name");
        want(text(rule, "name"));
        continue;
      }
      require(rule.length() == 4, "Use id, op, path and requires or text");
      String path = text(rule, "path");
      require(source.has(path), "Missing " + path);
      if ("requires".equals(op)) {
        String dep = text(rule, "requires");
        require(source.has(dep), "Missing dependency " + dep);
        if (workerOrder.containsKey(path) && dep.endsWith(".js")) {
          require(
              workerOrder.containsKey(dep) && workerOrder.get(dep) < workerOrder.get(path),
              "Load " + dep + " before " + path + " in application/worker.json");
        }
        dependencies.computeIfAbsent(path, k -> new TreeSet<>()).add(dep);
      } else {
        require("contains".equals(op) || "excludes".equals(op), "Unsupported rule " + op);
        String literal = text(rule, "text");
        require(literal.length() <= 256, "Use a literal of up to 256 characters");
        require(
            source.getString(path).contains(literal) == "contains".equals(op),
            path + " failed " + op);
      }
    }
  }

  private void checkGraph() {
    Set<String> remaining = new TreeSet<>(dependencies.keySet());
    while (!remaining.isEmpty()) {
      int count = remaining.size();
      remaining.removeIf(path -> Collections.disjoint(dependencies.get(path), remaining));
      if (remaining.size() == count) {
        origin = remaining.iterator().next();
        throw new IllegalArgumentException("Dependency cycle in quality rules");
      }
    }
  }

  JSONObject summary() throws JSONException {
    return new JSONObject()
        .put("rules", ruleCount)
        .put("baselineRules", previousRuleCount)
        .put("baselineSuites", previousTests.size())
        .put("toolModules", tools.length())
        .put("requiredTools", wanted.size());
  }

  boolean needsProbe() {
    return !wanted.isEmpty();
  }

  // Only tool manifests and their fixture data cross into the confined worker. The
  // host compares its report to the required names and rejects stale or malformed replies.
  String probeScript() {
    return "(()=>{try{const files=JSON.parse("
        + JSONObject.quote(tools.toString())
        + "),old=JSON.parse("
        + JSONObject.quote(previousTools.toString())
        + ");if(typeof window.qualityCatalog==='function') return"
        + " {names:window.qualityCatalog(files,old)};if(Object.keys(files).length)throw"
        + " Error('Worker missing qualityCatalog');return {names:[...new"
        + " Set([...environment.catalog().map(x=>x.example.op),...localCatalog().map(x=>x.name)])]};}catch(e){return"
        + " {error:String(e.message).slice(0,180)}}})()";
  }

  void verifyProbe(String raw) throws Exception {
    require(raw != null && raw.length() <= 64000, "Invalid tool probe result");
    JSONObject result = new JSONObject(raw);
    if (result.has("error")) throw new IllegalArgumentException(result.optString("error"));
    Set<String> found = names(result, "names");
    for (Map.Entry<String, String> entry : wanted.entrySet())
      require(
          found.contains(entry.getKey()),
          entry.getValue() + " requires unregistered tool " + entry.getKey());
  }
}
