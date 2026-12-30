package app.vivy.android;

import android.database.Cursor;
import java.util.*;
import org.json.*;

/** A former installed tree is evidence. A branch, import or draft alone is not.
 * Prepare a single reviewed rebuild; never put native manifests into live. */
final class InstalledChanges {
  final boolean historical,overBudget;
  final String names;
  static final class Adaptation {
    final String name, version, original;
    final JSONObject before, after;
    final Set<String> paths;
    Adaptation(String name,String version,String original,JSONObject before,JSONObject after,Set<String> paths) {
      this.paths=Collections.unmodifiableSet(paths);
      this.name=name;this.version=version;this.original=original;this.before=before;this.after=after;
    }
  }
  final List<Adaptation> adaptations;
  final List<String> retained;
  final SkillImport candidate;
  final JSONObject live;
  final RuntimePackages packages;
  private InstalledChanges(boolean historical,boolean overBudget,String names,SkillImport candidate,JSONObject live,RuntimePackages packages,Set<String> retained,List<Adaptation> adaptations) {
    this.adaptations=Collections.unmodifiableList(adaptations);
    this.retained=Collections.unmodifiableList(new ArrayList<>(retained));
    this.historical=historical;this.overBudget=overBudget;this.names=names;this.candidate=candidate;this.live=live;this.packages=packages;
  }

  private static Set<String> paths(JSONObject tree) {
    Set<String> keys=new HashSet<>();
    for(Iterator<String> it=tree.keys();it.hasNext();)keys.add(it.next());
    return keys;
  }

