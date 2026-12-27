package app.vivy.android;

import java.util.*;
import org.json.*;

// Scenario data is never committed. Static checks, the worker self-test and these
// fresh / conversational checks are separate from the final live observation.
final class CandidateChecks {
  private final Main a;
  private final JSONArray requested, liveChecks;
  private final List<String> files = new ArrayList<>();
  private final Map<String, JSONObject> suites = new LinkedHashMap<>();
  private JSONArray actions;
  private String suite = "request";
  private int cursor, index, total;
  private boolean started, done, active, observing, probing;
  JSONArray thread = new JSONArray();
  private JSONObject clean, beforeReload;

  CandidateChecks(Main host, JSONArray steps) throws Exception {
    a = host;
    requested = actions = steps == null ? new JSONArray() : steps;
    liveChecks = new JSONArray(a.task.optString("liveChecks", "[]"));
    QualityPlan plan = Objects.requireNonNull(a.verification.plan);
    suites.putAll(a.verification.suites);
    files.addAll(suites.keySet());
    plan.bindTools("request", requested);
    for (String group : files) plan.bindTools(group, suites.get(group).getJSONArray("checks"));
    validate(actions, false);
    validate(liveChecks, true);
  }

  static void validateSuite(JSONObject suite, boolean inherited) throws Exception {
    JSONArray checks = suite.getJSONArray("checks");
    validate(checks, false);
    JSONArray foreground =
        suite.has("liveChecks") ? suite.getJSONArray("liveChecks") : new JSONArray();
    validate(foreground, true);
    if (!assertsResult(checks) && !(inherited && assertsResult(foreground)))
      throw new IllegalArgumentException("Missing result assertion");
  }

  static Map<String, JSONObject> inherit(JSONArray list) throws Exception {
    Map<String, JSONObject> suites = new LinkedHashMap<>();
    if (list == null) return suites;
    if (list.length() > 16 || list.toString().length() > 96000)
      throw new IllegalArgumentException(
          "Split this merge into smaller groups of verification suites.");
    for (int i = 0; i < list.length(); i++) {
      JSONObject suite = list.getJSONObject(i);
      validateSuite(suite, true);
      suites.put("inherited " + (i + 1), suite);
    }
    return suites;
  }

  static List<String> validateProject(JSONObject source) throws Exception {
    List<String> files = new ArrayList<>();
    for (Iterator<String> it = source.keys(); it.hasNext(); ) {
      String path = it.next();
      if (!path.startsWith("application/tests/") || !path.endsWith(".json") || path.endsWith("/.skill/skills.json")) continue;
      files.add(path);
      if (files.size() > 10) throw new IllegalArgumentException("Use at most ten test groups");
      try {
        validateSuite(new JSONObject(source.getString(path)), false);
      } catch (Exception invalid) {
        throw new IllegalArgumentException(path + " " + invalid.getMessage());
      }
    }
    Collections.sort(files);
    return files;
  }

