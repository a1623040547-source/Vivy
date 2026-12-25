package app.vivy.android;

import android.os.SystemClock;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

// Model calls may overlap. The UI, permission prompts, project edits and
// verification always belong to the foreground thread. Only the main thread
// may change ownership or publish a result.
final class ChatRequests {
  private final Main a;
  private final Map<String,NativeCodex> engines = new HashMap<>();

  void stopEngine(String thread) {
    NativeCodex core = engines.remove(thread);
    if (core != null) core.close();
  }
  private final ExecutorService pool = Executors.newFixedThreadPool(3);
  private final Map<String, Call> calls = new HashMap<>();
  private static final int MAX_PARKED = 4;
  private static final int EXTRA_REQUESTS = 4;

  ChatRequests(Main host) {
    a = host;
  }

  private final class Call {
    final String thread = a.thread, taskId = a.task.optString("taskId");
    final String receipt;
    final String goal = a.task.optString("requirement");
    final long base = a.versions.id;
    final long started = SystemClock.elapsedRealtime();
    final int step = a.steps;
    final PromptCache profile = a.tasks.cache;
    final Gateway transport = a.gateway.transport();
    final String revision = a.gateway.modelRevision();
    final AgentRuntime worker = a.agent;
    final boolean plain;
    final Images.Attachment media;
    int generation = a.generation;
    boolean parked, ready, waitingForUser;
    long received, detachedAttempt;
    volatile boolean cancelled;
    Gateway.Reply result;
    ModelFailure error;
    String firstIssue;
    Object prompt;
    int attempts;
    boolean repaired;

    Call(Images.Attachment attachment) {
      media = attachment;
      if (a.task.optInt("lastContextStep", -1) == step) firstIssue = "context_limit";
      JSONObject cp = a.task.optJSONObject("checkpoint");
      JSONArray results = cp == null ? null : cp.optJSONArray("results");
      receipt = results == null || results.length() == 0 ? "{}" : results.optString(results.length()-1, "{}");
      JSONObject work = cp == null ? null : cp.optJSONObject("work");
      plain =
          work != null
              && !work.optBoolean("active")
              && !work.optBoolean("outcomeReview") && !work.has("outcome")
              && !a.task.has("goalId")
              && !a.task.optBoolean("replying")
              && !a.task.has("originTaskId")
              && a.versions.changes().length() == 0;
    }

    boolean owns() {
      return thread.equals(a.thread)
          && taskId.equals(a.task.optString("taskId"))
          && generation == a.generation
          && a.agent == worker
          && !parked;
    }
  }

  void start(Object prompt, Images.Attachment media) throws Exception {
    if (calls.containsKey(a.thread)) throw new IOException("Another request owns this chat");
    Call c = new Call(media);
    c.prompt = prompt;
    calls.put(c.thread, c);
    submit(c);
  }

  private void submit(Call c) {
    if (c.cancelled || calls.get(c.thread) != c || a.isDestroyed()) return;
    c.received = 0;
    c.attempts++;
    if (c.owns()) TaskActivity.request(a, c.attempts, c.prompt.toString().length(), SystemClock.elapsedRealtime());
    else c.detachedAttempt = SystemClock.elapsedRealtime();
    String goal = c.goal;
    NativeCodex current = engines.get(c.thread);
    if (current != null && (!current.task.equals(c.taskId) || !current.active())) stopEngine(c.thread);
    NativeCodex core = engines.computeIfAbsent(c.thread, key -> new NativeCodex(a,c.taskId));
    pool.execute(
        () -> {
          if (c.cancelled) return;
          try {
            JSONObject result = new JSONObject(c.receipt);
            if (c.prompt instanceof JSONArray messages && messages.length() >= 4) {
              String latest=messages.getJSONObject(messages.length()-1).optString("content");
              int marker=latest.indexOf("Observation: ");
              if (marker>=0) result.put("observation",latest.substring(marker,Math.min(latest.length(),marker+6400)));
            }
            Gateway.Reply reply = core.decide(goal,result.toString(),
                observation -> c.transport.decide(observation,c.prompt,c.profile,c.media,c.revision));
            a.runOnUiThread(() -> receive(c, reply, null));
          } catch (Exception error) {
            a.runOnUiThread(() -> receive(c, null, error));
          }
        });
  }

  // A human step retains the same worker and model profile as an in-flight model call.
  void holdForUser() {
    if (!a.running || !a.busy || calls.containsKey(a.thread)) throw new IllegalStateException();
    Call c = new Call(null);
    c.waitingForUser = true;
    calls.put(c.thread, c);
    a.sessions.changed();
  }

  boolean waitingForUser() {
    Call c = calls.get(a.thread);
    return c != null && c.waitingForUser && c.owns();
  }

  void releaseUserStep() {
    if (!waitingForUser()) throw new IllegalStateException();
    calls.remove(a.thread);
    a.sessions.changed();
  }

