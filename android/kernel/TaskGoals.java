package app.vivy.android;

import org.json.*;

/** The active conversation owns its unfinished outcome. It carries context, never grants. */
final class TaskGoals {
  private static final String KEY = "goal.open";
  private TaskGoals() {}

  private static String brief(String text) {
    String clean = text.replaceAll("(?i)(?:sk-|Bearer\\s+|data:)\\S+", "[redacted]").trim();
    return clean.substring(0, Math.min(560, clean.length()));
  }

  static JSONObject pending(Main a) throws JSONException {
    JSONObject goal = new JSONObject(a.versions.get(KEY, "{}"));
    if (!a.thread.equals(goal.optString("thread")) || goal.optString("id").isEmpty()) return null;
    String taskId = goal.optString("taskId");
    if (goal.has("target")) {
      if (!AppIdentity.VIVY.equals(goal.optString("target"))) return null;
      JSONObject receipt = UpgradeJournal.receipt(a, taskId);
      if (receipt != null && goal.optString("target").equals(receipt.optString("target"))) {
        if (receipt.optBoolean("installed")) return null;
        goal.put("status", receipt.optString("status"))
            .put("progress", brief(receipt.optString("detail")));
      }
    }
    if ("Running".equals(goal.optString("status")) &&
        (!a.running || !taskId.equals(a.task.optString("taskId"))))
      goal.put("status", "Interrupted");
    goal.put("sourceChanged", goal.optLong("base") != a.versions.id ||
        goal.optLong("build") != a.versions.code);
    return goal;
  }

  static void bind(Main a, String goal, String kind, String resumeId) throws JSONException {
    JSONObject t = a.task;
    if (t.has("projectId") || !a.thread.equals(t.optString("thread"))) return;
    if (!resumeId.isEmpty()) {
      JSONObject prior = pending(a);
      if (prior == null || !resumeId.equals(prior.optString("id")))
        throw new JSONException("Stale task reference");
      if ("delivery".equals(kind)) {
        if (prior.has("target")) t.put("goalTarget",prior.getString("target"));
        if (prior.has("install")) t.put("goalInstall",prior.getBoolean("install"));
      }
      t.put("goalId", resumeId);
    }
    if (!t.has("goalId")) t.put("goalId", t.getString("taskId"));
    JSONObject origin = t.optJSONObject("deliveryOrigin");
    if ("delivery".equals(kind) && origin != null && !t.has("goalTarget") && AppIdentity.VIVY.equals(origin.optString("target"))) {
      t.put("goalTarget",origin.optString("target"));
      if (origin.has("install")) t.put("goalInstall",origin.getBoolean("install"));
    }
    t.put("goalText", brief(goal)).put("goalKind", kind).put("objective",brief(goal));
    save(a, "Running");
  }

  static void checkpoint(Main a, JSONObject cp) throws JSONException {
    JSONObject w = cp.optJSONObject("work");
    if (a.task.has("projectId") || a.task.optBoolean("draftQuestion") || w == null) return;
    JSONObject outcome = w.optJSONObject("outcome");
    if (outcome != null) {
      bind(a, cp.optString("goal"), outcome.optString("kind", "action"),
          outcome.optString("resumeId"));
    } else if (w.optBoolean("active") && w.optJSONArray("criteria") != null &&
        w.optJSONArray("criteria").length() > 0 && !w.optBoolean("suggested")) {
      bind(a, cp.optString("goal"), "development", "");
    }
  }

  static void save(Main a, String status) throws JSONException {
    JSONObject t = a.task;
    if (t.has("projectId") || !a.thread.equals(t.optString("thread"))) return;
    String id = t.optString("goalId");
    if (id.isEmpty()) return;
    if (status.matches("Answered|Waiting") && t.optBoolean("sideQuestion")) return;
    if (status.matches("Completed|Activated|Cancelled|Declined|Closed|Exported|Review required")) {
      if (id.equals(new JSONObject(a.versions.get(KEY, "{}")).optString("id")))
        a.versions.put(KEY, "{}");
      return;
    }
    JSONObject cp = t.optJSONObject("checkpoint");
    JSONObject work = cp == null ? null : cp.optJSONObject("work");
    JSONObject failure = cp == null ? null : cp.optJSONObject("failure");
    String progress = t.optString("summary", "");
    if (progress.isEmpty() && failure != null) progress = failure.optString("reason");
    if (progress.isEmpty() && !"Running".equals(status)) progress = a.evidence;
    if ("delivery".equals(t.optString("goalKind")) && t.has("distributionTarget")) {
      t.put("goalTarget",t.optString("distributionTarget")).put("goalInstall",!t.optBoolean("exportOnly"));
    }
    JSONObject record = new JSONObject().put("id", id).put("thread", a.thread)
        .put("taskId", t.getString("taskId")).put("goal", t.optString("goalText"))
        .put("kind", t.optString("goalKind")).put("status", status)
        .put("base", t.optLong("base")).put("build", a.versions.code)
        .put("target", t.opt("goalTarget")).put("install",t.opt("goalInstall"))
        .put("action", t.optString("lastDelivery","").split("/")[0])
        .put("progress", brief(progress == null ? "" : progress));
    if (work != null && work.optJSONArray("steps") != null &&
        work.getJSONArray("steps").toString().length() <= 1200) record.put("steps", work.getJSONArray("steps"));
    a.versions.put(KEY, record.toString());
  }

  static void cancel(Main a, String id) throws JSONException {
    JSONObject goal = pending(a);
    if (goal != null && id.equals(goal.optString("id"))) a.versions.put(KEY, "{}");
  }
}