  static void validate(JSONArray actions, boolean readOnly) throws Exception {
    if (actions.length() > (readOnly ? 48 : 24) || actions.toString().length() > 12000)
      throw new IllegalArgumentException("Too many test steps");
    int reloads = 0;
    for (int i = 0; i < actions.length(); i++) {
      JSONObject step = actions.getJSONObject(i);
      String op = step.getString("op");
      if (!readOnly && TrialEvidence.sample(op)) {
        TrialEvidence.validate(step);
        continue;
      }
      if (!op.matches("expect|absent|visible|actionable|placed|bound")
          && (readOnly || !op.matches("click|input|restart|exchange|retained|tool")))
        throw new IllegalArgumentException("Unsupported check " + op);
      if (op.equals("placed")
          && !step.optString("placement")
              .matches("composerStart|composerEnd|composerAbove|top|home|bottom"))
        throw new IllegalArgumentException("placed requires a placement from the screen roots");
      // The installed APK may not yet implement a new native binding. The target
      // checks actual registration and actionability when matching the assertion.
      if (op.equals("bound")
          && (!(step.opt("operation") instanceof String)
              || step.optString("operation").trim().isEmpty()
              || step.optString("operation").length() > 128))
        throw new IllegalArgumentException("bound requires an operation name");
      if (op.equals("tool") && !step.optString("selector").matches("[a-z][a-zA-Z0-9_.]{0,63}"))
        throw new IllegalArgumentException("tool requires a registered operation name as selector");
      if ("retained".equals(op)
          && (reloads == 0 || !step.optString("selector").matches("[a-zA-Z_][a-zA-Z0-9_-]{0,47}")))
        throw new IllegalArgumentException("retained needs a data key after restart");
      if (op.equals("restart") && ++reloads > 3)
        throw new IllegalArgumentException("Too many restarts");
      if (!op.matches("restart|exchange")
          && (step.getString("selector").length() > 200 || id(step).isEmpty()))
        throw new IllegalArgumentException("Invalid selector");
      if (op.equals("expect") && !step.has("value") && step.optString("text").isEmpty())
        throw new IllegalArgumentException("expect needs text or value");
      if (step.has("scope") && !step.optString("scope").equals("empty"))
        throw new IllegalArgumentException(
            "Only intentionally empty-screen checks use scope=empty");
    }
  }

  static boolean assertsResult(JSONArray steps) {
    for (int i = 0; i < steps.length(); i++)
      if (steps
          .optJSONObject(i)
          .optString("op")
          .matches("expect|visible|absent|actionable|placed|bound|retained|tool|fixture|probe"))
        return true;
    return false;
  }

  private static String id(JSONObject step) {
    return step.optString("selector").replaceFirst("^#", "");
  }

  static boolean matches(ChatScreen screen, JSONObject step) throws Exception {
    String key = id(step);
    switch (step.getString("op")) {
      case "absent":
        return !screen.visibleNow(key);
      case "visible":
        return screen.visibleNow(key);
      case "actionable":
        return screen.actionable(key);
      case "placed":
        return screen.placed(key, step.getString("placement"));
      case "bound":
        int row = key.indexOf('[');
        ScreenSpec.Component node =
            screen.getSpec().getCustom().get(row < 0 ? key : key.substring(0, row));
        return node != null
            && "native".equals(node.getKind())
            && node.getValue().equals(step.getString("operation"))
            && Features.supports(node.getValue())
            && screen.actionable(key);
      case "expect":
        return screen.matchesText(key,step);
      default:
        return false;
    }
  }

  static String failedObservation(ChatScreen screen, JSONArray steps) throws Exception {
    if (steps != null)
      for (int i = 0; i < steps.length(); i++) {
        JSONObject step = steps.getJSONObject(i);
        if (!matches(screen, step)) return step.getString("op") + " " + id(step);
      }
    return "";
  }

  // A button with an empty event handler still exposes OnClick in Compose.
  // For a new, moved or changed local action, require a change after a real
  // semantic click. Network/intent controls must never be invoked in a trial.
  private final Set<String> effectsNeeded = new LinkedHashSet<>();
  private final Set<Integer> changedAssertions = new HashSet<>();
  private String lastClick;

  private void observeBeforeClick(ChatScreen view, String key) throws Exception {
    lastClick = key;
    changedAssertions.clear();
    if (!effectsNeeded.contains(key)) return;
    for (int n = cursor + 1; n < actions.length(); n++) {
      JSONObject check = actions.getJSONObject(n);
      String op = check.optString("op");
      // Restart can reset state even when the click handler did nothing.
      if (op.matches("click|exchange|input|restart")) break;
      if (!op.equals("tool") && !TrialEvidence.sample(op) && !matches(view, check))
        changedAssertions.add(n);
    }
  }

