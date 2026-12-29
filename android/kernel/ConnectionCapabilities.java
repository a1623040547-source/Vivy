package app.vivy.android;

import java.util.*;
import org.json.*;

/** Only fixed vocabulary crosses the Skill boundary. Even IDs and display names can contain secrets. */
final class ConnectionCapabilities {
  private ConnectionCapabilities() {}

  static JSONObject describe(JSONObject cfg, String model, String effort, JSONArray catalog,
      boolean generationInScope, JSONObject image, boolean hasImageDefault) throws JSONException {
    JSONObject result = new JSONObject().put("configured", cfg != null);
    if (cfg == null) return result;
    JSONObject selection = new JSONObject().put("selected", !model.isEmpty())
        .put("effort", ChatWire.MANUAL_EFFORTS.contains(effort) ? effort : "default");
    result.put("model", selection);
    JSONArray modes = new JSONArray();
    if (catalog != null && !model.isEmpty()) {
      for (int i = 0; i < catalog.length(); i++) {
        JSONObject row = catalog.optJSONObject(i);
        if (row == null || !model.equals(row.optString("id"))) continue;
        JSONArray inputs = row.optJSONArray("input_modalities");
        Set<String> values = new HashSet<>();
        for (int j = 0; inputs != null && j < inputs.length(); j++) values.add(inputs.optString(j));
        for (String type : Arrays.asList("text","image","audio","video","file"))
          if (values.contains(type)) modes.put(type);
        break;
      }
    }
    if (modes.length() > 0) selection.put("declaredInputs", modes);
    else selection.put("declaredInputs", JSONObject.NULL);

    String route = "out_of_scope";
    if (generationInScope) {
      try {
        if(image==null) return result.put("imageGeneration","unsupported");
        ImageGeneration.endpoint(image);
        route = hasImageDefault ? "unverified" : "model_required";
      } catch (Exception unsupported) {
        route = "unsupported";
      }
    }
    return result.put("imageGeneration", route);
  }
}