  // Called on the workspace executor. Only a verified withdrawal is a barrier.
  static InstalledChanges previous(Versions v,RuntimePackages shelf) throws Exception {
    long base=Long.parseLong(v.get("apk.base","0"));
    JSONObject limits=new JSONObject(v.get("installed.withdrawals","{}"));
    JSONObject now=v.live;
    boolean historical=false;
    try(Cursor rows=v.db.rawQuery("SELECT id FROM versions WHERE evidence='Packaged seed' AND id<? ORDER BY id DESC",
        new String[]{""+base})){
      while(rows.moveToNext()) {
        long row=rows.getLong(0);
        String rev=v.store.ref(row);
        String cacheKey="installed.pins."+rev;
        String summary=v.get(cacheKey,"");
        JSONObject old=null;
        Map<String,String> pinsAtRow=new TreeMap<>();
        if(summary.isEmpty()){
          old=v.store.read(rev);
          pinsAtRow=InstalledModules.pinned(old);
          v.put(cacheKey,new JSONObject(pinsAtRow).toString());
        } else {
          JSONObject index=new JSONObject(summary);
          for(String key:paths(index))pinsAtRow.put(key,index.getString(key));
        }
        Map<String,String> versions=InstalledModules.missing(limits,now,pinsAtRow,row);
        if(versions.isEmpty()){historical=true;continue;}
        if(old==null)old=v.store.read(rev);
        Map<String,String> roots=SkillAssembly.roots(old.keys());
        List<String> names=new ArrayList<>();
        for(String id:versions.keySet())
          names.add(new JSONObject(old.getString(roots.get(id)+"skill.json")).getString("name"));
        String title=String.join(", ",names);
        try {
          JSONObject next=EnvironmentStore.copy(now);
          JSONObject pins=new JSONObject(now.optString(SkillScope.FILE,"{}"));
          String head=v.store.history.head("state/catalog");
          JSONObject catalog=head.isEmpty()?new JSONObject():new JSONObject(v.store.history.read(head).getString("editions.json"));
          JSONObject lines=catalog.optJSONObject("lines"),states=catalog.optJSONObject("states");
          JSONObject state=states==null?null:states.optJSONObject(UpgradeJournal.digest(old));
          JSONObject members=state==null?null:state.getJSONObject("members");
          List<Adaptation> adaptations=new ArrayList<>();
          Set<String> retained=new TreeSet<>();
          List<SkillImport> modules=new ArrayList<>();
          for(Map.Entry<String,String> member:versions.entrySet()) {
            String id=member.getKey(), version=member.getValue(), dir=roots.get(id);
            if(shelf.records.has(id)||pins.has(id))throw new SkillImport.Conflict("binding");
            JSONObject spec=new JSONObject(old.getString(roots.get(id)+"skill.json"));
            String name=SkillImport.historyName(spec.getString("name"));
            JSONObject list=lines==null?null:lines.optJSONObject(name);
            JSONObject pair=InstalledModules.edition(list,members,name,version);
            JSONObject stepBase=next;
            Set<String> kept=new TreeSet<>();
            if(pair!=null) {
              JSONObject before=v.store.history.read(pair.getString("before"));
              JSONObject after=v.store.history.read(pair.getString("after"));
              if(!old.getString(roots.get(id)+"skill.json").equals(after.optString(roots.get(id)+"skill.json")))
                throw new SkillImport.Conflict("binding");
              // The installed module is authoritative, including its deletions.
              // Only replay outside changes still present in that installation.
              for(JSONObject tree:Arrays.asList(before,after)){
                tree.remove(SkillScope.FILE);
                for(String key:paths(tree))if(SkillAssembly.owns(dir,key))tree.remove(key);
              }
              Set<String> paths=paths(before);
              paths.addAll(paths(after));
              for(String key:paths)if(!Objects.equals(before.opt(key),after.opt(key)) &&
                  (!Objects.equals(old.opt(key),after.opt(key)) || key.startsWith(SkillImport.ROOT)))
                throw new SkillImport.Conflict("conflict");
              JSONObject result=v.store.history.merge(before,next,after);
              JSONArray conflicts=result.getJSONArray("conflicts");
              next=result.getJSONObject("source");
              if(!InstalledModules.matchesReview(pair,now,after)){
                JSONArray prior=pair.getJSONArray("retained");
                for(int j=0;j<prior.length();j++)conflicts.put(prior.getString(j));
              }
              for(int i=0;i<conflicts.length();i++) {
                String path=conflicts.getString(i);
                // A review may omit a saved presentation edit, never replace host code.
                if(!path.matches("application/presentation/(screen|dialogs)[.]json") ||
                    !before.has(path) || !after.has(path) || !now.has(path))
                  throw new SkillImport.Conflict("conflict");
                if(!Objects.equals(stepBase.opt(path),now.opt(path)))
                  throw new SkillImport.Conflict("conflict");
                kept.add(path);
                retained.add(path);
                next.put(path,now.getString(path));
              }
              for(String path:retained)if(!Objects.equals(next.opt(path),now.opt(path)))
                throw new SkillImport.Conflict("conflict");
            } else if(spec.has("sources")||spec.has("modules")||spec.has("rules"))
              throw new SkillImport.Conflict("unknown_base");
            // Retain local edits to the installed module. No remote download.
            Map<String,String> module=new TreeMap<>();
            for(Iterator<String> files=old.keys();files.hasNext();) {
              String path=files.next();
              if(SkillAssembly.owns(dir,path))module.put(path,old.getString(path));
            }
            for(String key:paths(now))if(SkillAssembly.owns(dir,key))throw new SkillImport.Conflict("existing");
            modules.add(new SkillImport(now,"local",rev,module));
            for(Map.Entry<String,String> file:module.entrySet())next.put(file.getKey(),file.getValue());
            pins.put(id,version);
            next.put(SkillScope.FILE,pins.toString()+"\n");
            if(!kept.isEmpty()) {
              String original=members==null?version:members.optString(name,version);
              adaptations.add(new Adaptation(name,version,original,stepBase,EnvironmentStore.copy(next),kept));
            }
          }
          for(SkillImport item:modules)shelf.plan(item,next,null);
          return new InstalledChanges(historical,false,title,new SkillImport(now,next,title,rev),now,shelf,retained,adaptations);
        } catch(Exception conflict) {
          return new InstalledChanges(historical,conflict instanceof SkillImport.Capacity,title,null,now,shelf,Collections.emptySet(),Collections.emptyList());
        }
      }
    }
    return null;
  }
}
