package app.vivy.android;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** Stages a complete local application in the existing shelf transaction. */
final class ApplicationSnapshot {
  private static String hash(String text) throws Exception {
    byte[] digest=MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    StringBuilder out=new StringBuilder();
    for(byte b:digest)out.append(String.format("%02x",b));
    return out.toString();
  }

  private static void check(boolean ok,String code) {
    if(!ok)throw new IllegalArgumentException(code);
  }

  private static String folder(JSONObject spec) throws JSONException {
    String version=spec.getString("version");
    check(version.matches("1[.]0[.][0-9]{1,10}"),"invalid_version");
    return "resources/v"+version.substring(4)+"/";
  }

  private static String render(String html,JSONArray assets) throws Exception {
    if(assets==null)return html; // Legacy documents have no template syntax.
    check(assets.length()<=32,"too_many_assets");
    Map<String,String> urls=new HashMap<>();
    for(int i=0;i<assets.length();i++){
      JSONObject a=assets.optJSONObject(i);
      check(a!=null && a.opt("path") instanceof String && a.opt("mime") instanceof String &&
          a.opt("base64") instanceof String,"invalid_asset");
      String path=a.getString("path"), mime=a.getString("mime"), encoded=a.getString("base64");
      check(path.matches("(?:[a-zA-Z0-9_-]{1,48}/){0,5}[a-zA-Z0-9_-]{1,48}(?:[.][a-zA-Z0-9_-]{1,16})?")
          && !urls.containsKey(path),"invalid_asset_path");
      check(mime.matches("image/(png|jpeg|webp|gif|avif)|audio/(mpeg|ogg|wav|mp4)|video/(mp4|webm)|font/woff2?"),"invalid_asset_mime");
      check(!encoded.isEmpty() && encoded.length()<=96000 && encoded.matches("[A-Za-z0-9+/]+={0,2}")
          && encoded.length()%4==0 && Base64.getEncoder().encodeToString(Base64.getDecoder().decode(encoded)).equals(encoded),
          "invalid_asset_encoding");
      urls.put(path,"data:"+mime+";base64,"+encoded);
    }
    StringBuilder out=new StringBuilder();
    int start=0, at;
    while((at=html.indexOf("{{asset:",start))>=0){
      int end=html.indexOf("}}",at+8);
      check(end>=0,"invalid_asset_reference");
      String url=urls.get(html.substring(at+8,end));
      check(url!=null,"missing_asset");
      out.append(html,start,at).append(url);
      check(out.length()<=512000,"expanded_document_too_large");
      start=end+2;
    }
    check(out.length()+html.length()-start<=512000,"expanded_document_too_large");
    return out.append(html.substring(start)).toString();
  }

  final JSONObject spec;
  final String document, rendered, raw, bundle, revision;
  final JSONArray assets;
  final Map<String,String> files=new LinkedHashMap<>();

  private ApplicationSnapshot(String manifest,String data) throws Exception {
    raw=manifest;
    revision=hash(raw);
    spec=new JSONObject(raw);
    document=spec.getString("document");
    bundle=data;
    assets=data==null ? null : new JSONArray(data);
    rendered=render(document,assets);
  }

  static ApplicationSnapshot read(JSONObject record,String path,boolean previous) throws Exception {
    JSONObject files=record.getJSONObject("files");
    String root=path.substring(0,path.lastIndexOf('/')+1);
    String manifest=files.optString(path,"");
    check(hash(manifest).equals(record.getString("digest")),"invalid_revision");
    JSONObject app=new JSONObject(manifest);
    check(path.endsWith("/"+app.getString("id")+"/skill.json") && app.getString("version").equals(record.getString("version")),"invalid_revision");
    if(previous){
      check(app.has("previousHash"),"no_previous_version");
      manifest=files.optString(root+"previous.json","");
      check(hash(manifest).equals(app.getString("previousHash")),"invalid_previous_version");
      JSONObject old=new JSONObject(manifest);
      check(app.getString("id").equals(old.getString("id")),"invalid_previous_version");
      app=old;
    }
    String data=null;
    if(app.has("assetHash")){
      data=files.optString(root+folder(app)+"index.json","");
      check(hash(data).equals(app.getString("assetHash")),"invalid_asset_snapshot");
    }
    return new ApplicationSnapshot(manifest,data);
  }

  static boolean recoverable(JSONObject record,String path){
    try { read(record,path,true); return true; }
    catch(Exception invalid){ return false; }
  }

  static ApplicationSnapshot stage(String path,JSONObject app,JSONArray assets,ApplicationSnapshot prior) throws Exception {
    String root=path.substring(0,path.lastIndexOf('/')+1);
    String data=assets==null ? null : assets.toString();
    check(data==null || data.length()<=96000,"assets_too_large");
    if(data!=null)app.put("assetHash",hash(data));
    if(prior!=null)app.put("previousHash",prior.revision);
    String manifest=app.toString();
    check(manifest.length()<=96000,"package_too_large");
    ApplicationSnapshot next=new ApplicationSnapshot(manifest,data);
    next.files.put(path,manifest);
    if(data!=null)next.files.put(root+folder(app)+"index.json",data);
    if(prior!=null){
      next.files.put(root+"previous.json",prior.raw);
      if(prior.bundle!=null)next.files.put(root+folder(prior.spec)+"index.json",prior.bundle);
    }
    return next;
  }
}
