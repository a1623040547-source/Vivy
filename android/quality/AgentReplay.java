package app.vivy.android;

import java.util.*;
import org.json.*;

// The reference scenario comes from the installed APK. A candidate cannot
// replace the test by editing its own replay tool. No host bridge is injected.
final class AgentReplay {
  private static final String MANIFEST = "application/worker.json";

  private static final String CASES = "application/intelligence/replay.json";

  // The worker checks native file presence. Compilation and change detection use full bodies.
  static JSONObject snapshot(JSONObject candidate) throws Exception {
    JSONObject worker = new JSONObject().put(MANIFEST, candidate.getString(MANIFEST));
    for (String path : (Iterable<String>) candidate::keys) {
      if (!path.startsWith("application/skills/")) continue;
      boolean nativeCode = path.contains("/native/") && (path.endsWith(".kt") || path.endsWith(".java"));
      worker.put(path, nativeCode ? "" : candidate.getString(path));
    }
    JSONArray modules = new JSONArray(candidate.getString(MANIFEST));
    for (int i = 0; i < modules.length(); i++) {
      String path = "application/" + modules.getString(i);
      worker.put(path, candidate.getString(path));
    }
    return new JSONObject().put("source", worker);
  }

  static void verify(
      LocalRuntime runtime,
      String seed,
      JSONObject installed,
      JSONObject candidate,
      JSONObject result, boolean checkInstalled)
      throws Exception {
    if (!result.optBoolean("passed")) return;
    boolean changed = !Objects.equals(installed.opt(MANIFEST), candidate.opt(MANIFEST));
    changed |= !Objects.equals(installed.opt(CASES),candidate.opt(CASES));
    JSONArray modules = new JSONArray(candidate.getString(MANIFEST));
    for (int i = 0; i < modules.length(); i++) {
      String path = "application/" + modules.getString(i);
      changed |= !Objects.equals(installed.opt(path), candidate.opt(path));
    }
    Set<String> paths = new HashSet<>();
    installed.keys().forEachRemaining(paths::add);
    candidate.keys().forEachRemaining(paths::add);
    for (String path : paths) {
      if (!path.startsWith("application/skills/")) continue;
      changed |= !Objects.equals(installed.opt(path), candidate.opt(path));
    }
    if (!changed && !checkInstalled) return;
    try {
      JSONObject reference = new JSONObject(seed);
      String harness = reference.getString("application/intelligence/replay.js");
      String input = snapshot(candidate).toString();
      String run =
          "(()=>{"
              + harness
              + "\n;return replayCandidate(JSON.parse("
              + JSONObject.quote(input)
              + "))})()";
      JSONObject report = new JSONObject(runtime.evaluate(run));
      JSONArray expected = new JSONArray(reference.getString(CASES));
      if (expected.length() == 0 || !report.optBoolean("passed")
          || !expected.toString().equals(report.getJSONArray("cases").toString()))
        throw new IllegalArgumentException("Incomplete replay");
      result.put("agentReplay", report);
      result.getJSONArray("checks").put("agentReplay");
    } catch (UnsupportedOperationException unavailable) {
      result.getJSONArray("pending").put("agentReplay");
    } catch (Exception error) {
      String msg = String.valueOf(error.getMessage());
      result
          .put("passed", false)
          .getJSONArray("errors")
          .put("Agent replay failed. " + msg.substring(0, Math.min(220, msg.length())));
    }
  }
}
