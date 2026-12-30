package app.vivy.android;

import android.os.SystemClock;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Runs fixture code in separate Android isolates. Only host comparisons produce evidence. */
final class TrialEvidence {
  final JSONArray results = new JSONArray();
  private final JSONArray bindings = new JSONArray();
  private final Set<String> pending = new LinkedHashSet<>();
  private final Map<String, String> outcomes = new HashMap<>();
  private final JSONObject source;
  private final boolean needsInstall;
  private final List<JSONObject> samples = new ArrayList<>();
  private final List<String> suites = new ArrayList<>();
  private String failure;

  TrialEvidence(JSONObject source, boolean needsInstall) {
    this.source = source;
    this.needsInstall = needsInstall;
  }

  static boolean sample(String op) {
    return "probe".equals(op) || "fixture".equals(op);
  }

  static void validate(JSONObject step) throws Exception {
    String name = step.getString("selector");
    if ("probe".equals(step.getString("op"))) {
      if (!name.matches("[A-Za-z_][A-Za-z0-9_]{0,63}"))
        throw new IllegalArgumentException("Use a simple class name from android/probes/");
    } else if (!name.startsWith("application/")
        || !name.endsWith(".js")
        || !Versions.editable(name)
        || !step.optString("entry").matches("[A-Za-z_$][A-Za-z0-9_$]{0,63}"))
      throw new IllegalArgumentException("Use an application JS path and a named function");
    for (String key : new String[] {"input", "value"})
      if (!(step.opt(key) instanceof String) || step.getString(key).length() > 2048)
        throw new IllegalArgumentException(
            "Provide input and expected value strings up to 2048 characters");
  }

  void add(String suite, JSONArray checks) throws Exception {
    for (int n = 0; n < checks.length(); n++) {
      JSONObject step = checks.getJSONObject(n);
      if (sample(step.getString("op"))) {
        samples.add(step);
        suites.add(suite);
      }
    }
  }

  void missing(String item) {
    if (pending.size() < 16) pending.add(item);
  }

  JSONArray missing() {
    return new JSONArray(pending);
  }

  private String invoke(Main host, JSONObject step) throws Exception {
    String name = step.getString("selector"), input = step.getString("input");
    if ("probe".equals(step.getString("op"))) {
      String path = "android/probes/" + name;
      if (!source.has(path + ".java") && !source.has(path + ".kt"))
        throw new UnsupportedOperationException();
      return NativeProbe.run(host, name, input);
    }
    if (!host.local.available() || !source.has(name)) throw new UnsupportedOperationException();
    String body = source.getString(name) + "\n;return " + step.getString("entry") + "(input);";
    // The fixture never receives app state or a bridge. Compare outside the JavaScript VM.
    String script =
        "(()=>{const v=new Function('input',"
            + JSONObject.quote(body)
            + ")("
            + JSONObject.quote(input)
            + ");return typeof v==='string'?'s'+v:'!';})()";
    String value = host.local.evaluate(script);
    if (value == null || !value.startsWith("s"))
      throw new IllegalArgumentException("Non-string result");
    return value.substring(1);
  }

  // Only called on the I/O executor, before the view starts. A cancelled trial never publishes.
  String run(Main host, int generation) throws Exception {
    long until = SystemClock.elapsedRealtime() + 20000;
    for (int i = 0; i < samples.size(); i++) {
      if (host.generation != generation || Thread.currentThread().isInterrupted())
        return "Cancelled";
      JSONObject step = samples.get(i);
      String op = step.getString("op"), name = step.getString("selector");
      String key = identity(step) + step.getString("value");
      String status = outcomes.get(key);
      String reason = "";
      if (status == null) {
        if (needsInstall && op.equals("probe")) status = "pendingInstall";
        else if (outcomes.size() >= 12 || SystemClock.elapsedRealtime() >= until) {
          status = "unavailable";
          reason = "Trial time or sample limit";
        } else {
          try {
            String actual = invoke(host, step);
            boolean match = step.getString("value").equals(actual);
            status = match ? "passed" : "failed";
            if (!match) reason = "Output differs from expected value";
          } catch (UnsupportedOperationException | NativeProbe.Unavailable unavailable) {
            status = "unavailable";
            reason =
                op.equals("probe")
                    ? "Check android/probes/ and isolated service"
                    : "Check the JS file and isolated runtime";
          } catch (NativeProbe.Failure error) {
            status = "failed";
            reason = error.getMessage();
          } catch (Exception | LinkageError error) {
            status = "failed";
            reason = "Execution error " + error.getClass().getSimpleName();
          }
        }
        outcomes.put(key, status);
      }
      JSONObject row =
          witness(step, step.optInt("criterion", 0), status).put("suite", suites.get(i));
      if (!reason.isEmpty()) row.put("detail", reason);
      if (results.length() < 24) results.put(row);
      if (status.equals("unavailable")) missing(op + " " + name);
      if (status.equals("failed")) {
        failure = suites.get(i) + " " + op + " " + name + " failed. " + reason;
        break;
      }
    }
    return failure;
  }

