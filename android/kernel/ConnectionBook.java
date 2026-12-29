package app.vivy.android;

import java.io.IOException;
import java.util.*;
import org.json.JSONObject;
import org.json.JSONArray;

/** Same document for a Keystore-sealed local book and an encrypted folder. */
final class ConnectionBook {
  static final String DEEPSEEK_URL = "https://api.deepseek.com/chat/completions";
  final JSONObject data, entries;
  ConnectionBook(JSONObject existing) throws Exception {
    data=existing!=null ? existing : new JSONObject().put("entries",new JSONObject()).put("active","");
    entries=data.getJSONObject("entries");
    selected();
  }

  String active() throws Exception { return data.getString("active"); }

  JSONObject selected() throws Exception {
    String id=active();
    return id.isEmpty() && entries.length()==0 ? null : entries.getJSONObject(id);
  }

  // A pinned request may finish after a label edit or image-default migration.
  static boolean sameTransport(JSONObject saved,JSONObject request) {
    if(saved.optString("url").isEmpty() || saved.optString("token").isEmpty())return false;
    for(String field:new String[]{"url","pin","token","model","chatgpt","background"})
      if(!saved.optString(field).equals(request.optString(field)))return false;
    return true;
  }

  static String safe(JSONObject cfg,String field) {
    String text=cfg.optString(field);
    for(String secret:new String[]{"token","pin"}) {
      String value=cfg.optString(secret);
      if(!value.isEmpty() && text.contains(value))return "";
    }
    return text;
  }

  static String label(JSONObject cfg) {
    String name=safe(cfg,"displayName").trim();
    if(!name.isEmpty())return name;
    if(DEEPSEEK_URL.equals(cfg.optString("url")) && cfg.optString("pin").isEmpty())return "DeepSeek";
    String model=safe(cfg,"model");
    return model.matches("[a-zA-Z0-9._:/-]{1,120}")?model:"";
  }

  Map<String,String> alternatives() throws Exception {
    Map<String,String> out=new LinkedHashMap<>();
    Map<String,Integer> counts=new HashMap<>();
    Iterator<String> ids=entries.keys();
    while(ids.hasNext()) {
      String id=ids.next();
      String name=label(entries.getJSONObject(id));
      counts.put(name,counts.getOrDefault(name,0)+1);
      if(!id.equals(active()))out.put(id,name);
    }
    out.replaceAll((id,name)->name.isEmpty()||counts.get(name)>1 ?
        (name.isEmpty()?"":name+" · ")+id.substring(0,Math.min(8,id.length())):name);
    return out;
  }

  // Local settings only. Preserve distinct connections even when labels coincide.
  Map<String,String> savedModels() throws Exception {
    Map<String,String> names=new LinkedHashMap<>();
    names.put(active(),label(selected()));
    names.putAll(alternatives());
    names.replaceAll((id,name)->{
      JSONObject cfg=entries.optJSONObject(id);
      String model=safe(cfg,"model");
      if(!model.matches("[a-zA-Z0-9._:/-]{1,120}")) model="";
      return name.isEmpty() || name.equals(model) ? model :
          (model.isEmpty() ? name : name+" · "+model);
    });
    return names;
  }

  // Project the same saved defaults for the settings review and the offline comparator.
  // A configured default is not proof of availability or permission to send a request.
  record DefaultModel(String label,String model,boolean current) {}
  Map<String,DefaultModel> defaults() throws Exception {
    Map<String,DefaultModel> result=new LinkedHashMap<>();
    if(selected()==null)return result;
    for(var row:savedModels().entrySet()){
      String id=row.getKey();
      JSONObject cfg=entries.getJSONObject(id);
      String model=safe(cfg,"model");
      if(!model.matches("[a-zA-Z0-9._:/-]{1,120}") || cfg.optString("token").isEmpty())model="";
      result.put(id,new DefaultModel(row.getValue(),model,id.equals(active())));
    }
    return result;
  }

  // Missing means the original same-provider behavior. Empty means explicitly disabled.
  private static String route(JSONObject cfg) {
    return cfg.has("imageProvider") ? cfg.optString("imageProvider","") : "self";
  }

  private static boolean eligible(JSONObject cfg) {
    if(cfg==null || cfg.optString("token").isEmpty())return false;
    try { ImageGeneration.endpoint(cfg); return true; }
    catch(Exception unsupported) { return false; }
  }

  // Resolve exactly one edge. Never inherit another chat profile's routing policy.
  private JSONObject provider(String id) throws Exception {
    JSONObject cfg="self".equals(id)?selected():entries.optJSONObject(id);
    if(id.isEmpty() || id.equals(active()) || !eligible(cfg))return null;
    return cfg;
  }

  JSONObject imageProvider() throws Exception {
    return selected()==null?null:provider(route(selected()));
  }