  private void requireLiveEntry(String key, String op, String placement) throws Exception {
    for (int i = 0; i < liveChecks.length(); i++) {
      JSONObject step = liveChecks.getJSONObject(i);
      if (id(step).equals(key)
          && op.equals(step.optString("op"))
          && (placement == null || placement.equals(step.optString("placement")))) return;
    }
    JSONObject step = new JSONObject().put("op", op).put("selector", key);
    if (placement != null) step.put("placement", placement);
    liveChecks.put(step);
  }

  private void requireEntries() throws Exception {
    a.outcomes.requireLive(requested, liveChecks);
    ScreenSpec live = a.live.getSpec(), candidate = a.preview.getSpec();
    Set<String> old = new HashSet<>(Arrays.asList(a.live.entryIds()));
    // All local buttons share update.js. Pure label and style changes in the
    // layout preserve the existing handler and do not invalidate other actions.
    boolean handlersChanged =
        !Objects.equals(a.versions.live.opt(Behavior.PATH), a.versions.draft.opt(Behavior.PATH));
    for (String key : a.preview.entryIds()) {
      ScreenSpec.Component node = candidate.getCustom().get(key);
      ScreenSpec.Component before = live.getCustom().get(key);
      String placement = candidate.getPlacements().get(key);
      boolean moved = before != null && !Objects.equals(placement, live.getPlacements().get(key));
      boolean changed =
          !old.contains(key)
              || moved
              || before == null
              || !node.getKind().equals(before.getKind())
              || !node.getValue().equals(before.getValue())
              || !node.getArgs().toString().equals(before.getArgs().toString())
              || !node.getVisibleWhen().equals(before.getVisibleWhen());
      boolean local =
          node.getKind().equals("button")
              || node.getKind().equals("native")
                  && node.getValue().matches("describe|model[.]info");
      if (local && (changed || handlersChanged)) effectsNeeded.add(key);

      boolean emptyOnly = false, tested = false;
      for (int i = 0; i < requested.length(); i++) {
        JSONObject step = requested.getJSONObject(i);
        if (key.equals(id(step))) {
          tested = true;
          if ("empty".equals(step.optString("scope"))
              && step.optString("op").matches("visible|actionable|expect|placed|bound"))
            emptyOnly = true;
        }
      }
      if (emptyOnly || (!changed && !tested)) continue;
      requireLiveEntry(key, "actionable", null);
      if (moved && !"home".equals(placement)) requireLiveEntry(key, "placed", placement);
    }
  }

