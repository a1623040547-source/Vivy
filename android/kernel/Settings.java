package app.vivy.android;

import java.io.IOException;
import java.text.Normalizer;
import java.util.Iterator;
import java.util.Locale;
import java.util.regex.Pattern;
import org.json.*;

// Only typed preferences live here. The provider vault and application data
// are never addressable through a setting path or memory key.
final class Settings {
  private static final String STORE = "agent.preferences";
  private static final int MAX_MEMORIES = 16;
  private static final Pattern PRIVATE =
      Pattern.compile(
          "(?i)[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]|password|passphrase|passwd|secret|credential"
              + "|token|api[ ._-]?key|authorization|bearer|cookie|private[ ._-]?key|\\bpin\\b"
              + "|密码|口令|密钥|令牌|验证码|身份证|银行卡|sk[-_]|[a-z0-9+/_=-]{28,}"
              + "|(?:\\d[ .()-]?){7}|@|://");

  private final Main a;
  private int declined = -1;

  Settings(Main host) {
    a = host;
  }

  private static JSONObject defaults() throws JSONException {
    return new JSONObject()
        .put("agent.stepLimit", 0)
        .put("agent.language", "auto")
        .put("context.recentMessages", 10)
        .put("cache.historyChars", 0);
  }

  // Return the canonical value, without coercing arbitrary JSON into text or an integer.
  private static Object normalize(String path, Object value) {
    if (path.equals("agent.language") && value instanceof String) {
      String tag = (String) value;
      if ("auto".equals(tag)) return tag;
      if (tag.matches("[a-zA-Z]{2,3}(-[a-zA-Z]{4})?(-([a-zA-Z]{2}|[0-9]{3}))?"))
        return Locale.forLanguageTag(tag).toLanguageTag();
    }
    if (!(value instanceof Number)) return null;
    int n = ((Number) value).intValue();
    if (((Number) value).doubleValue() != n) return null;
    switch (path) {
      case "agent.stepLimit":
        return n == 0 || n >= 6 && n <= 60 ? n : null;
      case "context.recentMessages":
        return n >= 1 && n <= 30 ? n : null;
      case "cache.historyChars":
        return n == 0 || n >= 16000 && n <= 144000 ? n : null;
      default:
        return null;
    }
  }

  private static boolean safeKey(String key) {
    return key.matches("[a-zA-Z][a-zA-Z0-9_.-]{0,39}")
        && !key.matches("(?i).*(^|[.])(constructor|prototype|__proto__)([.].*|$)")
        && !PRIVATE.matcher(key).find();
  }