  static String identity(JSONObject step) throws Exception {
    String op = step.getString("op");
    JSONArray parts =
        new JSONArray().put(op).put(step.getString("selector").replaceFirst("^#", ""));
    if (op.equals("placed")) parts.put(step.optString("placement"));
    if (op.equals("bound")) parts.put(step.optString("operation"));
    if (op.equals("expect")) parts.put(step.opt("text")).put(step.opt("value"));
    if (op.equals("fixture")) parts.put(step.optString("entry"));
    if (sample(op)) parts.put(step.optString("input"));
    return parts.toString();
  }

  // Keep the observation and its expectation distinct. Re-labeling an old
  // input or changing its expected output cannot close another open goal.
  private static JSONObject witness(JSONObject step, int criterion, String status)
      throws Exception {
    String op = step.getString("op");
    JSONObject row =
        new JSONObject()
            .put("id", Gateway.hash(identity(step).getBytes(StandardCharsets.UTF_8)))
            .put("op", op)
            .put("selector", step.getString("selector").replaceFirst("^#", ""))
            .put("criterion", criterion)
            .put("status", status);
    if (sample(op))
      row.put("expected", Gateway.hash(step.getString("value").getBytes(StandardCharsets.UTF_8)));
    return row;
  }

  // gaps() runs before Compose starts. Only a completed run can confirm
  // planned UI, retention or registry observations.
  JSONArray witnesses(boolean valid) throws JSONException {
    JSONArray copy = new JSONArray(bindings.toString());
    if (valid && !needsInstall)
      for (int i = 0; i < copy.length(); i++) {
        JSONObject row = copy.getJSONObject(i);
        if ("planned".equals(row.optString("status"))) row.put("status", "passed");
      }
    return copy;
  }

  JSONArray gaps(int size, JSONArray checks, JSONArray live) throws Exception {
    Set<Integer> covered = new HashSet<>(), incomplete = new HashSet<>();
    Set<String> seen = new HashSet<>();
    boolean asserted = false;
    for (JSONArray list : Arrays.asList(checks, live)) {
      for (int i = 0; i < list.length(); i++) {
        JSONObject step = list.getJSONObject(i);
        String op = step.getString("op");
        // Enabled controls are preconditions. They establish no result, even on a live screen.
        if (!op.matches("expect|absent|placed|bound|retained|tool|fixture|probe"))
          continue;
        String key = identity(step);
        String status = needsInstall ? "pendingInstall" : "planned";
        if (sample(op)) status = outcomes.getOrDefault(key + step.getString("value"), "notRun");
        boolean measured = status.equals("passed") || status.equals("planned");
        asserted |= measured;
        int n = step.optInt("criterion", size == 1 ? 1 : 0);
        if (n >= 1 && n <= size && seen.add(key)) {
          bindings.put(witness(step, n, status).put("scope", list == live ? "live" : "request"));
          (measured ? covered : incomplete).add(n);
        }
      }
    }
    if (size == 0 && !asserted) missing("No result assertion");
    covered.removeAll(incomplete);
    JSONArray gaps = new JSONArray();
    for (int i = 1; i <= size; i++) if (!covered.contains(i)) gaps.put(i);
    return gaps;
  }
}
