package app.vivy.android;

import java.util.*;
import org.json.*;

// One verification run belongs to exactly one immutable candidate and one task.
// Never reuse a pass after a patch, an interrupted run, or a different APK.
final class Verification {
  final Main a;
  private JSONObject source;
  private String owner;
  private long base;
  QualityPlan plan;
  boolean toolsChecked;
  private JSONObject project, syntax;
  private TrialEvidence trials;
  private TrialReview review;
  final Map<String, JSONObject> suites = new LinkedHashMap<>();
  private JSONArray runs = new JSONArray();

  Verification(Main host) {
    a = host;
  }

  void invalidate() {
    inspectedTree = inspectedReport = null;
    project = syntax = source = null;
    plan = null;
    toolsChecked = false;
    trials = null;
    review = null;
    suites.clear();
    a.task.remove("criteriaGaps");
    a.task.remove("unobserved");
    runs = new JSONArray();
    a.task.remove("verification");
    a.task.remove("requestLiveChecks");
    a.task.remove("pendingExternal");
    a.task.remove("externalTargets");
    a.task.remove("liveChecks");
    a.task.remove("checks");
    a.task.remove("selectors");
    a.task.remove("testedCriteria");
  }

  private String inspectedTree, inspectedReport;
  private long inspectedBase = -1;
  private int inspectedGeneration = -1;

  private JSONObject preflight() throws Exception {
    String tree = a.versions.get("draft", "");
    if (!tree.isEmpty() && inspectedGeneration == a.generation && inspectedBase == a.versions.id
        && tree.equals(inspectedTree)) return new JSONObject(inspectedReport);
    JSONObject fresh = ProjectVerifier.inspect(a);
    inspectedTree = tree;
    inspectedBase = a.versions.id;
    inspectedGeneration = a.generation;
    inspectedReport = fresh.toString();
    return fresh;
  }

  JSONObject report() throws Exception {
    boolean same = mounted() && project != null;
    JSONObject report = same ? new JSONObject(project.toString()) : preflight();
    JSONArray pending = report.getJSONArray("pending");
    JSONObject result = a.task.optJSONObject("verification");
    for (int i = pending.length() - 1; i >= 0; i--) {
      String step = pending.getString(i);
      if (same && "toolContracts".equals(step) && toolsChecked) pending.remove(i);
      else if (same
          && syntax != null
          && "scriptSyntax".equals(step)
          && syntax.getJSONArray("pending").length() == 0) pending.remove(i);
      else if (same && result != null && result.optBoolean("passed")) {
        String stage = result.optString("stage");
        if (("runtimePreview".equals(step) && !stage.equals("nativeBuild"))
            || ("liveVerification".equals(step) && result.optBoolean("foregroundChecked"))
            || ("nativeBuild".equals(step) && stage.equals("nativeBuild"))) pending.remove(i);
      }
    }
    return new JSONObject()
        .put("project", report)
        .put("outcomes", a.outcomes.report())
        .put("scripts", same ? syntax : null)
        .put("outline", a.live.outline())
        .put("preview", a.preview == null ? new JSONArray() : a.preview.outline())
        .put("changed", a.versions.changes())
        .put("hasConversation", a.conversation.length() > 0)
        .put("verification", a.task.optJSONObject("verification"))
        .put("lastActivation", new JSONObject(a.versions.get("last.activation", "{}")));
  }

  void record(String suite, int count) throws Exception {
    runs.put(new JSONObject().put("suite", suite).put("steps", count));
  }

  JSONObject details() throws Exception {
    return details(a.valid);
  }

  JSONObject details(boolean successful) throws Exception {
    return new JSONObject()
        .put("baseVersion", base)
        .put("hostBuild", a.versions.code)
        .put("revision", a.versions.get("draft", ""))
        .put("agentReplay", syntax == null ? null : syntax.optJSONObject("agentReplay"))
        .put("scenarios", runs)
        .put("quality", plan == null ? null : plan.summary())
        .put(
            "toolContracts",
            toolsChecked
                ? "passed"
                : plan != null && plan.needsProbe() ? "pending" : "not requested")
        .put("outcomes", a.outcomes.report())
        .put("sourcePage", a.task.optJSONObject("sourcePage"))
        .put("externalEffectsTested", false)
        .put("criteria", a.task.optJSONArray("testedCriteria"))
        .put("gaps", a.task.optJSONArray("criteriaGaps"))
        .put("unobserved", a.task.optJSONArray("unobserved"))
        .put("witnesses", trials == null ? new JSONArray() : trials.witnesses(successful))
        .put("probes", trials == null ? new JSONArray() : trials.results)
        .put("preflight", project != null && project.optBoolean("passed"))
        .put(
            "syntax",
            syntax == null
                ? "not run"
                : syntax.optJSONArray("pending") != null
                        && syntax.optJSONArray("pending").length() > 0
                    ? "partial"
                    : syntax.optBoolean("passed") ? "passed" : "failed");
  }