  boolean canPark() {
    Call c = calls.get(a.thread);
    return c != null
        && c.owns()
        && (c.media == null || c.media.consumed)
        && a.running
        && a.busy
        && !a.hasCandidate()
        && calls.size() <= MAX_PARKED;
  }

  // Called after the conversation transfer has committed, while the old
  // worker is still attached. Detached workers have no usable command bridge.
  void leave(String previous) {
    Call c = calls.get(previous);
    if (c == null || c.worker != a.agent) return;
    c.parked = true;
    a.agent = null;
    a.running = false;
    a.busy = false;
  }

  String state(String thread) {
    Call c = calls.get(thread);
    return c == null ? null : c.waitingForUser ? "Waiting" : c.ready ? "Ready" : "Running";
  }

  AgentRuntime rejoin() throws Exception {
    Call c = calls.get(a.thread);
    if (c == null || !c.parked) return null;
    if (!c.taskId.equals(a.task.optString("taskId"))
        || c.base != a.versions.id
        || !c.revision.equals(c.transport.modelRevision())) {
      drop(a.thread);
      TurnStore.interrupted(a.versions, a.thread, a.task);
      return null;
    }
    a.gateway.join(c.transport);
    c.parked = false;
    c.generation = a.generation;
    a.running = a.busy = a.authorized = true;
    a.steps = a.task.optInt("steps");
    a.tasks.cache = c.profile;
    a.live.event("resumed", true);
    if (c.detachedAttempt != 0) {
      TaskActivity.request(a, c.attempts, c.prompt.toString().length(), c.detachedAttempt);
      c.detachedAttempt = 0;
    } else a.live.event("activity", a.task.optString("activity", "[]"));
    return c.worker;
  }

  boolean onScreenReady() {
    Call c = calls.get(a.thread);
    if (c == null || !c.owns()) return false;
    if (c.ready) deliver(c);
    return true;
  }

  private void receive(Call c, Gateway.Reply reply, Exception error) {
    if (c.cancelled || calls.get(c.thread) != c || a.isDestroyed()) return;
    c.received = SystemClock.elapsedRealtime();
    c.result = reply;
    c.error = error == null ? null : ModelFailure.classify(error);
    c.ready = true;
    if (c.owns()) {
      if (a.live.checked) deliver(c);
      return;
    }
    if (!c.parked) return;
    // A final text answer can be appended atomically without replaying
    // application scripts in a different chat. All other decisions, including
    // tools and clarifications, wait for the original worker and screen.
    JSONObject action = reply == null ? null : reply.action;
    if (c.plain
        && action != null
        && action.optString("op").matches("answer|chat")
        && action.opt("text") instanceof String
        && !action.optString("text").trim().isEmpty()
        && !action.optBoolean("cancel")
        && !action.optBoolean("unrelated")
        && c.revision.equals(c.transport.modelRevision())
        && c.base == a.versions.id
        && a.sessions.finishDetached(c.thread, c.taskId, "Answered", action.optString("text"), reply.usage)) {
      drop(c.thread);
    }
    a.sessions.changed();
  }

  private void report(Call c) throws JSONException {
    JSONObject report =
        new JSONObject()
            .put("code", c.error == null ? "ok" : c.error.code)
            .put("step", c.step)
            .put("attempts", c.attempts)
            .put("millis", SystemClock.elapsedRealtime() - c.started);
    if (c.error != null && c.error.http > 0) report.put("http", c.error.http);
    if (c.firstIssue != null)
      report.put(c.error == null ? "recoveredFrom" : "firstIssue", c.firstIssue);
    if (c.firstIssue != null && c.error == null) a.task.put("lastRecovery", report);
    a.task.put("callReport", report);
  }

  // Retry a failed model exchange only before any decision is dispatched.
  // Attachments have one-shot consent and cannot be replayed.
  private boolean retry(Call c) throws JSONException {
    ModelFailure problem = c.error;
    int retries = a.task.optInt("modelRetries");
    if (c.media != null
        || c.attempts >= 3
        || retries >= EXTRA_REQUESTS
        || c.base != a.versions.id
        || !c.revision.equals(c.transport.modelRevision())) return false;
    long delay = Math.max(problem.retryAfter, c.attempts == 1 ? 500 : 1500);
    if (delay > 5000) return false;
    if (problem.code.matches("empty|reasoning_only|tool_format|unsupported_tool|truncated|invalid_decision") && c.attempts<3) {
      if (problem.code.equals("tool_format") || c.attempts==2) c.profile.dialogue.textOnly=true;
      if (!c.repaired) c.prompt=problem.corrected(c.prompt);
      c.repaired=true;
    } else if (problem.needsRepair() && !c.repaired) {
      c.prompt = problem.corrected(c.prompt);
      c.repaired = true;
    } else if (!problem.temporary()) return false;
    if (c.firstIssue == null) c.firstIssue = problem.code;
    a.task.put("modelRetries", retries + 1);
    a.versions.put("task", a.task.toString());
    TaskActivity.mark(a, "retry", new JSONObject().put("reason", problem.code)
        .put("attempt", c.attempts + 1).put("delayMs", delay));
    c.ready = false;
    a.frame.postDelayed(
        () -> {
          if (c.cancelled || calls.get(c.thread) != c) return;
          if (c.base != a.versions.id || !c.revision.equals(c.transport.modelRevision()))
            receive(c, null, new ModelFailure("changed"));
          else submit(c);
        },
        delay);
    return true;
  }

