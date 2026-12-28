package app.vivy.android;

import java.io.IOException;
import java.util.*;
import org.json.JSONObject;

/** Same document for a Keystore-sealed local book and a passphrase-protected folder. */
final class ConnectionBook {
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

  void update(JSONObject cfg,boolean add,String choose) throws Exception {
    String id=active();
    if(choose!=null) {
      entries.getJSONObject(choose);
      id=choose;
    } else if(cfg==null) {
      entries.remove(id);
      id=entries.length()==0?"":entries.keys().next();
    } else {
      if(add||id.isEmpty())id=UUID.randomUUID().toString();
      entries.put(id,cfg);
    }
    data.put("active",id);
  }

  // Retain the destination selection. Never replace an existing record on an ID collision.
  void importLocal(ConnectionBook local) throws Exception {
    Iterator<String> ids=local.entries.keys();
    boolean empty=entries.length()==0;
    while(ids.hasNext()) {
      String source=ids.next(),dest=source;
      JSONObject cfg=local.entries.getJSONObject(source);
      if(entries.has(dest) && !entries.getJSONObject(dest).toString().equals(cfg.toString()))
        dest=UUID.randomUUID().toString();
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