  void reviewed(JSONObject result) throws Exception {
    if (review != null && mounted()) review.finish(a, result);
  }

  private JSONArray criteria() {
    if (review != null) return review.criteria();
    if ((a.task.optBoolean("distribute") || UpgradeJournal.checking(a))
        && a.task.optJSONArray("installedCriteria") != null)
      return a.task.optJSONArray("installedCriteria");
    JSONObject checkpoint = a.task.optJSONObject("checkpoint");
    JSONObject work = checkpoint == null ? null : checkpoint.optJSONObject("work");
    JSONArray criteria = work == null ? null : work.optJSONArray("criteria");
    return criteria == null ? new JSONArray() : criteria;
  }

  private boolean mounted() {
    return source != null
        && source == a.versions.draft
        && base == a.versions.id
        && owner.equals(a.task.optString("taskId"))
        && a.thread.equals(a.task.optString("thread"));
  }

  boolean coversPlan() {
    return mounted()
        && plan != null
        && (!plan.needsProbe() || toolsChecked || a.buildsApk())
        && criteria().toString().equals(a.task.optString("testedCriteria", ""));
  }

  boolean readyForActivation() {
    JSONObject result = a.task.optJSONObject("verification");
    return coversPlan() && result != null && result.optBoolean("passed")
        && result.optBoolean("targetTested") && !result.optBoolean("requiresInstall", true)
        && "runtimePreview".equals(result.optString("stage")) && a.outcomes.notice().isEmpty();
  }

  void missing(String item) throws JSONException {
    trials.missing(item);
    a.task.put("unobserved", trials.missing());
  }

  private void planTrials(JSONArray checks, boolean nativeBuild) throws Exception {
    JSONArray goals = criteria();
    if (goals.length() > 8) throw new IllegalArgumentException("Use at most eight criteria");
    a.task.put("testedCriteria", new JSONArray(goals.toString()));
    trials = new TrialEvidence(source, nativeBuild);
    trials.add("request", checks);
    for (Map.Entry<String, String> old : plan.previousTests.entrySet()) {
      JSONObject saved = new JSONObject(old.getValue());
      CandidateChecks.validateSuite(saved, false);
      suites.put("baseline " + old.getKey(), saved);
    }
    for (String path : CandidateChecks.validateProject(source))
      suites.put(path, new JSONObject(source.getString(path)));
    suites.putAll(CandidateChecks.inherit(a.workspaces.suites()));
    for (Map.Entry<String, JSONObject> entry : suites.entrySet())
      trials.add(entry.getKey(), entry.getValue().getJSONArray("checks"));
  }

  // Resolve before planning tests so the immutable, reviewed revision includes every hash.
  private void lockLibraries(JSONObject spec, JSONArray selectors, JSONArray actions, JSONArray live) {
    int generation = a.generation;
    JSONObject draft = source, task = a.task;
    String prior = a.versions.live.optString(MavenGraph.PATH);
    a.live.event("progress",a.outcomes.chinese() ? "正在解析原生依赖…" : "Resolving libraries…");
    a.io.execute(() -> {
      String lock = null, problem = null;
      try {
        lock = MavenGraph.resolve(a.getNoBackupFilesDir(),prior,spec);
      } catch (Exception error) {
        problem = error.getClass().getSimpleName() + ": " + error.getMessage();
      }
      String resolved = lock, diagnostic = problem;
      a.runOnUiThread(() -> {
        if (!a.running || a.isDestroyed() || generation!=a.generation || task!=a.task) return;
        a.busy = false;
        try {
          if (!mounted() || draft!=a.versions.draft || resolved==null) {
            fail(diagnostic==null ? "Workspace changed" : diagnostic);
            return;
          }
          Distribution.checkTarget(a);
          a.versions.apply(new JSONObject().put(MavenGraph.PATH,resolved));
          start(selectors,actions,live);
        } catch (Exception e) { fail("Dependency build: "+e.getMessage()); }
      });
    });
  }

