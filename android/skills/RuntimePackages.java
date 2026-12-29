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
      String dir=SkillAssembly.roots(files.keys()).get(id);
      SkillImport.check(dir!=null);
      JSONObject spec=new JSONObject(files.getString(dir+"skill.json"));
      SkillImport.check(id.matches(SkillImport.ID) && id.equals(spec.getString("id")) &&
          spec.getString("runtime").equals("runtime") && !spec.has("nativeEntry"));
      boolean enabled=record.getBoolean("enabled");
      for(Iterator<String> names=files.keys();names.hasNext();){
        String path=names.next();
        SkillImport.check(SkillAssembly.owns(dir,path) && !path.startsWith(dir+"native/") &&
            (path.endsWith(".json") || path.endsWith(".svg") || (path.endsWith(".png") && path.equals(dir+spec.optString("icon")) && SourceTree.editable(path)) || path.endsWith("/AGENTS.md")));
        if(enabled)active.put(path,files.getString(path));
      }
    }
  }

  interface Loader {
    SkillImport fetch(String id,String url,String commit) throws Exception;
  }

  static String path(String id) { return SkillImport.ROOT+id+"/skill.json"; }

  static final class Pin {
    final String id,version,url,commit,digest;
    Pin(String key, JSONObject p)throws Exception{
      id=key;
      if(!id.matches(SkillImport.ID) || p==null || !(p.opt("version") instanceof String) || p.getString("version").length()>64
          || !p.getString("version").matches("[0-9]+[.][0-9]+[.][0-9]+"))throw new SkillImport.Conflict("dependency");
      version=p.getString("version");
      if(p.length()==1){url=commit=digest="";return;}
      if(p.length()!=4 || !(p.opt("repository") instanceof String) || !(p.opt("commit") instanceof String)
          || !(p.opt("digest") instanceof String) || !p.getString("commit").matches("[a-f0-9]{40}")
          || !p.getString("digest").matches("[a-f0-9]{64}")
          || !p.getString("repository").matches("https://github[.]com/[a-zA-Z0-9_-]{1,39}/[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,99}/?"))
        throw new SkillImport.Conflict("dependency");
      url=p.getString("repository");
      commit=p.getString("commit");
      digest=p.getString("digest");
    }
    boolean matches(JSONObject record)throws Exception {
      return version.equals(record.getString("version")) && (url.isEmpty() ||
          (digest.equals(record.getString("digest")) &&
           (url.substring("https://github.com/".length()).replaceFirst("/$","").replaceFirst("[.]git$","")+" @ "+commit)
             .equals(record.getString("source"))));
    }
  }

  static List<Pin> pins(JSONObject manifest)throws Exception{
    List<Pin> result=new ArrayList<>();
    if(!manifest.has("dependencies"))return result;
    JSONObject refs=manifest.optJSONObject("dependencies");
    if(refs==null || refs.length()>128)throw new SkillImport.Conflict("dependency");
    for(Iterator<String> it=refs.keys();it.hasNext();){
      String id=it.next();
      result.add(new Pin(id,refs.optJSONObject(id)));
    }
    return result;
  }

  private static JSONObject manifest(JSONObject record,String id)throws Exception {
    JSONObject files=record.getJSONObject("files");
    return new JSONObject(files.getString(SkillAssembly.path(files.keys(),id)));
  }

  // A disabled consumer can be restored later. Keep its pins until it is explicitly removed.
  private void protect(Map<String,JSONObject> changes,JSONObject live)throws Exception {
    Set<String> affected=new LinkedHashSet<>();
    for(Iterator<String> it=records.keys();it.hasNext();){
      String owner=it.next();
      if(!changes.containsKey(owner))protectPins(manifest(records.getJSONObject(owner),owner),changes,affected);
    }
    for(Iterator<String> it=live.keys();it.hasNext();){
      String file=it.next();
      if(SkillAssembly.appId(file)!=null)protectPins(new JSONObject(live.getString(file)),changes,affected);
    }
    if(!affected.isEmpty())throw new SkillImport.Conflict("referenced",String.join(", ",affected));
  }
  private static void protectPins(JSONObject source,Map<String,JSONObject> changes,Set<String> affected)throws Exception{
    for(Pin pin:pins(source))if(changes.containsKey(pin.id)){
      JSONObject next=changes.get(pin.id);
      if((next==null || !pin.matches(next)) && affected.size()<3)
        affected.add(source.optString("name",source.optString("id")));
    }
  }

  /** Immutable proposed catalog. Staging never writes to the actual shelf or changes the project. */
  public final class Plan {
    final List<SkillImport> additions=new ArrayList<>();
    final RuntimePackages next;
    private final JSONObject pending;
    private final Set<String> visiting=new HashSet<>(), done=new HashSet<>();
    private final JSONObject live;
    private final Loader loader;
    private final SkillScope scope;
    private int bytes;

    Plan(SkillImport root,JSONObject live,Loader loader)throws Exception{
      if(!root.replaces.isEmpty()){
        // A release review contains a delta, not a complete Skill package.
        // Resolve its requirements and incoming references on the resulting tree.
        JSONObject nextSource=new JSONObject();
        for(Iterator<String> it=live.keys();it.hasNext();){
          String key=it.next();
          if(!root.removals.contains(key))nextSource.put(key,live.get(key));
        }
        for(Map.Entry<String,String> edit:root.files.entrySet())nextSource.put(edit.getKey(),edit.getValue());
        live=nextSource;
        JSONObject release=new JSONObject().put("version",root.version).put("digest",root.digest).put("source",root.source);
        protect(Collections.singletonMap(root.id,release),live);
        if(SkillScope.affected(live,Collections.singletonMap(root.id,root.version)))
          throw new SkillImport.Conflict("referenced","Vivy");
      }
      this.live=live;
      this.scope=new SkillScope(live,"");
      this.loader=root.dataOnly?loader:null;
      pending=new JSONObject(records.toString());
      if(root.dataOnly)stage(root);
      visit(root.id,root.replaces.isEmpty()
          ?new JSONObject(root.files.get(SkillAssembly.path(root.files.keySet().iterator(),root.id)))
          :new JSONObject(live.getString(SkillAssembly.path(live.keys(),root.id))));
      if(root.dataOnly){
        Map<String,JSONObject> changes=new HashMap<>();
        for(SkillImport item:additions)changes.put(item.id,pending.getJSONObject(item.id));
        protect(changes,live);
      }
      next=root.dataOnly?new RuntimePackages(pending.toString()):RuntimePackages.this;
    }

    boolean belongsTo(RuntimePackages shelf){return shelf==RuntimePackages.this;}

    private void stage(SkillImport item)throws Exception{
      if(!item.dataOnly)throw new SkillImport.Conflict("native_dependency");
      if(SkillAssembly.path(live.keys(),item.id)!=null)throw new SkillImport.Conflict("existing");
      JSONObject prior=records.optJSONObject(item.id);
      JSONObject record=new JSONObject().put("name",item.name).put("version",item.version)
          .put("source",item.source).put("digest",item.digest).put("files",new JSONObject(item.files))
          .put("enabled",prior==null || prior.getBoolean("enabled"));
      bytes+=record.toString().getBytes(StandardCharsets.UTF_8).length;
      SkillImport.check(bytes<=SkillImport.LIMIT && additions.size()<128);
      additions.add(item);
      pending.put(item.id,record);
    }

    private void visit(String id,JSONObject source)throws Exception {
      if(done.contains(id))return;
      if(!visiting.add(id))throw new SkillImport.Conflict("cycle");
      for(Pin pin:pins(source)){
        try {
          resolve(pin);
        } catch (SkillImport.Conflict failure) {
          if (!failure.related.isEmpty()) throw failure;
          throw new SkillImport.Conflict(failure.getMessage(), pin.id+" "+pin.version);
        }
      }
      visiting.remove(id);
      done.add(id);
    }

    private void resolve(Pin pin)throws Exception {
        String child=pin.id;
        if(visiting.contains(child))throw new SkillImport.Conflict("cycle");
        String reason=scope.reason(child,pin.version,false);
        if(!reason.isEmpty() && !reason.equals("outside_project"))throw new SkillImport.Conflict("binding");
        JSONObject record=pending.optJSONObject(child);
        String manifest=SkillAssembly.path(live.keys(),child);
        if(manifest!=null){
          JSONObject built=new JSONObject(live.getString(manifest));
          if(record!=null || !pin.url.isEmpty() || !child.equals(built.optString("id"))
              || built.optInt("schema")!=2 || built.optInt("hostApi")!=1
              || !pin.version.equals(built.optString("version")))
            throw new SkillImport.Conflict("dependency");
          visit(child,built);
          return;
        }
        if(pin.url.isEmpty() && !records.has(child))throw new SkillImport.Conflict("missing_dependency");
        if(record==null){
          if(loader==null || pin.url.isEmpty())throw new SkillImport.Conflict("missing_dependency");
          SkillImport fetched=loader.fetch(child,pin.url,pin.commit);
          if(!child.equals(fetched.id))throw new SkillImport.Conflict("dependency");
          stage(fetched);
          record=pending.getJSONObject(child);
        }
        if(!record.getBoolean("enabled"))throw new SkillImport.Conflict("disabled_dependency");
        if(!pin.matches(record))throw new SkillImport.Conflict("dependency");
        visit(child,manifest(record,child));
    }
  }

  Plan plan(SkillImport item,JSONObject live,Loader loader)throws Exception{
    return new Plan(item,live,loader);
  }

  RuntimePackages install(SkillImport item)throws Exception{
    SkillImport.check(item.dataOnly);
    return plan(item,new JSONObject(),null).next;
  }

  RuntimePackages change(String id,String digest,Boolean enabled)throws Exception{
    return change(id,digest,enabled,new JSONObject());
  }
  RuntimePackages change(String id,String digest,Boolean enabled,JSONObject live) throws Exception {
    JSONObject next=new JSONObject(records.toString()), item=next.optJSONObject(id);
    if(item==null || !item.getString("digest").equals(digest))throw new SkillImport.Conflict("stale");
    if(!Boolean.TRUE.equals(enabled))protect(Collections.singletonMap(id,null),live);
    else {
      // Recheck bindings against the installed host after an upgrade; never fetch on enable.
      JSONObject files=item.getJSONObject("files");
      Map<String,String> source=new TreeMap<>();
      for(Iterator<String> it=files.keys();it.hasNext();){
        String key=it.next();
        source.put(key,files.getString(key));
      }
      plan(new SkillImport(live,item.getString("source"),digest,source),live,null);
    }
    if(enabled==null)next.remove(id);
    else item.put("enabled",enabled);
    return new RuntimePackages(next.toString());
  }
}
