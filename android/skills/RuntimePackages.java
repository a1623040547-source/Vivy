package app.vivy.android;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Immutable catalog of removable data. A database or file commit publishes one entire revision. */
public final class RuntimePackages {
  final JSONObject records;
  final JSONObject active = new JSONObject();

  RuntimePackages(String text) throws Exception {
    SkillImport.check(text.getBytes(StandardCharsets.UTF_8).length<=SkillImport.LIMIT);
    records=new JSONObject(text);
    SkillImport.check(records.length()<=128);
    for(Iterator<String> it=records.keys();it.hasNext();){
      String id=it.next();
      JSONObject record=records.getJSONObject(id), files=record.getJSONObject("files");
      String dir=SkillImport.ROOT+id+"/";
      JSONObject spec=new JSONObject(files.getString(dir+"skill.json"));
      SkillImport.check(id.matches(SkillImport.ID) && id.equals(spec.getString("id")) &&
          spec.getString("runtime").equals("runtime") && !spec.has("nativeEntry"));
      boolean enabled=record.getBoolean("enabled");
      for(Iterator<String> names=files.keys();names.hasNext();){
        String path=names.next();
        SkillImport.check(path.startsWith(dir) && !path.startsWith(dir+"native/") &&
            (path.endsWith(".json") || path.endsWith(".svg") || path.endsWith("/AGENTS.md")));
        if(enabled)active.put(path,files.getString(path));
      }
    }
  }

  RuntimePackages install(SkillImport item) throws Exception {
    SkillImport.check(item.dataOnly);
    JSONObject next=new JSONObject(records.toString()), old=next.optJSONObject(item.id);
    JSONObject record=new JSONObject().put("name",item.name).put("version",item.version)
        .put("source",item.source).put("digest",item.digest).put("files",new JSONObject(item.files))
        .put("enabled",old==null || old.getBoolean("enabled"));
    return new RuntimePackages(next.put(item.id,record).toString());
  }

  RuntimePackages change(String id,String digest,Boolean enabled) throws Exception {
    JSONObject next=new JSONObject(records.toString()), item=next.optJSONObject(id);
    if(item==null || !item.getString("digest").equals(digest))throw new SkillImport.Conflict("stale");
    if(enabled==null)next.remove(id);
    else item.put("enabled",enabled);
    return new RuntimePackages(next.toString());
  }
}