  static void mergeLiveChecks(JSONArray live, Collection<JSONObject> suites) throws Exception {
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < live.length(); i++) seen.add(live.getJSONObject(i).toString());
    for (JSONObject spec : suites) {
      JSONArray extra = spec.optJSONArray("liveChecks");
      if (extra == null) continue;
      for (int i = 0; i < extra.length(); i++) {
        JSONObject step = extra.getJSONObject(i);
        if (seen.add(step.toString())) live.put(step);
      }
    }
    validate(live, true);
  }

  void ready() {
    if (done || probing || a.checks != this) return;
    if (!started) {
      started = true;
      try {
        clean = new JSONObject(a.versions.data.toString());
        requireEntries();
        mergeLiveChecks(liveChecks, suites.values());
        QualityPlan plan = a.verification.plan;
        if (plan.needsProbe()) {
          checkTools(plan);
          return;
        }
      } catch (Exception ex) {
        fail("Invalid entry checks. " + ex.getMessage());
        return;
      }
    }
    later();
  }

  private void checkTools(QualityPlan plan) {
    AgentWorker worker = a.probe;
    probing = true;
    Runnable expired =
        () -> {
          if (probing && !done && a.checks == this && a.probe == worker && a.running)
            fail("Tool contract probe timed out");
        };
    a.frame.postDelayed(expired, 5000);
    worker.checkTools(
        plan.probeScript(),
        result -> {
          a.frame.removeCallbacks(expired);
          if (done
              || a.checks != this
              || a.probe != worker
              || !a.running
              || a.verification.plan != plan) return;
          probing = false;
          try {
            plan.verifyProbe(result);
            a.verification.toolsChecked = true;
            later();
          } catch (Exception invalid) {
            fail(
                "Tool contract failed. "
                    + (invalid instanceof IllegalArgumentException
                        ? invalid.getMessage()
                        : "Invalid registry response"));
          }
        });
  }

  // A behavior update can outlive the click that triggered it. Wait for the
  // isolate queue and at least two layout frames before reading semantics.
  private void later() {
    if (done || a.checks != this || !a.running) return;
    a.frame.postOnAnimation(() -> a.frame.postOnAnimation(this::next));
  }

  private void reload(boolean reset) throws Exception {
    a.remove(a.preview);
    // Emulate the same JSON round trip as saved app data. Values never
    // enter the live database or the worker's verification report.
    beforeReload = reset ? null : new JSONObject(a.versions.trial.toString());
    a.versions.trial = new JSONObject((reset ? clean : beforeReload).toString());
    thread = active ? new JSONArray(a.conversation.toString()) : new JSONArray();
    if (active && thread.length() == 0)
      thread.put(new JSONObject().put("role", "user").put("text", "Test conversation"));
    a.preview = new ChatScreen(a, a.versions.draft, true);
    a.preview.start();
  }

  // Try changed local actions with a clean data copy, never an intent, a provider or a system
  // control.
  // A visible effect is an observation. It cannot satisfy an unrelated acceptance criterion.
  private final Set<String> explored = new LinkedHashSet<>();
  private String exploring, before;

  private String stateOf(ChatScreen view) {
    return new JSONArray()
        .put(view.getBindings())
        .put(view.data())
        .put(view.getDraft())
        .put(view.getMessages())
        .put(view.outline())
        .toString();
  }

  private boolean explore() throws Exception {
    if (explored.size() >= 4) return false;
    for (String key : effectsNeeded) {
      ScreenSpec.Component node = a.preview.getSpec().getCustom().get(key);
      if (node == null || !"button".equals(node.getKind()) || !explored.add(key)) continue;
      exploring = key;
      suite = "automatic click " + key;
      actions = new JSONArray();
      reload(true);
      return true;
    }
    return false;
  }

  private void exploreStep(ChatScreen view) throws Exception {
    if (before == null) {
      if (view.actionable(exploring)) {
        before = stateOf(view);
        if (view.test(new JSONObject().put("op", "click").put("selector", exploring))) {
          cursor++;
          total++;
          later();
          return;
        }
      }
      suite += " unavailable";
    } else if (!before.equals(stateOf(view))) {
      effectsNeeded.remove(exploring);
      suite += " effect observed";
    } else suite += " no observable effect";
    before = exploring = null;
    advance();
  }

  private void advance() throws Exception {
    if (!observing) a.verification.record(suite, cursor);
    changedAssertions.clear();
    lastClick = null;
    cursor = 0;
    if (index < files.size()) {
      suite = files.get(index++);
      JSONObject spec = suites.get(suite);
      actions = spec.getJSONArray("checks");
      reload(true);
    } else if (!active) {
      if (explore()) return;
      active = true;
      suite = "activeConversation";
      actions = liveChecks;
      a.task.put("liveChecks", liveChecks);
      reload(true);
    } else {
      for (String key : effectsNeeded) a.verification.missing("Interaction result " + key);
      if (thread.length() == 0) {
        fail(
            "Startup cleared the active conversation. Preserve messages when loading the new"
                + " screen.");
        return;
      }
      if (!a.preview.visibleNow("requirement") || !a.preview.visibleNow("run")) {
        fail("Current conversation hides its composer. Check the layout and panel state.");
        return;
      }
      // Audits and checks on a newly installed APK also inspect the real
      // foreground. A running task disables actions, so allow Compose to settle
      // in its idle state, keeping the task lock until the observation finishes.
      boolean foreground =
          a.task.optBoolean("auditing") || "Checking update".equals(a.task.optString("status"));
      if (foreground) {
        if (!observing) {
          observing = true;
          actions = new JSONArray();
          a.live.event("cancel", true);
          later();
          return;
        }
        String error = a.live.pending() ? "pending updates" : failedObservation(a.live, liveChecks);
        if (!error.isEmpty()) {
          if (++attempts < 10) {
            later();
            return;
          }
          fail("Actual foreground check failed: " + error);
          return;
        }
        a.verification.record("foreground", liveChecks.length());
        total += liveChecks.length();
        if (a.task.optBoolean("auditing")) a.live.event("resumed", true);
      }
      done = true;
      a.versions.trial = clean;
      a.valid = true;
      a.busy = false;
      a.evidence =
          "Project, worker and "
              + files.size()
              + " regression groups passed. "
              + total
              + " steps checked across fresh and active conversations."
              + (foreground ? " Actual foreground checked." : "")
              + " External effects were not run.";
      a.tasks.tested();
    }
  }

  private int attempts;

  private void next() {
    if (done || a.checks != this || !a.running || a.preview == null) return;
    ChatScreen view = a.preview;
    if (view.pending() || !view.checked) {
      later();
      return;
    }
    try {
      if (exploring != null) {
        exploreStep(view);
        return;
      }
      if (cursor == actions.length()) {
        advance();
        return;
      }
      JSONObject step = actions.getJSONObject(cursor);
      String op = step.getString("op");
      if (TrialEvidence.sample(op)) {
        // Already compared on the I/O executor, never interpreted as a UI selector.
        cursor++;
        later();
        return;
      }
      if (op.equals("restart")) {
        changedAssertions.clear();
        lastClick = null;
        cursor++;
        total++;
        reload(false);
        return;
      }
      if (op.equals("retained")) {
        String key = id(step);
        if (beforeReload == null
            || beforeReload.isNull(key)
            || Objects.equals(beforeReload.optString(key), clean.optString(key))
            || !beforeReload.optString(key).equals(view.data().optString(key))
            || beforeReload.get(key).getClass() != view.data().get(key).getClass()) {
          fail(
              "retained "
                  + key
                  + " needs a changed application data key surviving restart. UI labels and"
                  + " temporary bindings do not persist.");
          return;
        }
        cursor++;
        total++;
        later();
        return;
      }
      if (op.equals("tool")) {
        if (!a.verification.toolsChecked || !a.verification.plan.requiresTool(id(step))) {
          fail("Tool has no verified registry evidence: " + id(step));
          return;
        }
      } else if (op.equals("exchange")) {
        view.event("begin", step.optString("user"));
        view.event("answer", step.optString("assistant"));
      } else if (op.matches("input|click")) {
        if ("click".equals(op)) observeBeforeClick(view, id(step));
        if (!view.actionable(id(step)) || !view.test(step)) {
          fail("Unavailable " + op + " target " + id(step));
          return;
        }
      } else if (!matches(view, step)) {
        if (++attempts < 5) {
          later();
          return;
        }
        String hint =
            active
                ? " Home only renders with no messages. Move persistent actions to Top or Bottom."
                    + " Check clipping, conditions and overlap."
                : "";
        String expected =
            op.equals("placed")
                ? " in " + step.optString("placement")
                : op.equals("bound") ? " to " + step.optString("operation") : "";
        fail(op + " " + id(step) + expected + " failed." + hint);
        return;
      }
      if (changedAssertions.contains(cursor)) effectsNeeded.remove(lastClick);
      attempts = 0;
      cursor++;
      total++;
      later();
    } catch (Exception ex) {
      fail("Unsupported or unsafe preview operation. " + ex.getClass().getSimpleName());
    }
  }

  private void fail(String message) {
    done = true;
    if (observing && a.task.optBoolean("auditing")) a.live.event("resumed", true);
    a.evidence = suite + " step " + (cursor + 1) + ": " + message;
    a.clearCandidate();
    a.tasks.tested();
  }
}
