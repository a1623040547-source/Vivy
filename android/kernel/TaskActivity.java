package app.vivy.android;

import android.os.SystemClock;
import java.util.regex.Pattern;
import org.json.*;

/** Main-thread adapter for a single turn's timeline, counters and redacted diagnostics. */
final class TaskActivity {
  private static final Pattern PRIVATE = Pattern.compile(
      "(?i)(?:authorization|cookie|password|passphrase|secret|api[ _.\\-]?key|bearer\\s|"
          + "token\\s*[:=]|密码|密钥|验证码|令牌|sk-|gh[pousr]_|github_pat_|data:|://|"
          + "[a-z0-9._%+-]+@[a-z0-9.-]+|[a-z0-9+/_=-]{32,}|\\d{9,}|[{}<>])");

  private static long now() {
    return SystemClock.elapsedRealtime();
  }

  static void mark(Main a, String kind) {
    mark(a, kind, new JSONObject());
  }

  static void mark(Main a, String kind, JSONObject row) {
    if (a.task == null || !a.running) return;
    try {
      TaskTrace.append(a.task, a.steps, kind, row, row.optLong("at", now()));
      if((kind.equals("prepare") || kind.equals("resume")) && a.task.optBoolean("roomForeground"))
        SessionLog.of(a).roomDispatch(a.task);
      if(kind.matches("build|install|resume|retry|prepare|handoff"))
        SessionLog.of(a).event(switch(kind){case "resume"->"recovery";case "prepare"->"turn";
          case "handoff"->"checkpoint"; default->kind;},"start","","",0,a.steps,0,0);
      if(kind.equals("prepare")&&!a.task.has("installedReceipt"))
        SessionLog.of(a).event("assessment","start","","active",0,0,0,0);
      if (a.live != null) a.live.publishActivity();
    } catch (Exception ignored) {
      // A diagnostic must never cause a retry of a model or tool call.
    }
  }

  static void request(Main a, int attempt, int chars, long at) {
    try {
      mark(a, "model", new JSONObject().put("attempt", attempt).put("chars", chars).put("at", at));
    } catch (JSONException ignored) {}
  }

  private static void usage(JSONObject task, JSONObject sample) throws JSONException {
    JSONObject row = TaskTrace.last(task.optJSONArray("activity"));
    if (row != null && "model".equals(row.optString("kind")))
      TaskTrace.counters(sample, row, "inputTokens", "outputTokens", "hitTokens", "providerMs", "coordinationMs");
  }

  static void operation(Main a, String op, JSONObject sample, JSONObject decision) {
    try {
      usage(a.task, sample);
      JSONObject row = new JSONObject().put("op", op);
      String path = decision.optString("path");
      if (path.length() <= 200 && path.matches("(android|application)/[A-Za-z0-9_./-]+") && !path.contains("..")) {
        row.put("file", path);
        if (decision.has("start") || decision.has("end"))
          row.put("range", decision.optInt("start",1) + "–" + decision.optString("end",""));
      }
      if ("batch".equals(op) && decision.optJSONArray("actions") != null)
        row.put("count", decision.getJSONArray("actions").length());
      mark(a, "tool", row);
    } catch (JSONException ignored) {}
  }

  // Attach only fixed diagnostic codes to the current operation, never
  // compiler output, received documents, or strings returned by a model.
  static void result(Main a, String code, JSONObject metrics) {
    if (a.task == null) return;
    try {
      JSONObject row = TaskTrace.last(a.task.optJSONArray("activity"));
      if (row == null || row.has("code") || row.optInt("step") != a.steps) return;
      if (metrics != null && "tool".equals(row.optString("kind")))
        TaskTrace.counters(metrics,row,"sourceChars","savedFiles","matched","sameAs");
      switch (code) {
        case "question_review": case "blocker_review":
          TaskTrace.problem(row, code, 0, true);
          break;
        case "operation_failed": case "check_failed":
          TaskTrace.problem(row, code, 0, false);
          break;
      }
    } catch (JSONException ignored) {}
  }

  static void skillResult(Main a, JSONObject result) {
    try {
      JSONObject row = TaskTrace.last(a.task.optJSONArray("activity"));
      if (row == null || !row.optString("module").startsWith("Skill")) return;
      if (!result.optBoolean("ok")) {
        String code = result.optString("code", "failed");
        TaskTrace.problem(row, code, result.optInt("http"), code.matches("declined|partial|stale"));
      } else if (result.optBoolean("truncated"))
        TaskTrace.problem(row, "truncated", result.optInt("http"), true);
    } catch (JSONException ignored) {}
  }

  private static JSONObject outcome(String result) throws JSONException {
    JSONObject end = new JSONObject();
    switch (result) {
      case "Failed": TaskTrace.problem(end, "failed", 0, false); break;
      case "Provider failed": TaskTrace.problem(end, "provider_failed", 0, false); break;
      case "Interrupted": TaskTrace.problem(end, "interrupted", 0, true); break;
      case "Paused": TaskTrace.problem(end, "paused", 0, true); break;
      case "Cancelled": case "Declined": end.put("code", "cancelled"); break;
      case "Waiting": end.put("code", "waiting"); break;
      case "Completed": case "Answered": end.put("code", "completed"); break;
    }
    return end;
  }

