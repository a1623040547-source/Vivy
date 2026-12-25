package app.vivy.android;

import java.util.Iterator;
import java.util.Locale;
import org.json.*;

// JSON Schema for discovery and the native argument gate. The worker supplies only
// an operation and arguments. It cannot pick a window, conversation or destination.
final class UiCatalog {
  static final String INSPECT = "ui_inspect", CAPTURE = "screenshot";

  private static JSONObject string(int max) throws JSONException {
    return new JSONObject().put("type", "string").put("minLength", 1).put("maxLength", max);
  }

  private static JSONObject spec(String name) throws JSONException {
    JSONObject properties = new JSONObject().put("selector", string(200));
    properties.put("scope", string(7).put("enum", new JSONArray().put("live").put("preview")));
    if (INSPECT.equals(name)) {
      properties
          .put("query", string(100))
          .put(
              "limit",
              new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 40));
    } else if (!CAPTURE.equals(name)) throw new IllegalArgumentException("Unknown UI operation.");
    return new JSONObject()
        .put("name", name)
        .put(
            "description",
            INSPECT.equals(name)
                ? "Visible controls and pixel bounds. Optional exact selector or static caption/id"
                    + " query. Defaults to live, limit 20."
                : "Capture the live page or verified preview, optionally cropped to one control."
                      + " Attach once to the current model under the active access policy.")
        .put(
            "inputSchema",
            new JSONObject()
                .put("type", "object")
                .put("properties", properties)
                .put("additionalProperties", false));
  }

  static JSONArray catalog() throws JSONException {
    return new JSONArray().put(spec(INSPECT)).put(spec(CAPTURE));
  }

  static void validate(JSONObject call) throws JSONException {
    String op = call.getString("op");
    JSONObject properties = spec(op).getJSONObject("inputSchema").getJSONObject("properties");
    for (Iterator<String> i = call.keys(); i.hasNext(); ) {
      String name = i.next();
      if (name.equals("op")) continue;
      JSONObject rule = properties.optJSONObject(name);
      if (rule == null) throw new IllegalArgumentException("Unsupported argument. Check uiTools.");
      Object value = call.get(name);
      if ("integer".equals(rule.getString("type"))) {
        if (!(value instanceof Integer)
            || (Integer) value < rule.getInt("minimum")
            || (Integer) value > rule.getInt("maximum"))
          throw new IllegalArgumentException("Use a limit from 1 to 40.");
      } else {
        if (!(value instanceof String)
            || ((String) value).length() > rule.getInt("maxLength")
            || ((String) value).trim().isEmpty()
            || "selector".equals(name) && "#".equals(value))
          throw new IllegalArgumentException("Invalid " + name + ". Check uiTools.");
        JSONArray choices = rule.optJSONArray("enum");
        if (choices != null) {
          boolean found = false;
          for (int k = 0; k < choices.length(); k++)
            if (value.equals(choices.getString(k))) found = true;
          if (!found) throw new IllegalArgumentException("Use live or preview.");
        }
      }
    }
  }

  // Filter only the host's sanitized outline. Never search message, input or attachment text.
  static JSONObject inspect(
      JSONObject call, JSONArray controls, int width, int height, float density)
      throws JSONException {
    String needle = call.optString("query", "").toLowerCase(Locale.ROOT);
    String target = call.optString("selector", "").replaceFirst("^#", "");
    int limit = call.optInt("limit", 20), total = 0;
    JSONArray matches = new JSONArray();
    for (int i = 0; i < controls.length(); i++) {
      JSONObject item = controls.getJSONObject(i);
      String id = item.getString("id");
      if (!target.isEmpty() && !target.equals(id)) continue;
      String terms =
          id
              + " "
              + item.optString("label")
              + " "
              + item.optString("kind")
              + " "
              + item.optString("placement");
      if (!terms.toLowerCase(Locale.ROOT).contains(needle)) continue;
      total++;
      if (matches.length() < limit) matches.put(item);
    }
    return new JSONObject()
        .put("ok", true)
        .put("scope", call.optString("scope", "live"))
        .put("units", "px")
        .put("width", width)
        .put("height", height)
        .put("density", density)
        .put("total", total)
        .put("truncated", total > limit)
        .put("controls", matches);
  }
}
