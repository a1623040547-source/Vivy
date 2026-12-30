package app.vivy.android;

import java.util.regex.Pattern;
import org.json.*;

/**
 * Timed events are owned by turn_runs(thread, job). The last event carries the running
 * totals. Evicting old detail and resuming in a new process do not reset these counters.
 * No new database or independent transcript is needed.
 */
final class TaskTrace {
  private TaskTrace() {}

  static final int LIMIT = 96;
  private static final Pattern KINDS = Pattern.compile(
      "prepare|compress|resume|repair|progress|observe|review|inspect|edit|test|model|retry|tool"
          + "|handoff|build|package|install|end|repositories|compare|publish|query|request");
  private static final Pattern CODES = Pattern.compile(
      "continuation|tool_pair|core_start|core_receipt|core_request|core_response|core_event|image_input_unsupported|model_unavailable|tools_unsupported|tool_format|reasoning_only|core_timeout|core_closed|auth|timeout|context_limit|plan_limit|plan_background|plan_unavailable|quota|rate_limit|unavailable|service|network|tls|io|protocol|configuration"
          + "|rpc_binding|rpc_rejected|rpc_unknown|rpc_connect|rpc_stream_connect|rpc_stream_lost|rpc_stream_exhausted|turn_failed|turn_interrupted|turn_invalid|turn_empty|invalid_decision|truncated|empty|empty_plan|unsupported_tool|changed|incomplete_stream|response_limit"
          + "|refusal|delivery_unknown|unconfirmed|partial|declined|skipped|invalid|unsupported|stale|api|failed|interrupted"
          + "|check_failed|operation_failed|question_review|blocker_review|stalled|budget|repeated"
          + "|failures|dispatch|diagnostic|blocked|cancelled|paused|waiting|completed|provider_failed|unknown");
  private static final Pattern ACTIONS = Pattern.compile(
      "android_shell|git_diff|git_grep|apply_patch|export_apk|install_update|read|search|list|stat|write|edit|patch|remove|batch|project|verify|build|deliver|execute"
          + "|inspect|run|history|capabilities|answer|finish|clarify|blocked|plan|goal|resume|skill"
          + "|config|memory|knowledge|document|provider|invoke|image|screenshot|agent_test");
  private static final Pattern MODULES = Pattern.compile(
      "Agent\\.(Session|Goal|Controller|Context|Recovery|Permission)|Model\\.Gateway|Tool\\.Runtime"
          + "|Build|Verification|Workspace|Skill");
  private static final String[] METRICS = {
    "executionMs", "providerMs", "coordinationMs", "elapsedMs", "modelMs", "toolMs", "prepareMs", "requests", "retries", "compressions",
    "errors", "pauseReviews", "inputTokens", "outputTokens", "hitTokens", "cacheInputTokens",
    "inputsReported", "outputsReported", "hitsReported"
  };

  private static String module(JSONObject task, String kind, String op) {
    switch (kind) {
      case "model": return "Model.Gateway";
      case "prepare": case "compress": return "Agent.Context";
      case "resume": case "repair": case "retry": return "Agent.Recovery";
      case "end": return "Agent.Session";
      case "handoff": return "Agent.Permission";
      case "test": case "review": case "observe": return "Verification";
      case "inspect": case "edit": return "Workspace";
      case "build": case "package": case "install": return "Build";
      case "progress": return "Agent.Controller";
      case "tool":
        if (op.matches("plan|goal|acceptance")) return "Agent.Goal";
        if (op.matches("answer|chat|finish|clarify|blocked")) return "Agent.Controller";
        if (op.matches("build|deliver")) return "Build";
        if (op.matches("verify|agent_test|execute")) return "Verification";
        if (op.matches("read|write|patch|edit|search|remove|stat|list|diff|project")) return "Workspace";
        if (!op.startsWith("skill.")) return "Tool.Runtime";
        break;
      default: op = task.optString("inFlightOp");
    }
    String[] parts = op.split("\\.", 3);
    JSONObject installed = task.optJSONObject("skillBindings");
    return parts.length == 3 && parts[0].equals("skill") && installed != null && installed.has(parts[1])
        ? "Skill." + parts[1] : "Skill";
  }

  static void problem(JSONObject row, String code, int http, boolean warning) throws JSONException {
    row.put("level", warning ? "WARN" : "ERROR");
    row.put("code", CODES.matcher(code).matches() ? code : "unknown");
    if (http >= 100 && http < 600) row.put("http", http);
  }

  private static void add(JSONObject t, String key, long n) throws JSONException {
    t.put(key, t.optLong(key) + n);
  }

  private static void started(JSONObject t, JSONObject row) throws JSONException {
    switch (row.optString("kind")) {
      case "model": add(t, "requests", 1); break;
      case "retry": add(t, "retries", 1); break;
      case "compress": add(t, "compressions", 1); break;
      case "end":
        if ("ERROR".equals(row.optString("level"))) add(t, "errors", 1);
        break;
    }
  }

  static String bucket(JSONObject row) {
    String kind = row.optString("kind");
    if (kind.equals("model")) return "modelMs";
    if (kind.equals("prepare") || kind.equals("compress")) return "prepareMs";
    if (kind.matches("end|resume|retry|handoff|note|progress")
        || row.optString("module").startsWith("Agent.")) return "otherMs";
    return "toolMs";
  }

