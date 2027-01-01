package app.vivy.android;

import android.os.SystemClock;
import java.io.IOException;
import java.util.Locale;
import org.json.*;

// Public model facts and narrowly scoped configuration changes. No endpoint,
// token, certificate, provider response text or prompt is exposed by these tools.
final class Providers {
  private static final long TTL = 10 * 60 * 1000L;
  private final Main a;
  private String revision = "";
  private String publicProfile, model;
  private JSONArray catalog;
  private long checkedAt;
  private boolean incomplete;
  private int declined = -1;

  Providers(Main host) {
    a = host;
  }

  private static boolean safeId(String id) {
    return id.matches("[a-zA-Z0-9][a-zA-Z0-9_.:/-]{0,99}");
  }

  private static boolean privateValue(String text, JSONObject cfg) {
    String token = cfg.optString("token"), pin = cfg.optString("pin");
    return !token.isEmpty() && text.contains(token) || !pin.isEmpty() && text.contains(pin);
  }

  private static String normalized(String id) {
    return id.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
  }

  private boolean fresh() {
    long age = System.currentTimeMillis() - checkedAt;
    return catalog != null && age >= 0 && age < TTL;
  }

  // The native tool loop runs off the main thread. Read a matching catalog only.
  synchronized boolean excludesImage(String expected, String id) {
    return expected.equals(revision) && fresh() && ConnectionCapabilities.excludesImage(id,catalog);
  }

  // Only public model metadata from an already fetched, matching catalogue.
  synchronized JSONArray routingCatalog(String expected) {
    return expected.equals(revision) && fresh() ? catalog : null;
  }

  private synchronized void syncRevision() {
    String now = a.gateway.modelRevision();
    if (!revision.equals(now)) {
      revision = now;
      publicProfile = model = null;
      checkedAt = 0;
      catalog = null;
      incomplete = false;
    }
  }

  private JSONObject find(String id) throws JSONException {
    if (catalog != null)
      for (int i = 0; i < catalog.length(); i++) {
        JSONObject model = catalog.getJSONObject(i);
        if (id.equals(model.getString("id"))) return model;
      }
    return null;
  }

  // Snapshot the same task and model catalog used by the live turn. Never refresh or probe here.
  void capabilities(boolean generationInScope, SharedSpace.ExportScope preferences, java.util.function.Consumer<JSONObject> deliver) {
    syncRevision();
    String expected = revision;
    Gateway transport = a.gateway.transport();
    JSONArray cached = fresh() ? catalog : null;
    String effort = transport.profileKey().equals(a.task.optString("effortProfile"))
        ? a.task.optString("effort") : "";
    a.io.execute(() -> {
      JSONObject reply;
      try {
        JSONObject cfg = expected.isEmpty() ? null : transport.config();
        String modelId = cfg == null ? "" : Gateway.modelId(cfg);
        JSONObject image = generationInScope && cfg != null ? ConnectionFolder.imageProvider(transport) : null;
        boolean hasDefault = image != null
            && transport.imageModel().matches("[a-zA-Z0-9._:/-]{1,120}");
        reply = ConnectionCapabilities.describe(cfg, modelId, effort, cached, generationInScope, image, hasDefault);
        if (preferences != null) MediaPreferences.describe(a,reply.getJSONObject("generation"),preferences);
        reply.getJSONObject("smartRouting").put("enabled",
            ResearchRoute.enabled(transport.profileKey(),SystemClock.elapsedRealtime())!=null)
            .put("scope","delegated_read_only_project_research");
      } catch (Exception unavailable) {
        reply = null;
      }
      JSONObject result = reply;
      a.runOnUiThread(() -> deliver.accept(expected.equals(a.gateway.modelRevision())
          && (cached == null || (cached == catalog && fresh())) ? result : null));
    });
  }

  JSONObject inspect() throws Exception {
    syncRevision();
    if (revision.isEmpty()) return new JSONObject().put("configured", false);
    if (publicProfile == null) {
      JSONObject cfg = a.gateway.config();
      String id = Gateway.modelId(cfg);
      JSONObject profile = new PromptCache(cfg.getString("url"), id).profile().put("configured", true);
      model = id.isEmpty() || privateValue(id, cfg) ? "" : id;
      if (model.isEmpty()) profile.put("model", JSONObject.NULL);
      String previous = cfg.optString("previousModel");
      if (safeId(previous) && !privateValue(previous, cfg)) profile.put("previousModel", previous);
      if (cfg.has("verifiedAt")) profile.put("verifiedAt", cfg.getLong("verifiedAt"));
      publicProfile = profile.toString();
    }
    JSONObject info = new JSONObject(publicProfile);
    if (catalog != null) info.put("active", find(model)).put("checkedAt", checkedAt).put("stale", !fresh());
    return info;
  }

