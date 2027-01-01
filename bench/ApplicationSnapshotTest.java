package app.vivy.android;

import org.json.*;

public class ApplicationSnapshotTest {
  static final String path="application/skills/demo/skill.json";
  static final String html="<img src='{{asset:images/a.png}}'>";
  static JSONObject spec(int version,String body)throws Exception {
    return new JSONObject().put("id","demo").put("version","1.0."+version).put("document",body);
  }
  static JSONArray assets(String name)throws Exception {
    return new JSONArray().put(new JSONObject().put("path",name).put("mime","image/png").put("base64","YQ=="));
  }
  static JSONObject record(ApplicationSnapshot s)throws Exception {
    return new JSONObject().put("version",s.spec.getString("version")).put("files",new JSONObject(s.files)).put("digest",s.revision);
  }
  interface Attempt { void run() throws Exception; }
  static void reject(String code,Attempt action)throws Exception {
    try { action.run(); throw new AssertionError(code); }
    catch(IllegalArgumentException e){if(!code.equals(e.getMessage()))throw e;}
  }
  public static void main(String[] args)throws Exception {
    ApplicationSnapshot a=ApplicationSnapshot.stage(path,spec(0,"legacy"),null,null);
    JSONArray files=assets("images/a.png");
    ApplicationSnapshot b=ApplicationSnapshot.stage(path,spec(1,html),files,a);
    JSONObject disk=new JSONObject(record(b).toString());
    if(!ApplicationSnapshot.read(disk,path,false).rendered.equals("<img src='data:image/png;base64,YQ=='>"))throw new AssertionError();
    for(String name:new String[]{"../a","/a","a//b","a%2fb","a\\b","a/../a","a?b","a:b"})
      reject("invalid_asset_path",()->ApplicationSnapshot.stage(path,spec(2,html),assets(name),b));
    reject("missing_asset",()->ApplicationSnapshot.stage(path,spec(2,html),new JSONArray(),b));
    reject("invalid_asset_path",()->ApplicationSnapshot.stage(path,spec(2,html),assets("images/a.png").put(files.get(0)),b));
    JSONArray large=assets("images/a.png");
    large.getJSONObject(0).put("base64","A".repeat(80000));
    reject("expanded_document_too_large",()->ApplicationSnapshot.stage(path,spec(2,html.repeat(6)+"x".repeat(33000)),large,b));
    disk.getJSONObject("files").remove("application/skills/demo/resources/v1/index.json");
    reject("invalid_asset_snapshot",()->ApplicationSnapshot.read(disk,path,false));
    if(!ApplicationSnapshot.read(disk,path,true).rendered.equals("legacy"))throw new AssertionError();
    disk.getJSONObject("files").put("application/skills/demo/previous.json","{}");
    reject("invalid_previous_version",()->ApplicationSnapshot.read(disk,path,true));
    ApplicationSnapshot c=ApplicationSnapshot.stage(path,spec(2,"third"),null,b);
    if(!ApplicationSnapshot.read(record(c),path,true).rendered.equals(b.rendered))throw new AssertionError();
    reject("invalid_revision",()->ApplicationSnapshot.read(record(c),path.replace("demo","other"),false));
    System.out.println("Snapshot contract passed");
  }
}
