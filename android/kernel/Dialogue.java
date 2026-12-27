package app.vivy.android;

import org.json.*;

// A question can be pending before a single file has been edited. Keep the
// conversational handoff separate from the explicit "resume a draft" tool.
final class Dialogue {
  private final Main a;

  Dialogue(Main host) {
    a = host;
  }

  JSONObject reply(String text) throws Exception {
    String raw = a.versions.get("dialogue", "");
    JSONObject pending;
    if (!raw.isEmpty()) pending = new JSONObject(raw);
    else {
      // Pre-19 installations kept only the last task and a shortened summary.
      JSONObject prior = a.task;
      if (!"Waiting".equals(prior.optString("status")) || prior.optBoolean("manual")) return null;
      pending =
          new JSONObject()
              .put("thread", prior.optString("thread"))
              .put("taskId", prior.optString("taskId"))
              .put("base", prior.optLong("base"))
              .put("goal", prior.optString("requirement"))
              .put("question", prior.optString("summary"));
    }
    if (!a.thread.equals(pending.optString("thread"))) return null;
    boolean stale = pending.optLong("base") != a.versions.id;
    if (stale && pending.optJSONObject("draft") != null) {
      WorkspaceLedger.rebase(a.versions, pending);
      stale = false;
    }
    JSONObject draft = pending.optJSONObject("draft");
    String branch = pending.optString("branch", "");
    pending.remove("draft");
    pending.remove("branch");
    if (stale || draft == null) a.versions.setDraft(a.versions.live, "");
    else a.versions.setDraft(draft, branch);
    return pending.put("stale", stale).put("hasDraft", !stale && draft != null).put("reply", text);
  }

  void end(JSONObject request, String status) throws Exception {
    if (a.task.optBoolean("manual")) return;
    JSONObject cp = request.optJSONObject("checkpoint");
    if (cp != null && cp.toString().length() <= 22000 && !cp.optString("goal").isEmpty())
      a.task.put("checkpoint", cp);
    cp = a.task.optJSONObject("checkpoint");
    if (a.task.optBoolean("replying") && request.optBoolean("preserveDialogue"))
      a.task.put("sideQuestion", true);
    JSONObject plan = request.optJSONObject("suggestion");
    if (plan != null
        && "Completed".equals(status)
        && !request.optBoolean("propose")
        && plan.toString().length() <= 3200)
      a.task.put("nextPlan", plan.put("seq", a.sessions.count() + 1));
    if ("Waiting".equals(status)) {
      JSONObject pending =
          new JSONObject()
              .put("thread", a.thread)
              .put("taskId", a.task.optString("originTaskId", a.task.getString("taskId")))
              .put("base", a.versions.id)
              .put(
                  "goal",
                  cp == null
                      ? a.task.optString("requirement")
                      : cp.optString("goal", a.task.optString("requirement")))
              .put("objective", a.task.optString("objective", a.task.optString("requirement")))
              .put("contracts", a.task.optJSONArray("contracts"))
              .put("question", request.getString("summary"));
      if (cp != null)
        for (String key : new String[] {"replies", "work", "acceptance"})
          if (cp.has(key)) pending.put(key, cp.get(key));
      if (a.versions.changes().length() > 0 || !a.versions.branch.isEmpty())
        pending.put("draft", a.versions.draft).put("branch", a.versions.branch);
      WorkspaceLedger.inherit(pending, a.task);
      a.versions.put("dialogue", pending.toString());
    } else if (a.task.optBoolean("replying") && !request.optBoolean("preserveDialogue")) clear();
  }

  void clear() {
    a.versions.put("dialogue", "");
  }
}