  void request(JSONObject q) throws Exception {
    if (!a.running || a.busy || a.preview != null || a.tasks.cache == null) throw new IOException();
    syncRevision();
    final int g = a.generation;
    final String expected = revision;
    final String action = q.optString("action");
    if (!action.matches("list|validate|set|rollback")) throw new IOException();
    final JSONObject cfg = a.gateway.config();
    a.busy = true;
    a.frame.post(
        () -> {
          if (!current(g, expected, action)) return;
          try {
            if (action.equals("list")) {
              String filter = q.optString("filter").trim().toLowerCase(Locale.ROOT);
              if (!q.optBoolean("refresh") && fresh()) {
                sendList(g, filter, true);
                return;
              }
              discover(g, expected, cfg, filter);
              return;
            }
            String requested =
                action.equals("rollback")
                    ? cfg.optString("previousModel")
                    : q.optString("model", action.equals("validate") ? Gateway.modelId(cfg) : "")
                        .trim();
            boolean defaultRollback =
                action.equals("rollback") && cfg.has("previousModel") && requested.isEmpty();
            String target = canonical(requested);
            if ((!safeId(target) && !defaultRollback)
                || privateValue(target, cfg)
                || cfg.optString("url").isEmpty() && !target.matches("[A-Za-z0-9._-]+")) {
              error(
                  g,
                  action,
                  action.equals("rollback")
                      ? "No previous model is available."
                      : "Use a model ID from the configured provider.");
              return;
            }
            if (action.equals("validate")) {
              verify(g, expected, cfg, action, target);
              return;
            }
            if (target.equals(Gateway.modelId(cfg))) {
              deliver(g, action, new JSONObject().put("changed", false).put("alreadyActive", true));
              return;
            }
            if (declined == g) {
              error(g, action, "The user declined a model change. Do not ask again in this task.");
              return;
            }
            String label = target.isEmpty() ? "the provider default" : target;
            a.access.review(
                "Switch model?",
                "Test "
                    + label
                    + " with a short request, then use it for Vivy if the check passes? Your"
                    + " provider’s rates may change.",
                () -> {
                  if (current(g, expected, action)) verify(g, expected, cfg, action, target);
                },
                () -> {
                  if (!current(g, expected, action)) return;
                  declined = g;
                  error(g, action, "Model change cancelled. Keep the current model.");
                });
          } catch (Exception failure) {
            error(g, action, "Could not prepare this provider action.");
          }
        });
  }

  // Resolve a unique published display name (e.g. DeepSeek-V4.1-Flash) to
  // its API ID only when a fresh catalog supplies the association.
  private String canonical(String supplied) throws JSONException {
    if (!fresh() || supplied.isEmpty() || find(supplied) != null) return supplied;
    String key = normalized(supplied), match = null;
    if (key.isEmpty()) return supplied;
    for (int i = 0; i < catalog.length(); i++) {
      JSONObject row = catalog.getJSONObject(i);
      if (!key.equals(normalized(row.optString("name")))) continue;
      if (match != null) return supplied;
      match = row.getString("id");
    }
    return match == null ? supplied : match;
  }

  private void discover(int g, String expected, JSONObject cfg, String filter) {
    a.io.execute(
        () -> {
          if (a.generation != g || !a.running) return;
          try {
            JSONObject response = a.gateway.models(cfg);
            boolean gemini = cfg.optString("url").isEmpty();
            JSONArray rows = response.getJSONArray(gemini ? "models" : "data");
            JSONArray models = new JSONArray();
            for (int i = 0; i < rows.length() && i < 1000; i++) {
              JSONObject row = rows.optJSONObject(i);
              if (row == null) continue;
              JSONObject model = metadata(row, gemini, cfg);
              if (model != null) models.put(model);
            }
            boolean partial =
                rows.length() > 1000
                    || response.has("nextPageToken")
                    || response.optBoolean("has_more");
            a.runOnUiThread(
                () -> {
                  if (!current(g, expected, "list")) return;
                  synchronized (Providers.this) {
                    catalog = models;
                    incomplete = partial;
                    checkedAt = System.currentTimeMillis();
                  }
                  sendList(g, filter, false);
                });
          } catch (Exception failure) {
            failed(g, expected, "list", failure);
          }
        });
  }

