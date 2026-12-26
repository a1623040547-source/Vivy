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
  private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> new Thread(() -> {
    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
    r.run();
  }, "VivyModel"));
  private final Map<String, Call> calls = new HashMap<>();
  private static final int MAX_PARKED = 4;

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
    final AgentWorker worker = a.agent;
    final boolean plain;
    final Images.Attachment media;
    int generation = a.generation;
    boolean parked, ready, waitingForUser;
    long received, detachedAttempt;
    volatile boolean cancelled;
    Gateway.Reply result, undispatched;
    ModelFailure error;
    String firstIssue;
    Object prompt;
    int attempts, repairs;
    long recoveryStarted = -1;
    Object originalPrompt;

    Call(Images.Attachment attachment, String observation) {
      media = attachment;
      if (a.task.optInt("lastContextStep", -1) == step) firstIssue = "context_limit";
      JSONObject cp = a.task.optJSONObject("checkpoint");
      receipt = observation;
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

  void start(Object prompt, Images.Attachment media, String observation) throws Exception {
    if (calls.containsKey(a.thread)) throw new IOException("Another request owns this chat");
    if (observation.length() > 16000) throw new IOException();
    Call c = new Call(media,observation);
    c.originalPrompt = c.prompt = prompt;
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
            Gateway.Reply reply = core.decide(goal,c.receipt,
                observation -> {
                  // The adapter consumes the last receipt once. A broken core pipe after
                  // generation must revalidate this decision, never generate a second one.
                  if (c.undispatched == null)
                    c.undispatched = c.transport.decide(observation,c.prompt,c.profile,c.media,c.revision);
                  return c.undispatched;
                }, text -> a.runOnUiThread(() -> {
                  if (!c.cancelled && calls.get(c.thread)==c && c.owns()) TaskActivity.note(a,text);
                }));
            a.runOnUiThread(() -> receive(c, reply, null));
          } catch (Exception error) {
            a.runOnUiThread(() -> receive(c, null, error));
          }
        });
  }

  // A human step retains the same worker and model profile as an in-flight model call.
  void holdForUser() {
    if (!a.running || !a.busy || calls.containsKey(a.thread)) throw new IllegalStateException();
    Call c = new Call(null,"{}");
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

  // Saved instance state identifies one already checkpointed model wait.
  // No connection material, request body or tool arguments enter the Bundle.
  private String waitId() {
    try {
      JSONArray identity = new JSONArray().put(a.versions.code).put(a.versions.id)
          .put(a.thread).put(a.task.getString("taskId")).put(a.task.getInt("steps"))
          .put(a.gateway.modelRevision());
      return Gateway.hash(identity.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    } catch (Exception invalid) { return ""; }
  }

  String recreation() {
    Call c=calls.get(a.thread);
    if (c==null || !c.owns() || !a.running || !a.busy || c.media!=null || c.waitingForUser
        || a.hasCandidate() || a.task.optBoolean("sentMedia") || a.task.optBoolean("manual")
        || a.task.has("distributionTarget") || a.task.has("inFlightOp")
        || !a.task.has("checkpoint") || c.recoveryStarted>=0
        || !c.revision.equals(a.gateway.modelRevision()) || c.base!=a.versions.id) return null;
    return waitId();
  }

  boolean restoring(String saved) {
    return saved!=null && !saved.isEmpty() && "Interrupted".equals(a.task.optString("status"))
        && a.task.has("checkpoint") && !a.task.has("inFlightOp") && !a.task.optBoolean("userStopped")
        && !a.task.has("distributionTarget") && !a.task.optBoolean("sentMedia")
        && saved.equals(waitId());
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

  AgentWorker rejoin() throws Exception {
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
    } else a.live.publishActivity();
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
    if (c.media != null
        || ("unsupported_tool".equals(problem.code) && !c.profile.dialogue.retryAllowed())
        || ("unsupported_tool".equals(problem.code) && problem.code.equals(c.firstIssue))
        || c.base != a.versions.id
        || !c.revision.equals(c.transport.modelRevision())) return false;
    long now = SystemClock.elapsedRealtime();
    if (c.recoveryStarted < 0) c.recoveryStarted = now;
    long delay = Math.max(problem.retryAfter, 500L << Math.min(c.attempts - 1, 6));
    if (delay > 300_000L - (now - c.recoveryStarted)) return false;
    if (problem.needsRepair()) {
      if (++c.repairs > 2) return false;
      boolean tools = !"gemini".equals(c.profile.family);
      c.prompt=problem.corrected(c.originalPrompt,tools);
    } else if (!problem.temporary()) return false;
    if (c.firstIssue == null) c.firstIssue = problem.code;
    a.task.put("modelRetries", a.task.optInt("modelRetries")+1);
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
        || a.task.optInt("lastContextStep", -1) == c.step) return false;
    a.task
        .put("lastContextStep", c.step)
        .put("retryContextStep", c.step)
        .put("contextRetryCount", count + 1);
    c.profile.dialogue.compact();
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
    c.originalPrompt = c.prompt = null;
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
          ? operation : op, c.result.usage, decision);
      a.tasks.checkpoint(() -> {
        a.busy = false;
        a.agent.event("decision", decision);
      });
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
