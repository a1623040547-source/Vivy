package app.vivy.android;

import org.json.*;
import java.util.*;
import java.io.IOException;

/** Names refer to real changes. Running state is derived from the actual source,
 * never advanced by a build, an installer callback or a switch of conversation. */
final class LocalEditions {
  private static final String INDEX="state/catalog", FILE="editions.json";
  private final Main host;
  private final LocalHistory repo;
  private final JSONObject index, lines, states, target, live, working;
  private final boolean self;
  private final String digest, running, thread;
  private final Map<String,JSONObject> trees=new HashMap<>();

  private LocalEditions(Main a, JSONObject source) throws Exception {
    host=a;
    thread=a.thread;
    target=a.space.target();
    if(target.optBoolean("unavailable") || !target.getString("root").isEmpty())
      throw new IOException("Open the project root");
    self=WorkspacePath.HOST.equals(target.getString("path"));
    repo=new LocalHistory(a,target.getString("id"));
    live=self?a.versions.live:a.space.projectSnapshot();
    working=self?(source==null?a.versions.draft:source):live;
    digest=UpgradeJournal.digest(working);
    running=working==live?digest:UpgradeJournal.digest(live);
    String ref=repo.head(INDEX);
    index=ref.isEmpty()?new JSONObject().put("lines",new JSONObject()).put("states",new JSONObject())
        :new JSONObject(repo.read(ref).getString(FILE));
    lines=index.getJSONObject("lines");
    states=index.getJSONObject("states");
  }

  private void store() throws Exception {
    repo.commit(INDEX,new JSONObject().put(FILE,index.toString()),"Record local composition");
  }

  private JSONObject tree(String ref) throws Exception {
    if(!trees.containsKey(ref))trees.put(ref,repo.read(ref));
    return trees.get(ref);
  }

  private JSONObject members(String key) throws Exception {
    JSONObject record=states.optJSONObject(key);
    if(record!=null)return new JSONObject(record.getJSONObject("members").toString());
    JSONObject src=key.equals(digest)?working:key.equals(running)?live:null;
    JSONObject found=new JSONObject();
    if(src==null)return found;
    // After an upstream upgrade, count a contribution only when merging it
    // into the actual tree would leave that tree byte-for-byte unchanged.
    for(String name:(Iterable<String>)lines::keys){
      JSONObject line=lines.getJSONObject(name);
      JSONArray tags=line.names();
      String match=null;
      boolean adapted=false, hasReviews=false;
      for(int i=0;i<line.length();i++)
        if(line.getJSONObject(tags.getString(i)).has("adaptedFrom")){hasReviews=true;break;}
      for(int i=line.length()-1;i>=0;i--){
        String tag=tags.getString(i);
        JSONObject pair=line.getJSONObject(tag);
        JSONObject after=tree(pair.getString("after"));
        // Files kept during review have no delta. A merge alone cannot
        // distinguish them from the original edition on an unrelated tree.
        if(!InstalledModules.matchesReview(pair,src,after))continue;
        JSONObject result=repo.merge(tree(pair.getString("before")),src,after);
        if(result.getJSONArray("conflicts").length()==0 &&
            EnvironmentStore.same(result.getJSONObject("source"),src)){
          if(!hasReviews){match=tag;break;}
          if(match!=null && (adapted || pair.has("adaptedFrom"))){match=null;break;}
          if(match==null){match=tag;adapted=pair.has("adaptedFrom");}
        }
      }
      if(match!=null)found.put(name,match);
    }
    return found;
  }

  private JSONObject describe() throws Exception {
    JSONObject active=members(running), draft=members(digest);
    JSONArray rows=new JSONArray();
    for(String name:(Iterable<String>)lines::keys){
      JSONObject line=lines.getJSONObject(name);
      JSONArray versions=new JSONArray();
      line.keys().forEachRemaining(versions::put);
      rows.put(new JSONObject().put("name",name).put("version",versions.getString(versions.length()-1))
          .put("active",active.has(name)).put("working",draft.has(name))
          .put("activeVersion",active.optString(name)).put("workingVersion",draft.optString(name))
          .put("history",versions.length()).put("versions",versions));
    }
    JSONObject out=new JSONObject().put("project",target.getString("projectName"))
        .put("draft",!running.equals(digest)).put("items",rows);
    if(self)out.put("build",host.versions.code);
    return out;
  }

