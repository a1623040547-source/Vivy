package app.vivy.android;

import org.json.*;

public final class ConnectionCapabilitiesTest {
  static void check(boolean ok) { if (!ok) throw new AssertionError(); }
  static JSONObject read(JSONObject cfg, JSONArray catalog, boolean allowed, boolean selected, String route) throws Exception {
    JSONObject out = ConnectionCapabilities.describe(cfg, "private-model", "high", catalog, allowed, cfg, selected);
    check(out.getString("imageGeneration").equals(route));
    check(out.getJSONObject("model").getString("effort").equals("high"));
    for (String secret : new String[]{"private","@","https","chatgpt","token","pin","url","account","credential","secret"})
      check(!out.toString().contains(secret));
    return out.getJSONObject("model");
  }
  public static void main(String[] args) throws Exception {
    JSONObject absent = ConnectionCapabilities.describe(null, "", "", null, false, null, false);
    check(!absent.getBoolean("configured") && absent.length() == 1);
    JSONObject cfg = new JSONObject().put("url","https://private.invalid/v1/responses")
        .put("token","secret").put("email","person@private.invalid").put("pin","private-pin")
        .put("displayName","private-name").put("model","private-model").put("imageModel","secret");
    JSONArray catalog = new JSONArray("[{id:'other',input_modalities:[video]}," +
        "{id:'private-model',name:'private-name',input_modalities:[image,text,image,'secret', 'a@private.invalid']}]");
    JSONObject selected = read(cfg,catalog,true,true,"unverified");
    check(selected.getJSONArray("declaredInputs").toString().equals("[\"text\",\"image\"]"));
    check(read(cfg,null,true,false,"model_required").isNull("declaredInputs"));
    check(read(cfg,new JSONArray("[{id:other,input_modalities:[image]}]"),false,true,"out_of_scope").isNull("declaredInputs"));
    read(cfg.put("chatgpt", true),catalog,true,true,"unsupported");
    JSONObject target=new JSONObject().put("url","https://image.invalid/v1/responses").put("token","image-secret");
    JSONObject split=ConnectionCapabilities.describe(cfg,"private-model","",null,true,target,true);
    check(split.getString("imageGeneration").equals("unverified") && !split.toString().contains("image-secret"));
    check(ConnectionCapabilities.describe(cfg,"private-model","",null,true,null,true)
        .getString("imageGeneration").equals("unsupported"));
    cfg.remove("chatgpt");
    read(cfg.put("url","https://api.deepseek.com/chat/completions"),catalog,true,true,"unsupported");
    read(cfg.put("url","https://private.invalid/v1/chat/completions"),catalog,true,true,"unverified");
    read(cfg.put("url","https://private.invalid/unrelated"),catalog,true,true,"unsupported");
    JSONObject legacy = ConnectionCapabilities.describe(cfg.put("url",""),"", "secret",null,true,cfg,true);
    check(!legacy.getJSONObject("model").getBoolean("selected") && !legacy.toString().contains("secret"));
    check(legacy.getString("imageGeneration").equals("unsupported"));
    System.out.println("Connection capabilities: fixed vocabulary, selected modalities, scope and unsupported routes passed");
  }
}
