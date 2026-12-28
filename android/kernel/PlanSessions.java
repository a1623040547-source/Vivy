package app.vivy.android;

import android.content.SharedPreferences;
import java.io.IOException;
import java.util.*;
import org.json.*;

// Only a registration reference enters the connection book. OAuth secrets and consent
// never follow a shared folder to a different Android installation.
final class PlanSessions {
  private final Gateway gateway;
  private final SharedPreferences prefs;
  private static final Object LOCK=new Object();
  PlanSessions(Gateway gateway) {
    this.gateway=gateway;
    prefs=gateway.context.getSharedPreferences("local_oauth",0);
  }
  private JSONObject read(String key) throws Exception {
    String sealed=prefs.getString(key,"");
    return sealed.isEmpty()?null:gateway.open(sealed);
  }
  private void write(String key,JSONObject value) throws Exception {
    if(!prefs.edit().putString(key,gateway.seal(value)).commit())throw new IOException("storage");
  }
  private String account(JSONObject auth) throws Exception {
    return Gateway.hash(new JSONArray().put(auth.getString("issuer")).put(auth.getString("subject"))
        .put(auth.getString("client_id")).toString().getBytes("UTF-8"));
  }
  JSONObject identity(JSONObject auth) throws Exception {
    String id=account(auth);
    JSONObject item=new JSONObject();
    for(String key:new String[]{"issuer","subject","client_id","email","ext_agent_host_id"})
      item.put(key,auth.optString(key));
    String email=auth.optString("email");
    item.put("label","ChatGPT · "+(email.isEmpty()?"":email+" · ")+id.substring(0,6));
    write("account:"+id,item);
    return item;
  }
  boolean allowsBackground(JSONObject cfg) {
    if(!cfg.optBoolean("background"))return false;
    try {
      JSONObject auth=read("session:"+cfg.getString("token"));
      return auth!=null&&auth.optBoolean("background")&&ChatGptOAuth.canUsePlan(auth);
    } catch(Exception unavailable){return false;}
  }
  List<JSONObject> accounts() {
    List<JSONObject> out=new ArrayList<>();
    for(String key:prefs.getAll().keySet())if(key.startsWith("account:"))try {
      JSONObject item=read(key);
      if(item!=null&&!prefs.contains("session:"+key.substring(8)))out.add(item);
    } catch(Exception ignored){}
    return out;
  }
  JSONObject registration(String revision,boolean add) {
    if(!add&&!revision.isEmpty())try {
      JSONObject cfg=gateway.open(revision);
      if(cfg.optBoolean("chatgpt"))return read("account:"+cfg.getString("token"));
    } catch(Exception ignored){}
    return null;
  }

  void save(String expected,boolean add,JSONObject auth,String model,boolean background) throws Exception {
    synchronized(LOCK) {
      JSONObject old=add||expected.isEmpty()?null:gateway.open(expected);
      if(old!=null&&!old.optBoolean("chatgpt"))throw new IOException("Changed connection");
      if(auth==null)auth=read("session:"+old.getString("token"));
      if(auth==null||!ChatGptOAuth.canUsePlan(auth)||!model.matches("[A-Za-z0-9._:/-]{1,120}"))
        throw new ModelFailure("auth");
      String id=account(auth),key="session:"+id;
      if(old!=null&&read("account:"+old.getString("token"))!=null&&!id.equals(old.getString("token")))
        throw new ModelFailure("auth");
      JSONObject prior=read(key);
      if(prior!=null&&old==null)throw new IOException("Already connected");
      JSONObject cfg=new JSONObject().put("chatgpt",true).put("token",id).put("pin","")
          .put("url",PlanTransport.RESPONSES).put("model",model).put("imageModel","")
          .put("displayName",identity(auth).getString("label")).put("background",background);
      String revision=gateway.seal(cfg);
      JSONObject local=new JSONObject(auth.toString()).put("background",background);
      write(key,local);
      try { ConnectionFolder.store(gateway,expected,revision,add,null); }
      catch(Exception e) {
        if(prior==null)prefs.edit().remove(key).commit();else write(key,prior);
        throw e;
      }
    }
  }
  JSONObject credentials(JSONObject cfg,String url,boolean post,boolean foreground) throws Exception {
    PlanTransport.authorize(cfg,url,post,foreground);
    synchronized(LOCK) {
      String key="session:"+cfg.getString("token");
      JSONObject auth=read(key);
      if(auth==null||!ChatGptOAuth.canUsePlan(auth))throw new ModelFailure("auth");
      if(!foreground&&!auth.optBoolean("background"))throw new ModelFailure("plan_background");
      if(auth.getLong("expires_at")<=System.currentTimeMillis()+60000) {
        try {
          JSONObject fresh=ChatGptOAuth.refresh(auth);
          if(!account(fresh).equals(cfg.getString("token")))throw new ModelFailure("auth");
          fresh.put("background",auth.optBoolean("background"));
          write(key,fresh);
          auth=fresh;
        } catch(IOException error) {
          if(!"reauth_required".equals(error.getMessage()))throw error;
          prefs.edit().remove(key).commit();
          throw new ModelFailure("auth");
        }
      }
      if(!ChatGptOAuth.canUsePlan(auth))throw new ModelFailure("auth");
      return new JSONObject().put("pin","").put("token",auth.getString("access_token"));
    }
  }
  boolean disconnect(String expected) throws Exception {
    JSONObject auth;
    synchronized(LOCK) {
      JSONObject cfg=gateway.open(expected);
      String key="session:"+cfg.getString("token");
      auth=cfg.optBoolean("chatgpt")?read(key):null;
      ConnectionFolder.store(gateway,expected,"");
      if(auth!=null&&!prefs.edit().remove(key).commit())throw new IOException("storage");
    }
    return auth==null||ChatGptOAuth.revoke(auth);
  }
}