  static JSONObject metadata(JSONObject row, boolean gemini, JSONObject cfg) throws JSONException {
    String id = gemini ? row.optString("name").replaceFirst("^models/", "") : row.optString("id");
    if (!safeId(id) || privateValue(id, cfg)) return null;
    if (gemini
        && row.has("supportedGenerationMethods")
        && !row.getJSONArray("supportedGenerationMethods")
            .toString()
            .contains("\"generateContent\"")) return null;
    JSONObject model = new JSONObject().put("id", id);
    String name = row.optString(gemini ? "displayName" : "name");
    if (name.matches("[\\p{L}\\p{N} ._()/:+-]{1,128}") && !privateValue(name, cfg))
      model.put("name", name);
    long context = row.optLong(gemini ? "inputTokenLimit" : "context_window",gemini ? 0 : row.optLong("context_length"));
    long output = row.optLong(gemini ? "outputTokenLimit" : "max_output_tokens");
    if (context > 0) model.put("context_window", context);
    if (output > 0) model.put("max_output_tokens", output);
    if (row.optLong("created") > 0) model.put("created", row.optLong("created"));
    JSONArray inputs = row.optJSONArray("input_modalities");
    if (inputs == null && row.optJSONObject("architecture") != null)
      inputs = row.optJSONObject("architecture").optJSONArray("input_modalities");
    if (inputs != null) {
      JSONArray modes = new JSONArray();
      boolean vision = false;
      for (int i = 0; i < inputs.length(); i++) {
        String value = inputs.optString(i);
        if (value.matches("text|image|audio|video|file")) {
          if (value.equals("image")) vision = true;
          modes.put(value);
        }
      }
      if (modes.length() > 0) model.put("input_modalities", modes).put("vision", vision);
    }
    return model;
  }

  private void sendList(int g, String filter, boolean cached) {
    try {
      JSONArray visible = new JSONArray();
      int matches = 0;
      for (int i = 0; i < catalog.length(); i++) {
        JSONObject item = catalog.getJSONObject(i);
        if (!(item.optString("id") + " " + item.optString("name"))
            .toLowerCase(Locale.ROOT)
            .contains(filter)) continue;
        if (++matches <= 60) visible.put(item);
      }
      deliver(
          g,
          "list",
          new JSONObject()
              .put("models", visible)
              .put("cached", cached)
              .put("matches", matches)
              .put("partial", incomplete || matches > visible.length())
              .put("checkedAt", checkedAt));
    } catch (Exception e) {
      error(g, "list", "Could not read model metadata.");
    }
  }

  private void verify(int g, String expected, JSONObject cfg, String action, String target) {
    a.io.execute(
        () -> {
          if (a.generation != g || !a.running) return;
          try {
            PromptCache candidate = new PromptCache(cfg.getString("url"), target);
            a.gateway.probe(cfg, target, candidate);
            String prepared =
                action.equals("validate") ? null : a.gateway.prepareSelection(cfg, target);
            if (a.generation != g || !a.running || !a.busy) return;
            if (prepared != null) a.gateway.activateSelection(expected, prepared);
            a.runOnUiThread(
                () -> {
                  if (!current(g, prepared == null ? expected : prepared, action)) return;
                  try {
                    JSONObject result =
                        new JSONObject()
                            .put("validated", true)
                            .put("testedModel", target)
                            .put("changed", prepared != null);
                    if (prepared != null) {
                      synchronized (Providers.this) { revision = prepared; }
                      a.tasks.cache = candidate;
                      a.task.remove("cache");
                    }
                    deliver(g, action, result);
                  } catch (Exception failure) {
                    error(g, action, "Could not save the verified model.");
                  }
                });
          } catch (Exception failure) {
            failed(g, expected, action, failure);
          }
        });
  }

  private boolean current(int g, String expected, String action) {
    if (g != a.generation || !a.running || !a.busy) return false;
    if (expected.equals(a.gateway.modelRevision())) return true;
    error(g, action, "The model connection changed. Inspect it again.");
    return false;
  }

  private void failed(int g, String expected, String action, Exception failure) {
    String detail = String.valueOf(failure.getMessage());
    String code = detail.matches("Service returned HTTP [0-9]{3}") ? " " + detail + "." : "";
    String reason =
        action.equals("list")
            ? "The provider model catalog was unavailable."
            : "The model did not pass Vivy’s request check. Selection unchanged.";
    a.runOnUiThread(
        () -> {
          if (current(g, expected, action)) error(g, action, reason + code);
        });
  }

  private void error(int g, String action, String message) {
    try {
      deliver(g, action, new JSONObject().put("error", message).put("changed", false));
    } catch (JSONException e) {
      if (g == a.generation) a.tasks.cancel();
    }
  }

  private void deliver(int g, String action, JSONObject result) {
    if (g != a.generation || !a.running) return;
    try {
      result
          .put("action", action)
          .put("ok", !result.has("error"))
          .put("model", a.tasks.cache.model);
      a.busy = false;
      a.agent.event("provider", result);
    } catch (Exception failure) {
      a.tasks.cancel();
    }
  }
}