  private boolean repack(Call c) throws JSONException {
    int count = a.task.optInt("contextRetryCount");
    if (!"context_limit".equals(c.error.code)
        || c.media != null
        || count >= 2
        || a.task.optInt("lastContextStep", -1) == c.step) return false;
    a.task
        .put("lastContextStep", c.step)
        .put("retryContextStep", c.step)
        .put("contextRetryCount", count + 1);
    a.versions.put("task", a.task.toString());
    a.agent.event(
        "contextOverflow", new JSONObject().put("code", c.error.code).put("step", c.step));
    return true;
  }

  private void deliver(Call c) {
    if (!c.owns() || !a.running || calls.get(c.thread) != c) return;
    if (!c.revision.equals(c.transport.modelRevision()) || c.base != a.versions.id)
      c.error = new ModelFailure("changed");
    try {
      JSONArray log = a.task.optJSONArray("activity");
      JSONObject last = log == null ? null : log.optJSONObject(log.length() - 1);
      if (last != null && "model".equals(last.optString("kind"))) {
        last.put("ms", Math.max(0, c.received - last.optLong("at", c.received)));
        if (c.error != null) last.put("reason", c.error.code);
      }
      report(c);
      if (c.error != null && retry(c)) return;
    } catch (JSONException invalid) {
      c.error = new ModelFailure("protocol");
    }
    calls.remove(c.thread);
    c.prompt = null;
    a.busy = false;
    if (c.error != null) {
      try {
        if (repack(c)) return;
      } catch (JSONException ignored) {
      }
      a.tasks.finishTask("Provider failed");
      if (a.hasCandidate()) a.clearCandidate();
      boolean zh = a.task.optString("requirement").matches("(?s).*[\\u3400-\\u9fff].*");
      String reason = c.error.describe(zh);
      if (c.media != null) reason += zh ? " 附件仅发送一次，重试时请重新选择。" : " Reattach the file to try again.";
      a.live.event("failed", reason);
      return;
    }
    try {
      try {
        c.profile.record(a, c.result.usage);
      } catch (Exception ignored) {
      }
      JSONObject decision = c.result.action;
      String op = decision.getString("op");
      if (!op.matches("[a-z][a-z0-9_]{0,47}")) throw new IOException();
      if (c.media != null && c.media.preview != null)
        a.outcomes.observed("attachment.send", c.media.source);
      a.task.getJSONArray("actions").put(op);
      String operation = op;
      if ("skill".equals(op) && decision.optString("namespace").matches("[a-z][a-z0-9_-]{0,47}")
          && decision.optString("action").matches("[a-z][a-z0-9_-]{0,47}"))
        operation += "." + decision.getString("namespace") + "." + decision.getString("action");
      a.task.put("inFlightOp", operation);
      TaskActivity.operation(a, operation.startsWith("skill.")
          ? operation : op, c.result.usage);
      a.agent.event("decision", decision);
    } catch (Exception invalid) {
      a.tasks.finishTask("Interrupted");
      boolean zh = a.task.optString("requirement").matches("(?s).*[\\u3400-\\u9fff].*");
      a.live.event("failed", zh ? "无法提交本次模型操作。" : "The model action could not be delivered.");
    }
  }

  void cancelCurrent() {
    Call c = calls.get(a.thread);
    if (c != null && !c.parked) drop(c.thread);
  }

  void drop(String thread) {
    stopEngine(thread);
    Call c = calls.remove(thread);
    if (c == null) return;
    if (c.waitingForUser) a.skills.abandon(thread);
    c.cancelled = true;
    c.transport.cancelled = true;
    if (c.parked) c.worker.destroy();
    HttpsURLConnection conn = c.transport.connection;
    if (conn != null) new Thread(conn::disconnect).start();
    a.sessions.changed();
  }

  void disconnect() {
    for (String thread:new ArrayList<>(calls.keySet())) {
      Call c=calls.get(thread);
      if (c.parked) {
        a.sessions.finishDetached(thread,c.taskId,"Interrupted",null);
        drop(thread);
      }
    }
    if (a.running && !a.task.optBoolean("manual")) {
      a.tasks.finishTask("Interrupted");
      a.tasks.cancel();
    }
  }

  void close() {
    for (String id : new ArrayList<>(calls.keySet())) drop(id);
    for (String id : new ArrayList<>(engines.keySet())) stopEngine(id);
    pool.shutdownNow();
  }
}