  static void finish(Main a, String result) {
    try {
      JSONObject row = outcome(result);
      if ("Transferred".equals(result))
        row.put("destination", a.task.optString("destination"))
            .put("destinationPath", a.task.optString("destinationPath"));
      JSONObject cp = a.task == null ? null : a.task.optJSONObject("checkpoint");
      JSONObject stop = cp == null ? null : cp.optJSONObject("stop");
      if (stop != null && ("Paused".equals(result) || "Failed".equals(result))) {
        String cause = stop.optString("cause");
        if (cause.matches("stalled|budget|repeated|failures|dispatch|diagnostic|unconfirmed|blocked"))
          row.put("code", cause);
      }
      JSONObject error=a.task.optJSONObject("providerError");
      if(result.equals("Provider failed") && error!=null) {
        row.put("failure",error);
        TaskTrace.problem(row,error.optString("code"),error.optInt("http"),false);
      }
      row.put("scope",SessionLog.of(a).project);
      mark(a, "end", row);
      if(!a.task.has("installedReceipt")&&!result.matches("Activated|Awaiting evidence|Checking update"))
        SessionLog.of(a).event("assessment","end","",switch(result){
          case "Cancelled","Declined"->"cancelled";
          case "Failed","Provider failed"->"failed";
          default->"pending";
        },0,0,0,0);
      terminal(SessionLog.of(a),result,row,a.steps);
    } catch (JSONException ignored) {}
  }

  static void terminal(SessionLog scope,String result,JSONObject row,int steps) {
    try{
      if(row==null)row=outcome(result);
      scope.event("turn",result.matches("Failed|Provider failed|Interrupted")?"error":
          result.matches("Cancelled|Declined")?"cancelled":"end","",row.optString("code"),row.optInt("http"),steps,0,0,-1,-1,
          new JSONObject().put("answeredOnly","Answered".equals(result)));
    }catch(JSONException ignored){}
  }

  static void detached(JSONObject task, String status, JSONObject sample,SessionLog scope) {
    try {
      usage(task, sample);
      TaskTrace.append(task, task.optInt("steps"), "end", outcome(status).put("scope",scope.project), now());
    } catch (Exception ignored) {}
  }

  // Compact tool labels stay in the timeline. Public Core messages have their own rows.
  static void note(Main a, String text) {
    if (!a.running || a.task == null || text == null) return;
    try {
      String clean = text.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").trim();
      if (clean.isEmpty() || PRIVATE.matcher(clean).find()) return;
      if (clean.codePointCount(0, clean.length()) > 180)
        clean = clean.substring(0, clean.offsetByCodePoints(0, 179)) + "…";
      JSONArray log = a.task.optJSONArray("activity");
      JSONObject active = TaskTrace.last(log);
      if (active == null) return;
      for (int i = log.length() - 2; i >= 0; i--) {
        JSONObject previous = log.optJSONObject(i);
        if (previous != null && previous.has("note")) {
          if (clean.equals(previous.optString("note"))) return;
          break;
        }
      }
      JSONObject note = new JSONObject().put("kind", "note").put("note", clean)
          .put("runId", active.optInt("runId", 1)).put("step", a.steps).put("ms", 0);
      log.put(log.length() - 1, note).put(active);
      if (log.length() > TaskTrace.LIMIT) log.remove(0);
      // Persist with the next checkpoint. No additional synchronous disk write per update.
      if (a.live != null) a.live.publishActivity();
    } catch (Exception ignored) {}
  }

  static JSONArray export(JSONArray input) {
    try {
      return TaskTrace.export(input);
    } catch (Exception ignored) {
      return new JSONArray();
    }
  }

  static JSONObject summary(JSONObject task) throws JSONException {
    JSONArray log = task.optJSONArray("activity");
    if (log == null) return null;
    long wait = 0;
    int attempts = 0;
    JSONArray recent = new JSONArray();
    for (int i = 0; i < log.length(); i++) {
      JSONObject r = log.optJSONObject(i);
      if (r == null || "note".equals(r.optString("kind"))) continue;
      if ("model".equals(r.optString("kind"))) {
        attempts++;
        wait += r.optLong("ms");
      }
      if (i >= log.length() - 6) {
        JSONObject copy = new JSONObject().put("kind", r.optString("kind"));
        TaskTrace.counters(r, copy, "step", "ms", "attempt", "inputTokens");
        if (r.has("op")) copy.put("op", r.optString("op"));
        if (!copy.has("ms")) copy.put("ms", Math.max(0, now() - r.optLong("at", now())));
        recent.put(copy);
      }
    }
    return new JSONObject().put("recent", recent).put("windowRequests", attempts)
        .put("windowWaitMs", wait).put("retries", task.optInt("modelRetries"));
  }
}
