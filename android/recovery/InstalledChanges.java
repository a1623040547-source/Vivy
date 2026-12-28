package app.vivy.android;

import android.database.Cursor;
import java.util.*;
import org.json.*;

/** A former installed tree is evidence. A branch, import or draft alone is not.
 * Prepare a single reviewed rebuild; never put native manifests into live. */
final class InstalledChanges {
  final boolean historical;
  final String names;
  final SkillImport candidate;
  final JSONObject live;
  final RuntimePackages packages;
  private InstalledChanges(boolean historical,String names,SkillImport candidate,JSONObject live,RuntimePackages packages) {
    this.historical=historical;this.names=names;this.candidate=candidate;this.live=live;this.packages=packages;
  }

  private static Set<String> paths(JSONObject tree) {
    Set<String> keys=new HashSet<>();
    for(Iterator<String> it=tree.keys();it.hasNext();)keys.add(it.next());
    return keys;
  }

  static boolean withdrawn(JSONObject old,JSONObject next) {
    if(!old.has(SkillScope.FILE))return false;
    try {
      JSONObject refs=new JSONObject(old.getString(SkillScope.FILE));
      for(String id:paths(refs)){
        String path=RuntimePackages.path(id);
        if(old.has(path) && !next.has(path) &&
            "compiled".equals(new JSONObject(old.getString(path)).optString("runtime")))return true;
      }
    } catch(JSONException ignored) {
      // Malformed history is not a withdrawal receipt.
    }
    return false;
  }

  // Called on the workspace executor. Only a verified withdrawal is a barrier.
  static InstalledChanges previous(Versions v,RuntimePackages shelf) throws Exception {
    long base=Long.parseLong(v.get("apk.base","0"));
    long floor=Long.parseLong(v.get("installed.floor","0"));
    if(base<=floor)return null;
    JSONObject now=v.live;
    boolean historical=false;
    try(Cursor rows=v.db.rawQuery("SELECT id FROM versions WHERE evidence='Packaged seed' AND id<? AND id>=? ORDER BY id DESC",
        new String[]{""+base,""+floor})){
      while(rows.moveToNext()) {
        String rev=v.store.ref(rows.getLong(0));
        JSONObject old=v.store.read(rev);
        if(!old.has(SkillScope.FILE)){
          if(rows.getLong(0)==floor)return null;
          historical=true; // Legacy empty seeds may also indicate a deliberate withdrawal.
          continue;
        }
        JSONObject refs=new JSONObject(old.getString(SkillScope.FILE));
        if(refs.length()==0)return null;
        List<String> names=new ArrayList<>();
        Map<String,String> versions=new TreeMap<>();
        for(Iterator<String> it=refs.keys();it.hasNext();) {
          String id=it.next();
          if(!id.matches(SkillImport.ID)||!(refs.get(id) instanceof String))continue;
          String path=RuntimePackages.path(id);
          if(!old.has(path) || now.has(path))continue;
          JSONObject spec=new JSONObject(old.getString(path));
          if(!id.equals(spec.optString("id"))||!"compiled".equals(spec.optString("runtime"))||
              !refs.getString(id).equals(spec.optString("version")))continue;
          names.add(spec.getString("name"));
          versions.put(id,refs.getString(id));
        }
        if(names.isEmpty())return null;
        String title=String.join(", ",names);
        try {
          JSONObject next=EnvironmentStore.copy(now);
          JSONObject pins=new JSONObject(now.optString(SkillScope.FILE,"{}"));
          String head=v.store.history.head("state/catalog");
          JSONObject lines=head.isEmpty()?new JSONObject():new JSONObject(v.store.history.read(head).getString("editions.json")).getJSONObject("lines");
          List<SkillImport> modules=new ArrayList<>();
          for(Map.Entry<String,String> member:versions.entrySet()) {
            String id=member.getKey(), version=member.getValue(), dir=SkillImport.ROOT+id+"/";
            if(shelf.records.has(id)||pins.has(id))throw new SkillImport.Conflict("binding");
            JSONObject spec=new JSONObject(old.getString(RuntimePackages.path(id)));
            String name=SkillImport.historyName(spec.getString("name"));
            JSONObject list=lines.optJSONObject(name);
            JSONObject pair=list==null?null:list.optJSONObject(version);
            if(pair!=null) {
              JSONObject before=v.store.history.read(pair.getString("before"));
              JSONObject after=v.store.history.read(pair.getString("after"));
              if(!old.getString(RuntimePackages.path(id)).equals(after.optString(RuntimePackages.path(id))))
                throw new SkillImport.Conflict("binding");
              // The installed module is authoritative, including its deletions.
              // Only replay outside changes still present in that installation.
              for(JSONObject tree:Arrays.asList(before,after)){
                tree.remove(SkillScope.FILE);
                for(String key:paths(tree))if(key.startsWith(dir))tree.remove(key);
              }
              Set<String> paths=paths(before);
              paths.addAll(paths(after));
              for(String key:paths)if(!Objects.equals(before.opt(key),after.opt(key)) &&
                  (!Objects.equals(old.opt(key),after.opt(key)) || key.startsWith(SkillImport.ROOT)))
                throw new SkillImport.Conflict("conflict");
              JSONObject result=v.store.history.merge(before,next,after);
              if(result.getJSONArray("conflicts").length()!=0)throw new SkillImport.Conflict("conflict");
              next=result.getJSONObject("source");
            } else if(spec.has("sources")||spec.has("modules")||spec.has("rules"))
              throw new SkillImport.Conflict("unknown_base");
            // Retain local edits to the installed module. No remote download.
            Map<String,String> module=new TreeMap<>();
            for(Iterator<String> files=old.keys();files.hasNext();) {
              String path=files.next();
              if(path.startsWith(dir))module.put(path,old.getString(path));
            }
            for(String key:paths(now))if(key.startsWith(dir))throw new SkillImport.Conflict("existing");
            modules.add(new SkillImport(now,"local",rev,module));
            for(Map.Entry<String,String> file:module.entrySet())next.put(file.getKey(),file.getValue());
            pins.put(id,version);
          }
          next.put(SkillScope.FILE,pins.toString()+"\n");
          for(SkillImport item:modules)shelf.plan(item,next,null);
          return new InstalledChanges(historical,title,new SkillImport(now,next,title,rev),now,shelf);
        } catch(Exception conflict) {
          return new InstalledChanges(historical,title,null,now,shelf);
        }
      }
    }
    return null;
  }
}
