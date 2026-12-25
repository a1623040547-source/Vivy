package app.vivy.android;

import android.os.SystemClock;
import org.json.*;

/** Bounded, task-owned timings. No prompts, arguments, tool results or file contents. */
final class TaskActivity {
  private static final int LIMIT = 96;

  private static long now() {
    return SystemClock.elapsedRealtime();
  }

  static void mark(Main a, String kind) {
    mark(a, kind, null);
  }

  static void mark(Main a, String kind, JSONObject fields) {
    if (a.task == null || !a.running) return;
    try {
      JSONArray log = a.task.optJSONArray("activity");
      if (log == null) a.task.put("activity", log = new JSONArray());
      long time = fields == null ? now() : fields.optLong("at", now());
      JSONObject last = log.optJSONObject(log.length() - 1);
      if (last != null && !last.has("ms"))
        last.put("ms", Math.max(0, time - last.optLong("at", time)));
      JSONObject row = fields == null ? new JSONObject() : fields;
      row.put("kind", kind).put("step", a.steps).put("at", time);
      if ("end".equals(kind) || "handoff".equals(kind)) row.put("ms", 0);
      log.put(row);
      while (log.length() > LIMIT) log.remove(0);
      if (!"end".equals(kind)) a.versions.put("task",a.task.toString());
      if (a.live != null) a.live.event("activity", log.toString());
    } catch (JSONException ignored) {
      // A diagnostic must never cause a retry of a model or tool call.
    }
  }

  static void request(Main a, int attempt, int chars, long at) {
    try {
      mark(a, "model", new JSONObject().put("attempt", attempt).put("chars", chars).put("at", at));
    } catch (JSONException ignored) {}
  }

  static void operation(Main a, String op, JSONObject usage) throws JSONException {
    JSONArray log = a.task.optJSONArray("activity");
    JSONObject row = log == null ? null : log.optJSONObject(log.length() - 1);
    if (row != null && usage != null && usage.has("inputTokens"))
      row.put("inputTokens", usage.optLong("inputTokens"));
    mark(a, "tool", new JSONObject().put("op", op));
  }

  static JSONObject summary(JSONObject task) throws JSONException {
    JSONArray log = task.optJSONArray("activity");
    if (log == null) return null;
    long wait = 0;
    int attempts = 0;
    JSONArray recent = new JSONArray();
    for (int i = 0; i < log.length(); i++) {
      JSONObject r = log.getJSONObject(i);
      if ("model".equals(r.optString("kind"))) {
        attempts++;
        wait += r.optLong("ms");
      }
      if (i >= log.length() - 6) {
        JSONObject copy = new JSONObject(r.toString());
        long at = copy.optLong("at");
        copy.remove("at");
        if (!copy.has("ms")) copy.put("ms", Math.max(0, now() - at));
        recent.put(copy);
      }
    }
    return new JSONObject().put("recent", recent).put("windowRequests", attempts)
        .put("windowWaitMs", wait).put("retries", task.optInt("modelRetries"));
  }
}
