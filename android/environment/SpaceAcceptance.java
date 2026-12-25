package app.vivy.android;

import java.io.IOException;
import java.util.*;
import org.json.*;

/** Only a display snapshot leaves the ledger. Shared snapshots never grant verification credit. */
final class SpaceAcceptance {
  static final String PREFIX = "acceptance/";
  private static final String UUID = "[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}";

  private SpaceAcceptance() {}

  private static String clean(Object value, int max) throws IOException {
    if (!(value instanceof String) || ((String) value).length() > max) throw new IOException();
    return ((String) value)
        .replaceAll("[\\p{Cntrl}&&[^\\n\\r\\t]]|[\\u202a-\\u202e\\u2066-\\u2069]", "");
  }

  private static String text(JSONObject row, String key, int max) throws Exception {
    return clean(row.get(key), max);
  }

  private static String field(JSONObject row, String key, String pattern) throws Exception {
    String value = text(row, key, 128);
    if (!value.matches(pattern)) throw new IOException("Invalid acceptance " + key);
    return value;
  }

  private static JSONArray missing(JSONObject row, String key) throws Exception {
    JSONArray list = row.optJSONArray(key), result = new JSONArray();
    if (list == null) return result;
    for (int i = 0; i < list.length() && i < 32; i++) result.put(clean(list.get(i), 512));
    return result;
  }

  static JSONObject snapshot(JSONObject local) throws Exception {
    int build = local.getInt("build");
    JSONArray items = local.getJSONArray("items"), goals = new JSONArray();
    if (build < 1 || items.length() > 8) throw new IOException("Invalid acceptance record");
    Set<String> ids = new HashSet<>();
    for (int n = 0; n < items.length(); n++) {
      JSONObject item = items.getJSONObject(n);
      String id = field(item, "id", UUID);
      if (item.getInt("number") != n + 1 || !ids.add(id))
        throw new IOException("Invalid acceptance order");
      JSONArray evidence = item.optJSONArray("evidence"), samples = new JSONArray();
      if (evidence != null) {
        for (int i = 0; i < evidence.length() && i < 16; i++) {
          JSONObject sample = evidence.getJSONObject(i);
          samples.put(
              new JSONObject()
                  .put("op", field(sample, "op", "[a-zA-Z][a-zA-Z0-9_.-]{0,63}"))
                  .put("selector", sample.has("selector") ? text(sample, "selector", 256) : "")
                  .put("status", field(sample, "status", "[a-zA-Z][a-zA-Z0-9_.-]{0,63}")));
        }
      }
      goals.put(
          new JSONObject()
              .put("id", id)
              .put("number", n + 1)
              .put("text", text(item, "text", 500))
              .put("status", field(item, "status", "pending|covered|failed|unverified|unknown"))
              .put("evidence", samples));
    }
    return new JSONObject()
        .put("id", field(local, "id", UUID))
        .put("job", field(local, "job", UUID))
        .put("parent", field(local, "parent", "(?:" + UUID + ")?"))
        .put("source", field(local, "source", "[a-f0-9]{64}"))
        .put("build", build)
        .put("package", field(local, "package", "app[.]vivy[.]android(?:[.]alpha|[.]beta|[.]dev(?:[.]alpha)?)?"))
        .put("stage", field(local, "stage", "built|awaitingEvidence|verified|failedChecks"))
        .put("goal", text(local, "goal", 4000))
        .put("pending", missing(local, "pending"))
        .put("unobserved", missing(local, "unobserved"))
        .put("items", goals);
  }

  private static String item(JSONObject data) throws Exception {
    return PREFIX + EnvironmentStore.hash(data.toString());
  }

  private static String title(JSONObject data) throws Exception {
    return data.getString("package") + " · " + data.getInt("build");
  }

  static void validate(String key, String name, JSONObject data) throws Exception {
    JSONObject clean = snapshot(data);
    if (!data.toString().equals(clean.toString())
        || !key.equals(item(clean))
        || !name.equals(title(clean))) throw new IOException("Invalid shared acceptance summary");
  }

  static void publish(SpaceHistory history, JSONObject receipt) throws Exception {
    JSONObject clean = snapshot(receipt);
    String key = item(clean);
    if (history.list(key, true).isEmpty()) history.save(key, title(clean), clean, "", "");
  }

  static JSONObject read(SpaceHistory history, SpaceHistory.Entry entry) throws Exception {
    JSONObject record = history.data(entry);
    validate(entry.item, entry.title, record);
    return record;
  }
}
