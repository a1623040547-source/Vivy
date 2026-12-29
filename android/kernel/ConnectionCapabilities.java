package app.vivy.android;

import java.util.*;
import org.json.*;

/** Only fixed vocabulary crosses the Skill boundary. Even IDs and display names can contain secrets. */
final class ConnectionCapabilities {
  private ConnectionCapabilities() {}

  static JSONArray declaredInputs(String model, JSONArray catalog) {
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
    return modes;
  }

  // An absent or unrecognized declaration is not proof that images are unsupported.
  static boolean excludesImage(String model, JSONArray catalog) {
    JSONArray modes = declaredInputs(model, catalog);
    for (int i=0; i<modes.length(); i++) if ("image".equals(modes.optString(i))) return false;
    return modes.length()>0;
  }

  static JSONObject viewUnavailable() throws JSONException {
    return new JSONObject().put("error","image_input_unsupported")
        .put("viewed",false)
        .put("alternatives","Use attachment_read mode info for metadata and the local path. Use text only for text or DOCX. For visual content use an available local extraction tool or an image-capable model.");
  }

  // Rewrite only the receipt of this read in the outbound request. The native
  // thread and all other tool calls (including completed writes) remain intact.
  static boolean rejectView(JSONObject request, String id) throws JSONException {
    if (id==null || id.isEmpty()) return false;
    JSONArray rows=request.optJSONArray("input");
    boolean issued=false;
    JSONObject result=null;
    for(int i=0; rows!=null && i<rows.length(); i++) {
      JSONObject row=rows.optJSONObject(i);
      if(row==null || !id.equals(row.optString("call_id"))) continue;
      String type=row.optString("type");
      if ("function_call".equals(type) && !issued && "attachment_read".equals(row.optString("name"))) issued=true;
      else if ("function_call_output".equals(type) && issued && result==null) result=row;
      else return false;
    }
    if(result==null) return false;
    result.put("output",viewUnavailable().toString());
    return true;
  }

  static JSONObject describe(JSONObject cfg, String model, String effort, JSONArray catalog,
      boolean generationInScope, JSONObject image, boolean hasImageDefault) throws JSONException {
    JSONObject result = new JSONObject().put("configured", cfg != null);
    // A local interface declaration never claims that a provider can generate this output.
    result.put("generation", new JSONObject()
        .put("unbound",new JSONArray().put("video").put("audio").put("3d"))
        .put("state","no_registered_adapter").put("canGenerateUnbound",false)
        .put("assetFields",new JSONArray().put("id").put("mime").put("bytes").put("sha256"))
        .put("next","inspect_project_routines"))
        .put("smartRouting",new JSONObject().put("enabled",false).put("initialization",cfg==null?"connection_required":"local_review")
            .put("providerEvaluation",false).put("manualTrial","settings_confirmation_only"));
    if (cfg == null) return result;
    JSONObject selection = new JSONObject().put("selected", !model.isEmpty())
        .put("effort", ChatWire.MANUAL_EFFORTS.contains(effort) ? effort : "default");
    result.put("model", selection);
    JSONArray modes = declaredInputs(model, catalog);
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
