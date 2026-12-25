package app.vivy.android;

import java.util.regex.Pattern;
import org.json.*;

// A saved snapshot is provisional until the actual foreground screen and
// worker start and independently pass their read-only acceptance checks.
final class Activation {
  private static final String STATUS = "Checking activation";
  private final Main a;
  private ChatScreen observing;
  private JSONArray previousConversation;
  private boolean repair;

  Activation(Main host) {
    a = host;
  }

  private boolean pending() {
    return a.task != null
        && STATUS.equals(a.task.optString("status"))
        && a.task.optLong("candidate") == a.versions.id;
  }

  private String text(String en, String zh) {
    return Pattern.compile("[\\u3400-\\u9fff]").matcher(a.task.optString("requirement")).find()
        ? zh
        : en;
  }

  void commit() throws Exception {
    Versions v = a.versions;
    previousConversation = new JSONArray(a.conversation.toString());
    long previous = v.id;
    v.db.beginTransaction();
    try {
      JSONArray paths = v.changes();
      String head = a.workspaces.approvedHead();
      v.save(v.draft, v.data, a.title, a.evidence, false, head);
      a.workspaces.recordRelease(v.id, head, paths);
      a.task.put("status", STATUS).put("previous", previous).put("candidate", v.id);
      v.put("task", a.task.toString());
      v.db.setTransactionSuccessful();
    } finally {
      v.db.endTransaction();
    }
    try {
      a.restart();
      a.busy = true;
    } catch (Exception error) {
      if (!failed("Could not launch this change")) throw error;
    }
  }

  boolean ready() {
    if (repair) {
      repair = false;
      a.busy = false;
      a.tasks.repair();
      return true;
    }
    if (!pending()) return false;
    if (observing != a.live) {
      observing = a.live;
      a.busy = true;
      ChatScreen current = a.live;
      a.frame.postOnAnimation(() -> observe(current, 16));
    }
    return true;
  }

  private void observe(ChatScreen current, int remaining) {
    if (a.live != current || !pending() || a.isDestroyed()) return;
    try {
      String error =
          current.pending()
              ? "settling"
              : CandidateChecks.failedObservation(current, a.task.optJSONArray("liveChecks"));
      if (!error.isEmpty() && remaining > 0) {
        a.frame.postDelayed(() -> observe(current, remaining - 1), 80);
        return;
      }
      if (!error.isEmpty()) {
        failed("After activation the current conversation failed " + error);
        return;
      }
      a.busy = false;
      a.evidence = "Live screen checked on snapshot " + a.versions.id;
      saveResult(true);
      a.versions.put("healthy", String.valueOf(a.versions.id));
      a.task.put("base", a.versions.id);
      String pending = a.outcomes.notice();
      a.workspaces.published(true, !pending.isEmpty());
      a.tasks.finishTask(pending.isEmpty() ? "Activated" : "Awaiting evidence");
      previousConversation = null;
      observing = null;
      // A status acknowledgement must not run app-defined message handlers
      // after their final observation and mutate the screen we just checked.
      a.message(
          pending.isEmpty()
              ? text("Applied. The current screen passed its checks.", "已应用，当前页面复查通过。")
              : text("Applied. ", "已应用。") + pending);
      a.tasks.ready();
    } catch (Exception error) {
      failed("Could not verify the active screen");
    }
  }

  private void saveResult(boolean ok) throws Exception {
    JSONArray pending = a.task.optJSONArray("pendingExternal");
    boolean incomplete = ok && (a.outcomes.missing() || pending != null && pending.length() > 0);
    JSONObject result =
        new JSONObject()
            .put("passed", ok && !incomplete)
            .put("pending", pending)
            .put("targets", a.task.optJSONObject("externalTargets"))
            .put("thread", a.thread)
            .put("stage", incomplete ? "awaitingEvidence" : "activeScreen")
            .put("version", a.versions.id)
            .put("evidence", a.evidence)
            .put("foregroundChecked", ok)
            .put("externalEffectsTested", false);
    JSONObject before = a.task.optJSONObject("verification");
    if (before != null) result.put("coverage", before.optJSONObject("coverage"));
    a.versions.put("last.activation", result.toString());
    a.task.put("verification", result);
    JSONObject checkpoint = a.task.optJSONObject("checkpoint");
    if (checkpoint != null) checkpoint.put("results", new JSONArray().put(result));
  }

  boolean failed(String reason) {
    if (!pending()) return false;
    try {
      a.busy = false;
      observing = null;
      Versions v = a.versions;
      String draft = v.live.toString();
      a.evidence =
          reason == null
              ? "Live verification failed"
              : reason.substring(0, Math.min(300, reason.length()));
      saveResult(false);
      int retries = a.task.optInt("activationRetries", 0);
      repair =
          retries < 2
              && a.workspaces.canRepair()
              && !a.task.optBoolean("manual")
              && a.steps < a.task.optInt("limit", 0)
              && android.os.SystemClock.elapsedRealtime() < a.deadline;
      v.db.beginTransaction();
      try {
        a.workspaces.published(false, false);
        v.restore(a.task.getLong("previous"));
        v.put("draft", draft);
        v.load();
        a.task.put("base", v.id).put("activationRetries", retries + 1);
        if (repair) a.workspaces.detachForRepair();
        a.tasks.finishTask("Paused");
        v.db.setTransactionSuccessful();
      } finally {
        v.db.endTransaction();
      }
      if (previousConversation != null) a.conversation = previousConversation;
      previousConversation = null;
      a.restart();
      a.busy = repair;
      a.live.event(
          "failed",
          text("Live checks failed. I restored the previous version.", "实际页面复查失败，已恢复上一版。"));
    } catch (Exception broken) {
      repair = false;
      a.busy = false;
      a.recover();
    }
    return true;
  }
}