  private String remember(JSONObject src,JSONObject selection,String message) throws Exception {
    String key=UpgradeJournal.digest(src);
    if(states.has(key))return states.getJSONObject(key).getString("head");
    String head=repo.commit("state/combinations",src,message);
    states.put(key,new JSONObject().put("head",head).put("members",new JSONObject(selection.toString())));
    return head;
  }

  private static String label(String raw) throws IOException {
    String value=raw.trim();
    if(!value.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} ._+()-]{0,59}"))throw new IOException("Invalid name");
    return value;
  }
  private static JSONObject failure(String code,String hint) throws Exception {
    return new JSONObject().put("ok",false).put("code",code).put("data",new JSONObject().put("hint",hint));
  }

  private JSONObject save(String name,String version,String start,String origin) throws Exception {
    JSONObject line=lines.optJSONObject(name);
    if(line==null)line=new JSONObject();
    if(line.has(version)) {
      if(digest.equals(line.getJSONObject(version).optString("digest")))return ok();
      return failure("conflict","Version already exists. Use another version for changed source.");
    }
    JSONObject prior=states.optJSONObject(start);
    if(prior==null || digest.equals(start))return failure("stale","Read editions before editing. Save only changed source.");
    String base=prior.getString("head");
    JSONObject set=members(start);
    // A new version includes the earlier contribution, but not unrelated later edits.
    if(set.has(name)){
      JSONObject old=line.getJSONObject(set.getString(name));
      JSONObject inverse=repo.merge(old.getString("after"),base,old.getString("before"));
      if(inverse.getJSONArray("conflicts").length()>0)return conflict(inverse,old);
      base=repo.commit("state/bases",inverse.getJSONObject("source"),"Isolate "+name);
    }
    String branch="changes/"+EnvironmentStore.hash(name);
    String previous=repo.head(branch);
    String after=repo.commit(branch,working,name+" "+version,
        previous.isEmpty()||previous.equals(base)?new String[]{base}:new String[]{previous,base});
    line.put(version,new JSONObject().put("before",base).put("after",after)
        .put("digest",digest).put("origin",origin));
    lines.put(name,line);
    set.put(name,version);
    remember(working,set,"Save "+name);
    states.getJSONObject(digest).put("members",set);
    index.put("base_"+EnvironmentStore.hash(thread),digest);
    store();
    return ok();
  }

  private JSONObject ok() throws Exception {
    return new JSONObject().put("ok",true).put("data",describe());
  }

  private JSONObject conflict(JSONObject result,JSONObject change) throws Exception {
    JSONArray paths=result.getJSONArray("conflicts");
    return failure("conflict","Working files unchanged. Inspect affected paths with versions_diff. Preserve both intents or ask which behavior to keep.")
        .put("data",new JSONObject().put("conflicts",paths).put("unchanged",true)
            .put("before",change.getString("before")).put("after",change.getString("after")));
  }

  private JSONObject compose(String name,String version,boolean remove) throws Exception {
    JSONObject line=lines.optJSONObject(name);
    if(line==null || !remove&&!line.has(version))return failure("not_found","Read editions for available versions.");
    JSONObject set=members(digest);
    if(!set.has(name)){
      for(String tag:(Iterable<String>)line::keys){
        if(!line.getJSONObject(tag).has("adaptedFrom"))continue;
        // An ambiguous or subsequently edited installation is not absent.
        for(String id:InstalledModules.pinned(working).keySet()){
          String path=SkillAssembly.path(working.keys(),id);
          if(name.equals(SkillImport.historyName(new JSONObject(working.getString(path)).getString("name"))))
            return failure("stale","Check the installed edition before changing it.");
        }
        break;
      }
    }
    if(remove && !set.has(name) && !states.has(digest))
      return failure("stale","Contribution not verified in this tree. Inspect versions_diff before adapting.");
    if(remove&&!set.has(name) || !remove&&version.equals(set.optString(name)))return ok();
    String ours=remember(working,set,"Keep current edits");
    JSONObject next=working;
    if(set.has(name)){
      JSONObject old=line.getJSONObject(set.getString(name));
      JSONObject result=repo.merge(old.getString("after"),ours,old.getString("before"));
      if(result.getJSONArray("conflicts").length()>0)return conflict(result,old);
      next=result.getJSONObject("source");
      set.remove(name);
      if(!remove)ours=repo.commit("state/bases",next,"Before "+name);
    }
    if(!remove){
      JSONObject add=line.getJSONObject(version);
      JSONObject reviewed=tree(add.getString("after"));
      if(!InstalledModules.matchesReview(add,next,reviewed))
        return failure("stale","The interface changed. Review the saved installation again.");
      JSONObject result=repo.merge(add.getString("before"),ours,add.getString("after"));
      if(result.getJSONArray("conflicts").length()>0)return conflict(result,add);
      next=result.getJSONObject("source");
      if(!InstalledModules.matchesReview(add,next,reviewed))
        return failure("stale","The saved interface no longer matches.");
      set.put(name,version);
    }
    JSONObject edits=new JSONObject();
    Set<String> keys=new TreeSet<>();
    working.keys().forEachRemaining(keys::add);
    next.keys().forEachRemaining(keys::add);
    for(String path:keys)if(!Objects.equals(working.opt(path),next.opt(path)))
      edits.put(path,next.has(path)?next.get(path):JSONObject.NULL);
    if(edits.length()==0)return ok();
    remember(next,set,(remove?"Remove ":"Apply ")+name);
    String resultId=UpgradeJournal.digest(next);
    store();
    return new JSONObject().put("ok",true).put("edits",edits).put("data",new JSONObject()
        .put("paths",edits.names()).put("staged",true).put("installed",false).put("revision",resultId));
  }

  static synchronized JSONObject list(Main host) throws Exception {
    return new LocalEditions(host,null).describe();
  }

  static synchronized JSONObject preview(Main host,String project,String name,String version,int offset) throws Exception {
    LocalEditions e=new LocalEditions(host,null);
    if(!e.target.getString("id").equals(project) || offset<0)throw new IOException("Project changed");
    JSONObject pair=e.lines.getJSONObject(name).getJSONObject(version);
    JSONObject result=LocalHistory.changedPaths(e.tree(pair.getString("before")),e.tree(pair.getString("after")),offset);
    JSONObject now=host.space.target();
    if(!e.thread.equals(host.thread) || now.optBoolean("unavailable") || !now.getString("root").isEmpty()
        || !project.equals(now.getString("id")))throw new IOException("Project changed");
    return result;
  }

  // The same Skill ID or display version alone does not prove source identity.
  // Keep the first immutable record. Later repository revisions use distinct local labels.
  private String releaseKey(JSONObject line,String version,String id,String source,String digest) throws Exception {
    if(line==null||!line.has(version))return version;
    JSONObject base=line.getJSONObject(version);
    String recorded=base.optString("origin");
    if(recorded.equalsIgnoreCase(source+" · "+digest))return version;
    if(!SkillImport.sameRepository(recorded,source) || recorded.regionMatches(true,0,source,0,source.length()))
      throw new SkillImport.Conflict("version_conflict");
    JSONObject prior=tree(base.getString("after"));
    String path=SkillAssembly.path(prior.keys(),id);
    if(path==null || !version.equals(new JSONObject(prior.getString(path)).optString("version")))
      throw new SkillImport.Conflict("version_conflict");
    String tag=label(version)+"+"+source.substring(source.length()-40);
    if(line.has(tag))SkillImport.verifyOrigin(line.getJSONObject(tag).getString("origin"),source,digest);
    return tag;
  }

  static synchronized JSONObject installedRelease(Main host,JSONObject draft,String id,String origin) throws Exception {
    String path=SkillAssembly.path(draft.keys(),id);
    if(path==null||!host.versions.live.has(path))return null;
    LocalEditions e=new LocalEditions(host,draft);
    if(!e.self)return null;
    JSONObject spec=new JSONObject(draft.getString(path));
    String name=SkillImport.historyName(spec.getString("name")),version=spec.getString("version");
    JSONObject line=e.lines.optJSONObject(name);
    if(!id.equals(spec.getString("id")) || line==null || !line.has(version))return null;
    String active=e.members(e.running).optString(name);
    if(!active.equals(version) && !active.startsWith(version+"+"))return null;
    version=active;
    String recorded=line.getJSONObject(version).optString("origin");
    String prefix=origin+" · ";
    if(!recorded.regionMatches(true,0,prefix,0,prefix.length())||!recorded.substring(prefix.length()).matches("[a-f0-9]{64}"))return null;
    if(!version.equals(e.members(e.running).optString(name)) ||
        !version.equals(e.members(e.digest).optString(name)))return null;
    return new JSONObject().put("id",id).put("name",name).put("version",spec.getString("version"))
        .put("digest",recorded.substring(prefix.length())).put("installed",true)
        .put("sameRevision",!line.getJSONObject(version).has("adaptedFrom"))
        .put("localVersion",version).put("adapted",line.getJSONObject(version).has("adaptedFrom"))
        .put("staged",false);
  }

  static synchronized void checkRelease(Main host,JSONObject draft,SkillImport item) throws Exception {
    if(item.dataOnly || !WorkspacePath.HOST.equals(host.space.target().optString("path")))return;
    LocalEditions e=new LocalEditions(host,draft);
    if(!e.self)return;
    JSONObject line=e.lines.optJSONObject(SkillImport.historyName(item.name));
    if(line==null || !line.has(item.version))return;
    // A previously seen tree cannot silently acquire a different Git origin.
    JSONObject proposed=EnvironmentStore.copy(draft);
    for(String path:item.removals)proposed.remove(path);
    for(Map.Entry<String,String> entry:item.files.entrySet())proposed.put(entry.getKey(),entry.getValue());
    String treeKey=UpgradeJournal.digest(proposed);
    if(e.states.has(treeKey)){
      String tag=e.members(treeKey).optString(SkillImport.historyName(item.name));
      if(!line.has(tag))throw new SkillImport.Conflict("version_conflict");
      SkillImport.verifyOrigin(line.getJSONObject(tag).optString("origin"),item.source,item.digest);
    }
    String prior=line.getJSONObject(item.version).optString("origin");
    if(item.version.equals(item.replaces)){
      String key=e.releaseKey(line,item.version,item.id,item.source,item.digest);
      String active=e.members(e.running).optString(SkillImport.historyName(item.name));
      if(active.equals(key) || !active.equals(e.members(e.digest).optString(SkillImport.historyName(item.name))) ||
          !line.has(active) || !SkillImport.sameRepository(line.getJSONObject(active).optString("origin"),item.source))
        throw new SkillImport.Conflict("existing");
    }else if(SkillAssembly.path(draft.keys(),item.id)!=null || SkillAssembly.path(e.live.keys(),item.id)!=null)
      SkillImport.verifyOrigin(prior,item.source,item.digest);
    else e.releaseKey(line,item.version,item.id,item.source,item.digest);
  }

  // Isolate exactly one tracked release, using the same inverse as remove_change.
  // No branch, working tree or selected versions are written during inspection.
  static synchronized JSONObject withoutRelease(Main host,JSONObject draft,String id,String origin) throws Exception {
    String path=SkillAssembly.path(draft.keys(),id);
    if(path==null || !host.versions.live.has(path))return draft;
    LocalEditions e=new LocalEditions(host,draft);
    if(!e.self)return draft;
    JSONObject spec=new JSONObject(draft.getString(path));
    String name=SkillImport.historyName(spec.getString("name")),version=spec.getString("version");
    JSONObject line=e.lines.optJSONObject(name);
    String active=e.members(e.running).optString(name);
    if(active.startsWith(version+"+"))version=active;
    JSONObject old=line==null?null:line.optJSONObject(version);
    if(old==null || !id.equals(spec.getString("id")) ||
        !SkillImport.sameRepository(old.optString("origin"),origin))return draft;
    JSONObject after=e.tree(old.getString("after")),before=e.tree(old.getString("before"));
    if(before.has(path) || !after.has(path) || !version.equals(e.members(e.running).optString(name)))
      throw new SkillImport.Conflict("existing");
    JSONObject inverse=e.repo.merge(after,draft,before);
    JSONArray conflicts=inverse.getJSONArray("conflicts");
    if(conflicts.length()>0) {
      StringJoiner paths=new StringJoiner("\n");
      for(int i=0;i<conflicts.length();i++)paths.add(conflicts.getString(i));
      throw new SkillImport.Conflict("patch",paths.toString());
    }
    if(!version.equals(e.members(e.digest).optString(name)))throw new SkillImport.Conflict("existing");
    return inverse.getJSONObject("source");
  }

  // Store the original pair while the exact pre-update tree is still available.
  // A rejected install only creates history. Only the source loaded on restart
  // determines which features are actually running.
  static synchronized boolean capture(Main host,JSONObject src,JSONObject review) throws Exception {
    return capture(host,src,review,null);
  }

  // A same-version delta leaves skills.json unchanged. Preserve unrelated
  // staged work by using the exact pre-edit tree instead of the running APK.
  static synchronized boolean capture(Main host,JSONObject src,JSONObject review,JSONObject before) throws Exception {
    LocalEditions e=new LocalEditions(host,src);
    if(!e.self || e.running.equals(e.digest))return false;
    boolean restoring=review!=null && review.getString("id").isEmpty() && "local".equals(review.getString("source"));
    if(!restoring && e.states.has(e.digest)){
      if(review==null)return true;
      String id=review.getString("id"),path=SkillAssembly.path(src.keys(),id);
      if(path==null)return false;
      String name=SkillImport.historyName(new JSONObject(src.getString(path)).getString("name"));
      String tag=e.members(e.digest).optString(name);
      JSONObject line=e.lines.optJSONObject(name);
      return line!=null && line.has(tag) && line.getJSONObject(tag).optString("origin")
          .equalsIgnoreCase(review.getString("source")+" · "+review.getString("sha256"));
    }
    JSONObject baseline=before==null?e.live:before;
    String after=host.versions.get("binding.after","");
    if(before==null && !after.isEmpty() && host.versions.get("draft","").equals(EnvironmentStore.PREFIX+after)){
      baseline=host.versions.store.read(host.versions.get("binding.before",""));
    }
    String start=UpgradeJournal.digest(baseline);
    JSONObject current=e.members(e.running);
    if(!e.states.has(start)){
      if(baseline!=e.live)current=new LocalEditions(host,baseline).members(start);
      e.remember(baseline,current,"Before update");
    }
    if(restoring){
      InstalledChanges prior=InstalledChanges.previous(host.versions,host.skills.getLibrary().getShelf().snapshot());
      if(prior==null || prior.candidate==null || !prior.candidate.digest.equals(review.getString("sha256")))return false;
      JSONObject restored=EnvironmentStore.copy(prior.live);
      for(Map.Entry<String,String> file:prior.candidate.files.entrySet())restored.put(file.getKey(),file.getValue());
      if(!EnvironmentStore.same(restored,src))return false;
      // Keep the original per-package refs and origins. Never index a bundle as one new Skill.
      JSONObject selection=e.members(e.digest);
      for(InstalledChanges.Adaptation change:prior.adaptations){
        JSONObject line=e.lines.getJSONObject(change.name);
        JSONObject original=line.getJSONObject(change.original);
        String existing=selection.optString(change.name);
        JSONObject priorPair=line.optJSONObject(existing);
        if(priorPair!=null && change.original.equals(priorPair.optString("adaptedFrom"))){
          JSONObject inverse=e.repo.merge(e.tree(priorPair.getString("after")),change.after,
              e.tree(priorPair.getString("before")));
          if(inverse.getJSONArray("conflicts").length()==0 &&
              EnvironmentStore.same(inverse.getJSONObject("source"),change.before))continue;
          return false;
        }
        String hash=UpgradeJournal.digest(change.after);
        String tag=change.version+"+local."+hash.substring(0,12);
        if(e.states.has(e.digest) && !tag.equals(selection.optString(change.name)))return false;
        if(line.has(tag)){
          JSONObject saved=line.getJSONObject(tag);
          if(!change.original.equals(saved.optString("adaptedFrom")) ||
              !EnvironmentStore.same(e.tree(saved.getString("before")),change.before) ||
              !EnvironmentStore.same(e.tree(saved.getString("after")),change.after))return false;
        }else{
          String base=e.repo.commit("state/bases",change.before,"Before adapting "+change.name);
          String head=e.repo.commit("state/bases",change.after,"Adapt "+change.name);
          line.put(tag,new JSONObject().put("before",base).put("after",head)
              .put("origin",original.optString("origin")).put("digest",hash)
              .put("adaptedFrom",change.original).put("retained",new JSONArray(change.paths)));
        }
        selection.put(change.name,tag);
      }
      e.remember(src,selection,"Restore installed modules");
      e.states.getJSONObject(e.digest).put("members",selection);
      e.store();
      return true;
    }
    String found="";
    JSONObject refs=new JSONObject(src.optString(SkillScope.FILE,"{}"));
    JSONObject old=new JSONObject(baseline.optString(SkillScope.FILE,"{}"));
    for(String id:(Iterable<String>)refs::keys){
      if(refs.opt(id) instanceof String && !refs.optString(id).equals(old.optString(id))){
        if(!found.isEmpty())return false;
        found=id;
      }
    }
    if(found.isEmpty() && review!=null){
      String id=review.optString("id");
      if(!id.isEmpty() && old.has(id) && refs.optString(id).equals(review.optString("version")) &&
          old.optString(id).equals(refs.optString(id)))found=id;
    }
    if(found.isEmpty())return false;
    JSONObject spec=new JSONObject(src.getString(SkillAssembly.path(src.keys(),found)));
    if(!found.equals(spec.getString("id"))||!refs.getString(found).equals(spec.getString("version")))return false;
    String name=SkillImport.historyName(spec.getString("name"));
    String origin=review!=null?review.optString("source")+" · "+review.optString("sha256"):e.digest;
    if(old.has(found) && !e.members(start).has(name))return false;
    String version=label(spec.getString("version"));
    JSONObject known=e.lines.optJSONObject(name);
    if(known!=null && known.has(version) && review!=null && found.equals(review.optString("id")))
      version=e.releaseKey(known,version,found,review.getString("source"),review.getString("sha256"));
    if(known!=null && known.has(version)){
      // Reapplying an unchanged edition to an upgraded host must not overwrite its history.
      if(!origin.equalsIgnoreCase(known.getJSONObject(version).optString("origin")))return false;
      JSONObject restored=e.members(e.digest);
      if(!version.equals(restored.optString(name)))return false;
      e.remember(src,restored,"Reapply "+name);
      e.store();
      return true;
    }
    return e.save(name,version,start,origin).optBoolean("ok");
  }

  static synchronized JSONObject execute(Main host,JSONObject q,java.util.function.BooleanSupplier valid) throws Exception {
    LocalEditions e=new LocalEditions(host,null);
    if(!valid.getAsBoolean())throw new IOException();
    return e.run(q,valid);
  }

  private JSONObject run(JSONObject q,java.util.function.BooleanSupplier valid) throws Exception {
    String op=q.getString("action");
    if(!target.getString("id").equals(host.task.optString("targetId")))
      return failure("stale","Project changed. Reopen its root and inspect editions.");
    String cursor="base_"+EnvironmentStore.hash(thread);
    if(op.equals("editions")){
      remember(live,members(running),"Project baseline");
      if(!states.has(digest))remember(working,members(digest),"Working source");
      index.put(cursor,digest);
      store();
      return ok();
    }
    String name=SkillImport.historyName(q.getString("name"));
    JSONObject line=lines.optJSONObject(name);
    String version=q.optString("version");
    if(q.has("purpose")) {
      JSONObject state=states.optJSONObject(digest);
      if(!self || line==null || !line.has(version) || state==null ||
          !GitDraft.matches(host.task.optJSONObject("gitReview"),q,thread,host.task.getString("taskId"),
              running,digest,state.optJSONObject("members")) ||
          !EnvironmentStore.same(tree(state.getString("head")),working) ||
          !valid.getAsBoolean() || host.versions.live!=live || host.versions.draft!=working)
        return failure("stale","No matching saved composition. No files were edited.");
      return new JSONObject().put("ok",true).put("sourceRevalidated",true).put("data",
          new JSONObject().put("revision",digest).put("revalidated",true).put("installed",false));
    }
    if(op.equals("record_change")){
      String start=index.optString(cursor);
      if(!states.has(start))return failure("stale","Call editions before editing.");
      return save(name,label(version),start,"local");
    }
    if(line==null) {
      for(String existing:(Iterable<String>)lines::keys)
        if(name.equalsIgnoreCase(existing))
          return failure("not_found","Names are case-sensitive. Use the exact name from editions: "+existing);
      return failure("not_found","Unknown change name. Read editions for exact names, not Skill IDs.");
    }
    if(version.isEmpty())version=line.names().getString(line.length()-1);
    if(!line.has(version))return failure("not_found","Unknown version.");
    if(op.equals("versions_diff")){
      JSONObject pair=line.getJSONObject(version);
      String path=q.optString("path");
      int offset=Math.max(0,q.optInt("offset",0));
      JSONObject result;
      if(path.isEmpty()){
        if(q.has("offset") && !q.optString("offset").matches("[0-9]{1,9}"))
          return failure("invalid","Use a nonnegative change offset.");
        if(offset>0 && q.optString("version").isEmpty())
          return failure("invalid","Continue with the version from the first page.");
        result=LocalHistory.changedPaths(tree(pair.getString("before")),tree(pair.getString("after")),offset)
            .put("version",version);
      }else{
        result=new JSONObject().put("origin",pair.optString("origin"));
        for(String part:new String[]{"before","after"}){
          JSONObject files=tree(pair.getString(part));
          String text=files.optString(path);
          result.put(part,!files.has(path)?JSONObject.NULL:text.startsWith("base64:")?"Binary resource":
              text.substring(Math.min(offset,text.length()),(int)Math.min((long)offset+2000,text.length())));
        }
      }
      JSONObject current=host.space.target();
      if(!valid.getAsBoolean() || !thread.equals(host.thread) || current.optBoolean("unavailable") ||
          !target.getString("id").equals(current.getString("id")) ||
          !target.getString("id").equals(host.task.optString("targetId")))
        return failure("stale","Project changed. Reopen its root and inspect editions.");
      return new JSONObject().put("ok",true).put("data",result);
    }
    if(!op.equals("apply_change")&&!op.equals("remove_change"))throw new IOException();
    String applied=op.equals("remove_change")?members(digest).optString(name):version;
    if(op.equals("remove_change") && !q.optString("version").isEmpty() && !version.equals(applied))
      return failure("stale","The selected version is no longer included. Read editions before removing a change.");
    JSONObject reply=compose(name,version,op.equals("remove_change"));
    JSONObject edits=(JSONObject)reply.remove("edits");
    if(edits==null)return reply;
    if(!valid.getAsBoolean() || !thread.equals(host.thread) ||
        !target.getString("id").equals(host.task.optString("targetId")) ||
        !target.getString("id").equals(host.space.target().getString("id")))throw new IOException();
    if(self){
      host.space.checkEdits(edits);
      host.versions.apply(edits,()->valid.getAsBoolean() && host.versions.draft==working && host.versions.live==live);
      reply.put("sourceEdited",true).put("gitDraft",new JSONObject()
          .put("thread",thread).put("live",running).put("revision",reply.getJSONObject("data").getString("revision"))
          .put("name",name).put("version",applied).put("action",op));
    } else {
      JSONArray changes=new JSONArray();
      for(String path:(Iterable<String>)edits::keys){
        JSONObject edit=new JSONObject().put("path",path);
        if(edits.isNull(path))edit.put("op","remove");
        else edit.put("op","write").put("body",edits.getString(path));
        changes.put(edit);
      }
      host.space.projectTool(new JSONObject().put("action","edit").put("revision",target.getString("revision"))
          .put("changes",changes));
    }
    return reply;
  }
}