  void start(JSONArray selectors, JSONArray actions, JSONArray live) throws Exception {
    if (a.busy || a.hasCandidate()) throw new IllegalStateException();
    invalidate();
    final JSONObject draft = a.versions.draft;
    source = draft;
    base = a.versions.id;
    owner = a.task.optString("taskId");
    int generation = a.generation;
    a.valid = false;
    a.busy = true;
    a.evidence = "Checking project";
    try {
      if (draft.has(MavenGraph.PATH) && !UpgradeJournal.checking(a)
          && !draft.getString(MavenGraph.PATH).equals(a.versions.live.optString(MavenGraph.PATH))) {
        JSONObject spec = new JSONObject(draft.getString(MavenGraph.PATH));
        if (!spec.has("sha256")) {
          lockLibraries(spec,selectors,actions,live);
          return;
        }
      }
      a.task
          .put("checks", actions == null ? new JSONArray() : actions)
          .put("selectors", selectors)
          .put("requestLiveChecks", live == null ? new JSONArray() : new JSONArray(live.toString()))
          .put("liveChecks", live == null ? new JSONArray() : live);
      if (a.task.optBoolean("auditing") && a.task.optBoolean("reviewPending"))
        review = new TrialReview(a);
      if (a.buildsApk()) a.task.put("qualityBase", a.versions.id);
      project = ProjectVerifier.inspect(a, this);
      if (!project.optBoolean("passed")) {
        fail(problem(project));
        return;
      }
      CandidateChecks.validate(a.task.getJSONArray("checks"), false);
      CandidateChecks.validate(a.task.getJSONArray("liveChecks"), true);
      planTrials(a.task.getJSONArray("checks"), a.buildsApk());
      if (!a.task.optBoolean("auditing"))
        a.outcomes.enforce(a.task.getJSONArray("checks"), a.task.getJSONArray("liveChecks"));
      a.versions.put("task", a.task.toString());
    } catch (Exception invalid) {
      fail("Project check failed. " + String.valueOf(invalid.getMessage()));
      return;
    }
    final TrialEvidence trial = trials;
    final JSONObject installed = a.versions.live;
    final boolean checkInstalled = UpgradeJournal.checking(a);
    a.io.execute(
        () -> {
          try {
            JSONObject result = ProjectVerifier.scripts(a.local, draft);
            AgentReplay.verify(a.local, a.versions.seed, installed, draft, result, checkInstalled);
            String failure = result.optBoolean("passed") ? trial.run(a, generation) : null;
            a.runOnUiThread(
                () -> {
                  if (!current(draft, generation) || trial != trials) return;
                  syntax = result;
                  if (!syntax.optBoolean("passed")) {
                    fail(problem(syntax));
                    return;
                  }
                  try {
                    if (result.getJSONArray("pending").length() > 0)
                      trial.missing("Script checks unavailable");
                    a.task.put(
                        "criteriaGaps",
                        trial.gaps(
                            criteria().length(),
                            a.task.getJSONArray("checks"),
                            a.task.getJSONArray("requestLiveChecks")));
                    a.task.put("unobserved", trial.missing());
                  } catch (Exception badPlan) {
                    fail("Invalid trial plan");
                    return;
                  }
                  if (failure != null) {
                    fail(failure);
                    return;
                  }
                  a.busy = false;
                  if (a.buildsApk()) a.builder.check();
                  else a.execute(selectors, actions);
                });
          } catch (Exception failure) {
            a.runOnUiThread(
                () -> {
                  if (current(draft, generation))
                    fail(
                        "Project script check could not run. "
                            + failure.getClass().getSimpleName());
                });
          }
        });
  }

  private boolean current(JSONObject draft, int generation) {
    return a.generation == generation && a.running && a.busy && source == draft && mounted();
  }

  private String problem(JSONObject report) {
    JSONArray errors = report.optJSONArray("errors");
    if (errors == null || errors.length() == 0) return "Project verification failed.";
    String text = errors.optString(0, "Project verification failed.");
    return text.substring(0, Math.min(480, text.length()));
  }

  private void fail(String reason) {
    a.valid = false;
    a.busy = false;
    a.evidence = reason;
    a.tasks.tested();
  }
}