  private static void closed(JSONObject t, JSONObject row) throws JSONException {
    long ms = row.optLong("ms");
    String kind = row.optString("kind");
    add(t, "elapsedMs", ms);
    // Non-overlapping measurements only. Pauses, permissions, ambiguous
    // native tools and pre-instrumentation time stay unattributed.
    if (kind.equals("model")) {
      long provider=row.optLong("providerMs"), coordination=row.optLong("coordinationMs");
      if (provider>=0 && coordination>=0 && provider<=ms && coordination<=ms-provider) {
        add(t,"providerMs",provider);
        add(t,"coordinationMs",coordination);
      }
    } else if (kind.matches("build|package|test|inspect|edit|compress") ||
        kind.equals("tool") && row.optString("op").matches("read|write|patch|search|list|diff|stat|edit|remove")) {
      add(t,"executionMs",ms);
    } else if (kind.equals("tool") && row.optString("op").matches("skill[.]web[.](search|fetch|open|wait)")) {
      add(t,"providerMs",ms);
    }
    if (!kind.equals("end") && row.optString("level").equals("ERROR")) add(t, "errors", 1);
    if ("question_review".equals(row.optString("code")) || "blocker_review".equals(row.optString("code")))
      add(t, "pauseReviews", 1);
    String bucket = bucket(row);
    if (!bucket.equals("otherMs")) add(t, bucket, ms);
    if ("model".equals(kind)) {
      if (row.has("inputTokens")) {
        add(t, "inputTokens", row.optLong("inputTokens"));
        add(t, "inputsReported", 1);
      }
      if (row.has("outputTokens")) {
        add(t, "outputTokens", row.optLong("outputTokens"));
        add(t, "outputsReported", 1);
      }
      if (row.has("hitTokens") && row.has("inputTokens")) {
        add(t, "hitTokens", row.optLong("hitTokens"));
        add(t, "cacheInputTokens", row.optLong("inputTokens"));
        add(t, "hitsReported", 1);
      }
    }
  }

  static JSONObject last(JSONArray log) {
    return log == null ? null : log.optJSONObject(log.length() - 1);
  }

  static void append(JSONObject task, int step, String kind, JSONObject row, long time)
      throws JSONException {
    JSONArray log = task.optJSONArray("activity");
    if (log == null) task.put("activity", log = new JSONArray());
    JSONObject prev = last(log);
    JSONObject totals = prev == null ? null : prev.optJSONObject("totals");
    if (totals == null) {
      totals = new JSONObject();
      // Older installations only have the rolling window.
      for (int i = 0; i < log.length(); i++) {
        JSONObject item = log.optJSONObject(i);
        if (item == null) continue;
        started(totals, item);
        if (item != prev) closed(totals, item);
      }
    }
    int run = prev == null ? 1 : prev.optInt("runId", 1);
    if (prev != null) {
      if (kind.equals("resume")) run++;
      if (!prev.has("ms")) {
        long duration = kind.equals("resume") ? 0 : Math.max(0, time - prev.optLong("at", time));
        prev.put("ms", duration);
      }
      if ("model".equals(prev.optString("kind")) && prev.has("reason")) {
        JSONObject call = task.optJSONObject("callReport");
        problem(prev, prev.optString("reason"), call == null ? 0 : call.optInt("http"),
            kind.equals("retry") || kind.equals("compress"));
      }
      closed(totals, prev);
      prev.remove("totals");
    }
    if (!KINDS.matcher(kind).matches()) kind = "progress";
    row.put("kind", kind).put("step", step).put("at", time).put("runId", run)
        .put("module", module(task, kind, row.optString("op")));
    if (!row.has("level"))
      row.put("level", switch (kind) {
        case "prepare", "progress" -> "TRACE";
        case "inspect", "observe" -> "DEBUG";
        case "retry", "repair", "compress" -> "WARN";
        default -> "INFO";
      });
    if (kind.equals("handoff") || kind.equals("end")) row.put("ms", 0);
    started(totals, row);
    row.put("totals", totals);
    log.put(row);
    while (log.length() > LIMIT) log.remove(0);
  }

  // Deliberately copy only known counters, fixed event codes and host-defined labels.
  // Imported turns and future fields are untrusted even when they are displayable locally.
  static JSONArray export(JSONArray input) throws JSONException {
    JSONArray out = new JSONArray();
    JSONObject totals = null;
    for (int i = 0; i < input.length(); i++) {
      JSONObject row = input.optJSONObject(i);
      if (row == null) continue;
      if (row.optJSONObject("totals") != null) totals = row.optJSONObject("totals");
      String kind = row.optString("kind");
      if (!KINDS.matcher(kind).matches()) continue;
      JSONObject entry = new JSONObject().put("kind", kind);
      String op = row.optString("op");
      if (ACTIONS.matcher(op).matches()) entry.put("op", op);
      String mod = row.optString("module");
      if (mod.startsWith("Skill.")) mod = "Skill";
      if (MODULES.matcher(mod).matches()) entry.put("module", mod);
      String severity = row.optString("level");
      if (severity.matches("TRACE|DEBUG|INFO|WARN|ERROR|FATAL")) entry.put("level", severity);
      String code = row.optString("code");
      if (CODES.matcher(code).matches()) entry.put("code", code);
      counters(row, entry, "step", "runId", "ms", "attempt", "delayMs", "chars", "http",
          "inputTokens", "outputTokens", "hitTokens");
      out.put(entry);
    }
    if (totals != null) {
      if (out.length() == 0) out.put(new JSONObject());
      JSONObject safe = new JSONObject();
      counters(totals, safe, METRICS);
      last(out).put("totals", safe);
    }
    return out;
  }

  static void counters(JSONObject from, JSONObject to, String... keys) throws JSONException {
    if (from == null) return;
    for (String k : keys) {
      if (from.opt(k) instanceof Number && from.optLong(k, -1) >= 0) to.put(k, from.optLong(k));
    }
  }
}
