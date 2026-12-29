package app.vivy.android;

import org.json.*;

public final class ConnectionCapabilitiesTest {
  static void check(boolean ok) { if (!ok) throw new AssertionError(); }
  static JSONObject read(JSONObject cfg, JSONArray catalog, boolean allowed, boolean selected, String route) throws Exception {
    JSONObject out = ConnectionCapabilities.describe(cfg, "private-model", "high", catalog, allowed, cfg, selected);
    JSONObject media=out.getJSONObject("generation");
    check(media.getJSONArray("unbound").length()==3 && !media.getBoolean("canGenerateUnbound"));
    check("no_registered_adapter".equals(media.getString("state")));
    check(!out.getJSONObject("smartRouting").getBoolean("enabled"));
    check("local_review".equals(out.getJSONObject("smartRouting").getString("initialization")));
    check(!out.getJSONObject("smartRouting").getBoolean("providerEvaluation"));
    check("settings_confirmation_only".equals(out.getJSONObject("smartRouting").getString("manualTrial")));
    check(out.getString("imageGeneration").equals(route));
    check(out.getJSONObject("model").getString("effort").equals("high"));
    for (String secret : new String[]{"private","@","https","chatgpt","token","pin","url","account","credential","secret"})
      check(!out.toString().contains(secret));
    return out.getJSONObject("model");
  }
  public static void main(String[] args) throws Exception {
    JSONObject absent = ConnectionCapabilities.describe(null, "", "", null, false, null, false);
    check("connection_required".equals(absent.getJSONObject("smartRouting").getString("initialization")));
    check(!absent.getBoolean("configured") && !absent.has("model") && !absent.has("imageGeneration"));
    JSONObject cfg = new JSONObject().put("url","https://private.invalid/v1/responses")
        .put("token","secret").put("email","person@private.invalid").put("pin","private-pin")
        .put("displayName","private-name").put("model","private-model").put("imageModel","secret");
    JSONArray catalog = new JSONArray("[{id:'other',input_modalities:[video]}," +
        "{id:'private-model',name:'private-name',input_modalities:[image,text,image,'secret', 'a@private.invalid']}]");
    check(!ConnectionCapabilities.excludesImage("private-model",catalog));
    check(!ConnectionCapabilities.excludesImage("private-model",null));
    check(!ConnectionCapabilities.excludesImage("private-model",new JSONArray("[{id:other,input_modalities:[text]}]")));
    check(!ConnectionCapabilities.excludesImage("private-model",new JSONArray("[{id:'private-model',input_modalities:[unknown]}]")));
    check(ConnectionCapabilities.excludesImage("private-model",new JSONArray("[{id:'private-model',input_modalities:[text]}]")));
    JSONObject unavailable=ConnectionCapabilities.viewUnavailable();
    check(!unavailable.getBoolean("viewed") && unavailable.getString("alternatives").contains("mode info"));
    JSONArray rows=new JSONArray("[{type:function_call,name:project_edit,call_id:write,arguments:'{}'},"+
        "{type:function_call_output,call_id:write,output:committed},"+
        "{type:function_call,name:attachment_read,call_id:view,arguments:'{}'},"+
        "{type:function_call_output,call_id:view,output:pending}]");
    JSONObject request=new JSONObject().put("input",rows).put("tools",new JSONArray());
    String before=request.toString();
    check(!ConnectionCapabilities.rejectView(request,"write"));
    check(!ConnectionCapabilities.rejectView(request,"missing"));
    check(request.toString().equals(before));
    check(ConnectionCapabilities.rejectView(request,"view"));
    check(rows.length()==4 && rows.getJSONObject(1).getString("output").equals("committed"));
    check(new JSONObject(rows.getJSONObject(3).getString("output")).getString("error").equals("image_input_unsupported"));
    JSONArray messages=new ChatWire().encode(request,"test").getJSONArray("messages");
    int writes=0,denials=0;
    for(int n=0;n<messages.length();n++){
      JSONObject m=messages.getJSONObject(n);
      if(m.optString("tool_call_id").equals("write") && m.optString("content").equals("committed"))writes++;
      if(m.optString("tool_call_id").equals("view") && m.optString("content").contains("image_input_unsupported"))denials++;
    }
    check(writes==1 && denials==1 && !messages.toString().contains("image_url"));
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