  private static boolean safeValue(Object value) {
    if (!(value instanceof String)) return false;
    String text = (String) value;
    return text.length() <= 240
        && !text.trim().isEmpty()
        && !PRIVATE.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).find();
  }

  private boolean containsCredential(String key, String value) throws Exception {
    if (!a.gateway.ready()) return false;
    JSONObject connection = a.gateway.config();
    for (String field : new String[] {"token", "pin"}) {
      String secret = connection.optString(field);
      if (!secret.isEmpty() && (key.contains(secret) || value.contains(secret))) return true;
    }
    return false;
  }

  // Reconstruct from the allowlist on every read, including after an APK update.
  private static JSONObject read(String raw) throws JSONException {
    JSONObject stored = new JSONObject(raw);
    JSONObject config = defaults(), previous = new JSONObject(), memory = new JSONObject();
    JSONObject current = stored.optJSONObject("config"), prior = stored.optJSONObject("previous");
    for (Iterator<String> it = config.keys(); it.hasNext(); ) {
      String path = it.next();
      Object value = current == null ? null : normalize(path, current.opt(path));
      // Older preference writes included the default 30 alongside unrelated
      // edits. An explicit change always saved the previous value.
      if ("agent.stepLimit".equals(path) && Integer.valueOf(30).equals(value)
          && (prior == null || !prior.has(path))) value = 0;
      if (value != null) config.put(path, value);
      Object old = prior == null ? null : normalize(path, prior.opt(path));
      if (old != null) previous.put(path, old);
    }
    JSONObject saved = stored.optJSONObject("memory");
    if (saved != null)
      for (Iterator<String> it = saved.keys(); it.hasNext() && memory.length() < MAX_MEMORIES; ) {
        String key = it.next();
        if (safeKey(key) && safeValue(saved.opt(key))) memory.put(key, saved.getString(key));
      }
    return new JSONObject().put("config", config).put("previous", previous).put("memory", memory);
  }

  JSONObject inspect() {
    try {
      return read(a.versions.get(STORE, "{}"));
    } catch (JSONException corrupt) {
      try {
        return read("{}");
      } catch (JSONException impossible) {
        throw new IllegalStateException(impossible);
      }
    }
  }

  int limit() {
    return inspect().optJSONObject("config").optInt("agent.stepLimit", 0);
  }

  void request(String op, JSONObject q) throws IOException {
    if (!a.running
        || a.busy
        || a.preview != null
        || a.tasks.cache == null
        || !op.matches("config|memory")) throw new IOException();
    int g = a.generation;
    a.busy = true;
    a.frame.post(
        () -> {
          if (!current(g)) return;
          try {
            String action = q.optString("action");
            String raw = a.versions.get(STORE, "{}");
            JSONObject state = read(raw);
            JSONObject result = new JSONObject().put("action", action).put("changed", false);
            String message =
                op.equals("config")
                    ? configure(action, q, state, result)
                    : remember(action, q, state, result);
            if (message == null) {
              success(g, op, result, state);
              return;
            }
            if (declined == g) {
              error(g, op, "The user declined a change. Do not ask again in this task.");
              return;
            }
            a.access.review(
                op.equals("config")
                    ? "Change this setting?"
                    : action.equals("forget")
                        ? "Forget this preference?"
                        : "Remember this preference?",
                message,
                () -> {
                  if (!current(g)) return;
                  try {
                    if (!raw.equals(a.versions.get(STORE, "{}"))) {
                      error(g, op, "Preferences changed. Inspect them again.");
                      return;
                    }
                    a.versions.put(STORE, state.toString());
                    success(g, op, result.put("changed", true), state);
                  } catch (Exception failure) {
                    error(g, op, "Could not save preferences.");
                  }
                },
                () -> {
                  if (!current(g)) return;
                  declined = g;
                  error(g, op, "The user declined this change. Do not retry.");
                });
          } catch (Invalid invalid) {
            error(g, op, invalid.getMessage());
          } catch (Exception failure) {
            error(g, op, "Could not read preferences.");
          }
        });
  }

  private static String configure(String action, JSONObject q, JSONObject state, JSONObject result)
      throws Exception {
    if (action.equals("list")) return null;
    if (!action.matches("get|set|validate|rollback")) throw new Invalid("Unknown settings action.");
    String path = q.optString("path");
    JSONObject config = state.getJSONObject("config"), previous = state.getJSONObject("previous");
    if (!config.has(path))
      throw new Invalid("Unknown setting. Use config list for available paths.");
    Object old = config.get(path);
    result.put("path", path).put("value", old);
    if (action.equals("get")) return null;
    boolean rollback = action.equals("rollback");
    if (rollback && !previous.has(path)) throw new Invalid("No previous value for this setting.");
    Object next =
        normalize(
            path,
            rollback
                ? previous.get(path)
                : action.equals("validate") && !q.has("value") ? old : q.opt("value"));
    if (next == null)
      throw new Invalid(
          "Use adaptive steps (0) or a fixed cap of 6–60, 1–30 recent messages, 0 or 16000–144000 history characters,"
              + " or auto/a language tag such as zh-Hans.");
    result.put("value", next).put("validated", true);
    if (action.equals("validate") || old.equals(next)) return null;
    previous.put(path, old);
    config.put(path, next);
    String name =
        switch (path) {
          case "agent.stepLimit" -> "Maximum steps per request (0 adapts to progress)";
          case "agent.language" -> "Response language";
          case "context.recentMessages" -> "Recent messages included";
          default -> "History length in characters (0 uses the model default)";
        };
    return name + "\n" + old + " → " + next + "\n\nThis will apply to future requests.";
  }

  private String remember(String action, JSONObject q, JSONObject state, JSONObject result)
      throws Exception {
    if (action.equals("list")) return null;
    if (!action.matches("put|forget")) throw new Invalid("Unknown memory action.");
    if (!(q.opt("key") instanceof String) || !safeKey(q.optString("key")))
      throw new Invalid("Use a short, non-sensitive preference name.");
    String key = q.getString("key");
    JSONObject memory = state.getJSONObject("memory");
    result.put("key", key);
    if (action.equals("forget")) {
      if (memory.remove(key) == null) return null;
      return "Remove “" + key + "” from saved preferences? This will not erase past conversations.";
    }
    if (!safeValue(q.opt("value")) || containsCredential(key, q.getString("value")))
      throw new Invalid("Save only a short non-sensitive preference, up to 240 characters.");
    String value = q.getString("value").trim();
    if (value.equals(memory.optString(key))) return null;
    if (!memory.has(key) && memory.length() >= MAX_MEMORIES)
      throw new Invalid("All 16 preference slots are used.");
    memory.put(key, value);
    return key
        + "\n"
        + value
        + "\n\n"
        + "Vivy will save this on your device and include it in future requests to your model"
        + " provider.";
  }

  private boolean current(int g) {
    return g == a.generation && a.running && a.busy;
  }

  private void success(int g, String op, JSONObject result, JSONObject state) throws JSONException {
    if (!current(g)) return;
    result
        .put("ok", true)
        .put("config", state.getJSONObject("config"))
        .put("previous", state.getJSONObject("previous"))
        .put("memory", state.getJSONObject("memory"));
    a.busy = false;
    a.agent.event(op, result);
  }

  private void error(int g, String op, String reason) {
    if (!current(g)) return;
    a.busy = false;
    try {
      a.agent.event(
          op, new JSONObject().put("ok", false).put("changed", false).put("error", reason));
    } catch (JSONException impossible) {
      a.tasks.cancel();
    }
  }

  private static final class Invalid extends Exception {
    Invalid(String message) {
      super(message);
    }
  }
}
