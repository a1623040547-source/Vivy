package app.vivy.android;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.*;

// Provider adapters agree on the input token denominator. Reuse is decided by
// the provider. We retain only counts, never prompts, responses or cache handles.
final class PromptCache {
  final String family, model, scope;

  PromptCache(String endpoint, String name) throws Exception {
    String host = endpoint.isEmpty() ? "" : new URL(endpoint).getHost();
    family =
        endpoint.isEmpty()
            ? "gemini"
            : "api.deepseek.com".equalsIgnoreCase(host)
                ? "deepseek"
                : "api.openai.com".equalsIgnoreCase(host) ? "openai" : "compatible";
    model = name.matches("[a-zA-Z0-9_.:/-]{1,100}") ? name : "custom";
    scope = "cache." + Gateway.hash((endpoint + "\n" + name).getBytes(StandardCharsets.UTF_8));
  }

  JSONObject profile() throws JSONException {
    return new JSONObject().put("family", family).put("model", model);
  }

  void encode(JSONObject body, Object prompt) throws Exception {
    ModelAdapter.encode(family, model, body, prompt);
  }

  private static long count(JSONObject o, String key) {
    if (o == null || !(o.opt(key) instanceof Number)) return -1;
    double n = o.optDouble(key, -1);
    return n >= 0 && n <= Integer.MAX_VALUE && n == Math.rint(n) ? (long) n : -1;
  }

  static JSONObject usage(JSONObject response) throws JSONException {
    JSONObject usage = response.optJSONObject("usage");
    JSONObject metadata = response.optJSONObject("usageMetadata");
    long input, hit, output;
    if (metadata != null) {
      input = count(metadata, "promptTokenCount");
      hit = count(metadata, "cachedContentTokenCount");
      output = count(metadata, "candidatesTokenCount");
      if (output >= 0) output += Math.max(0, count(metadata, "thoughtsTokenCount"));
    } else {
      output = count(usage, "completion_tokens");
      if (output < 0) output = count(usage, "output_tokens");
      input = count(usage, "prompt_tokens");
      if (input < 0) input = count(usage, "input_tokens");
      hit = count(usage, "prompt_cache_hit_tokens");
      long miss = count(usage, "prompt_cache_miss_tokens");
      if (hit >= 0 && miss >= 0) {
        if (input < 0) input = hit + miss;
        else if (input != hit + miss) hit = -1;
      } else if (usage != null && hit < 0) {
        hit = count(usage.optJSONObject("prompt_tokens_details"), "cached_tokens");
        if (hit < 0) hit = count(usage.optJSONObject("input_tokens_details"), "cached_tokens");
      }
    }
    JSONObject sample = new JSONObject();
    if (input >= 0) sample.put("inputTokens", input);
    if (output >= 0) sample.put("outputTokens", output);
    if (hit >= 0 && hit <= input) sample.put("hitTokens", hit);
    return sample;
  }

  static void accumulate(JSONObject totals, JSONObject sample) throws JSONException {
    JSONObject grouped=sample.optJSONObject("cache");
    if (grouped!=null) {
      for(String key:new String[]{"requests","reported","hitTokens","inputTokens","missTokens"})
        if(grouped.has(key))totals.put(key,totals.optLong(key)+grouped.getLong(key));
      if(totals.optLong("inputTokens")>0)totals.put("hitRate",(double)totals.optLong("hitTokens")/totals.getLong("inputTokens"));
      return;
    }
    totals.put("requests", totals.optLong("requests") + 1);
    if (!sample.has("hitTokens")) return;
    long input = totals.optLong("inputTokens") + sample.getLong("inputTokens");
    long hits = totals.optLong("hitTokens") + sample.getLong("hitTokens");
    totals
        .put("reported", totals.optLong("reported") + 1)
        .put("hitTokens", hits)
        .put("inputTokens", input)
        .put("missTokens", input - hits);
    if (input > 0) totals.put("hitRate", (double) hits / input);
  }

  void record(Main a, JSONObject sample) throws Exception {
    JSONObject current = a.task.optJSONObject("cache");
    if (current == null) current = new JSONObject();
    accumulate(current, sample);
    a.task.put("cache", current);
    Versions versions = a.versions;
    a.workspace.execute(() -> {
      try {
        JSONObject overall = new JSONObject(versions.get(scope, "{}"));
        accumulate(overall, sample);
        versions.put(scope, overall.toString());
      } catch (Exception ignored) { /* advisory metrics only */ }
    });
  }

  JSONObject totals(Versions versions) throws Exception {
    return profile()
        .put("modelTotals", new JSONObject(versions.get(scope, "{}")));
  }
}