  JSONObject imageRoutes(String legacy) throws Exception {
    JSONObject chat=selected();
    if(chat==null)throw new IOException();
    JSONArray choices=new JSONArray();
    Map<String,String> names=alternatives();
    names.put("self",label(chat));
    for(Map.Entry<String,String> row:names.entrySet()) {
      String id=row.getKey();
      JSONObject target=provider(id);
      if(target==null)continue;
      String model="self".equals(route(target)) ?
          (target.has("imageModel")?safe(target,"imageModel"):legacy) : "";
      choices.put(new JSONObject().put("id",id).put("label",row.getValue()).put("model",model));
    }
    boolean enabled=imageProvider()!=null;
    return new JSONObject().put("choices",choices).put("selected",enabled?route(chat):"")
        .put("model",enabled?(chat.has("imageModel")?safe(chat,"imageModel"):legacy):"");
  }

  JSONObject withImageRoute(String id,String model) throws Exception {
    JSONObject chat=new JSONObject(selected().toString());
    if(id.isEmpty())return chat.put("imageProvider","").put("imageModel","");
    JSONObject target=provider(id);
    if(target==null || !model.matches("[a-zA-Z0-9._:/-]{1,120}"))
      throw new IOException("Invalid image connection");
    for(JSONObject cfg:new JSONObject[]{target,chat}) {
      for(String field:new String[]{"token","pin"}) {
        String secret=cfg.optString(field);
        if(!secret.isEmpty() && model.contains(secret))throw new IOException("Invalid image model");
      }
    }
    return chat.put("imageProvider",id).put("imageModel",model);
  }

  private void revokeImages(String target) throws Exception {
    Iterator<String> ids=entries.keys();
    while(ids.hasNext()) {
      JSONObject entry=entries.getJSONObject(ids.next());
      if(target.equals(route(entry)))entry.put("imageProvider","").put("imageModel","");
    }
  }

  void update(JSONObject cfg,boolean add,String choose) throws Exception {
    String id=active();
    if(choose!=null) {
      entries.getJSONObject(choose);
      id=choose;
    } else if(cfg==null) {
      if(!id.isEmpty())revokeImages(id);
      entries.remove(id);
      id=entries.length()==0?"":entries.keys().next();
    } else {
      if(add||id.isEmpty())id=UUID.randomUUID().toString();
      else {
        JSONObject old=entries.getJSONObject(id);
        boolean changed=false;
        for(String field:new String[]{"url","pin","token","chatgpt"})
          changed |= !old.optString(field).equals(cfg.optString(field));
        if(changed){
          revokeImages(id);
          cfg.put("imageProvider","").put("imageModel","");
        } else if(!cfg.has("imageProvider") && old.has("imageProvider")){
          cfg.put("imageProvider",route(old)).put("imageModel",old.optString("imageModel"));
        }
      }
      entries.put(id,cfg);
    }
    data.put("active",id);
  }

  // Retain the destination selection. Never replace an existing record on an ID collision.
  void importLocal(ConnectionBook local) throws Exception {
    Iterator<String> ids=local.entries.keys();
    boolean empty=entries.length()==0;
    Map<String,String> mapping=new LinkedHashMap<>();
    while(ids.hasNext()) {
      String source=ids.next(),dest=source;
      JSONObject cfg=local.entries.getJSONObject(source);
      if(entries.has(dest)){
        String ref=route(cfg);
        boolean external=!ref.isEmpty() && !"self".equals(ref);
        boolean sameTarget=!external || (entries.has(ref) && local.entries.has(ref)
            && sameTransport(entries.getJSONObject(ref),local.entries.getJSONObject(ref)));
        if(!sameTarget || !entries.getJSONObject(dest).toString().equals(cfg.toString()))
          dest=UUID.randomUUID().toString();
      }
      mapping.put(source,dest);
    }
    for(Map.Entry<String,String> row:mapping.entrySet()){
      String source=row.getKey(),dest=row.getValue();
      if(entries.has(dest))continue;
      JSONObject cfg=new JSONObject(local.entries.getJSONObject(source).toString());
      String provider=route(cfg);
      if(!provider.isEmpty() && !"self".equals(provider))
        cfg.put("imageProvider",mapping.getOrDefault(provider,""));
      entries.put(dest,cfg);
      if(empty && source.equals(local.active()))data.put("active",dest);
    }
  }

  void inheritImage(String legacy) throws Exception {
    if(!legacy.matches("[a-zA-Z0-9._:/-]{1,120}"))return;
    Iterator<String> ids=entries.keys();
    while(ids.hasNext()){
      JSONObject cfg=entries.getJSONObject(ids.next());
      if(!cfg.has("imageModel"))cfg.put("imageModel",legacy);
    }
  }

  static String credential(JSONObject prior,String endpoint,String pin,String supplied) throws Exception {
    if(!supplied.isEmpty())return supplied;
    if(prior!=null && endpoint.equals(prior.getString("url")) && pin.equals(prior.optString("pin")))
      return prior.getString("token");
    throw new IOException("A credential is required");
  }
}
