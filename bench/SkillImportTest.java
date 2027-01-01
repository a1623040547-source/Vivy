package app.vivy.android;

import java.nio.file.*;
import java.util.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class SkillImportTest {
  static void check(boolean ok){if(!ok)throw new AssertionError();}
  interface Throwing {void run() throws Exception;}
  static void reject(Throwing f) throws Exception {
    try { f.run(); throw new AssertionError("unexpected acceptance"); }
    catch(java.io.IOException expected) {}
  }
  static final String ORIGIN="https://github.com/example/test";
  static final String MANIFEST="application/skills/handoff/skill.json";
  static final String TEXT="{\"id\":\"handoff\",\"name\":\"Handoff\",\"version\":\"1.0.0\",\"description\":\"Handoff notes\",\"schema\":2,\"hostApi\":1,\"runtime\":\"runtime\"}\n";
  static final String PATCH="diff --git a/"+MANIFEST+" b/"+MANIFEST+"\nnew file mode 100644\n--- /dev/null\n+++ b/"+MANIFEST+"\n@@ -0,0 +1 @@\n+"+TEXT;
  static final String DOC="---\nname: handoff\ndescription: >\n  Garden notes 花园\n  for a new season\n---\n# private_instruction\n"+"x".repeat(5300);

  // Use Git itself for the expected object ID, including non-ASCII data.
  static String oid(String content)throws Exception{
    return oid(content.getBytes(UTF_8));
  }
  static String oid(byte[] content)throws Exception{
    Process git=new ProcessBuilder("git","hash-object","--stdin").start();
    try(var input=git.getOutputStream()){input.write(content);}
    String hash=new String(git.getInputStream().readAllBytes(),UTF_8).trim();
    check(git.waitFor()==0 && hash.matches("[a-f0-9]{40}"));
    return hash;
  }
  static JSONObject blob(String hash,String content)throws Exception{
    byte[] data=content.getBytes(UTF_8);
    return new JSONObject().put("sha",hash).put("size",data.length).put("encoding","base64")
        .put("content",Base64.getEncoder().encodeToString(data));
  }
  static JSONObject entry(String name,String hash)throws Exception{
    return new JSONObject().put("type","blob").put("mode","100644").put("sha",hash).put("path",name);
  }
  static final String REV="1".repeat(40);
  static SkillImport data(String id,JSONObject deps)throws Exception{
    String spec=new JSONObject(TEXT).put("id",id).put("dependencies",deps).toString();
    Map<String,String> files=Map.of(RuntimePackages.path(id),spec);
    return new SkillImport(new JSONObject(),"example/"+id+" @ "+REV,
        SkillImport.sha(new JSONObject(files).toString().getBytes(UTF_8)),files);
  }
  static JSONObject pin(SkillImport item)throws Exception {
    return new JSONObject().put("version",item.version).put("repository","https://github.com/example/"+item.id)
        .put("commit",REV).put("digest",item.digest);
  }
  static void conflict(String reason,Throwing action)throws Exception{
    try {action.run();throw new AssertionError("expected "+reason);}
    catch(SkillImport.Conflict e){check(reason.equals(e.getMessage()));}
  }
  static void dependencies()throws Exception{
    JSONObject live=new JSONObject(), local=new JSONObject().put("version","1.0.0");
    SkillImport leaf=data("leaf",new JSONObject());
    JSONObject shared=new JSONObject().put("leaf",pin(leaf));
    SkillImport left=data("left",shared),right=data("right",shared);
    SkillImport root=data("root",new JSONObject().put("left",pin(left)).put("right",pin(right)));
    Map<String,SkillImport> sources=Map.of("left",left,"right",right,"leaf",leaf);
    List<String> pulls=new ArrayList<>();
    RuntimePackages.Loader loader=(id,url,rev)->{
      check(url.equals("https://github.com/example/"+id) && REV.equals(rev));
      pulls.add(id);
      String path=RuntimePackages.path(id),content=sources.get(id).files.get(path),hash=oid(content),tree="2".repeat(40);
      Map<String,JSONObject> api=Map.of(
          "commits/"+rev,new JSONObject().put("sha",rev).put("commit",new JSONObject().put("tree",new JSONObject().put("sha",tree))),
          "git/trees/"+tree+"?recursive=1",new JSONObject().put("sha",tree).put("tree",new JSONArray().put(entry(path,hash))),
          "git/blobs/"+hash,blob(hash,content));
      return new SkillRepository(url,rev,key->Objects.requireNonNull(api.get(key.substring(("example/"+id+"/").length()))))
          .prepare(id,live,null,null);
    };
    RuntimePackages start=new RuntimePackages("{}");
    // Failure after the first child has been staged must not leak a partial install.
    String before=live.toString();
    int[] attempts={0};
    conflict("missing_dependency",()->start.plan(root,live,(id,url,rev)->{
      if(++attempts[0]==2)throw new SkillImport.Conflict("missing_dependency");
      return loader.fetch(id,url,rev);
    }));
    check(attempts[0]==2 && start.records.length()==0 && start.active.length()==0 && live.toString().equals(before));
    pulls.clear();
    RuntimePackages.Plan plan=start.plan(root,live,loader);
    check(pulls.size()==3 && new HashSet<>(pulls).equals(sources.keySet()) && plan.additions.size()==4);
    RuntimePackages restored=new RuntimePackages(plan.next.records.toString());
    check(start.records.length()==0 && restored.active.length()==4 && restored.install(root).active.length()==4);
    conflict("referenced",()->restored.change("leaf",leaf.digest,null));
    conflict("referenced",()->restored.change("leaf",leaf.digest,false));
    conflict("referenced",()->restored.install(data("leaf",null)));
    RuntimePackages disabled=restored.change("root",root.digest,false);
    conflict("referenced",()->disabled.change("left",left.digest,null));
    check(!disabled.install(root).records.getJSONObject("root").getBoolean("enabled"));
    check(disabled.change("root",root.digest,true).active.length()==4);
    check(disabled.change("root",root.digest,null).active.length()==3);
    RuntimePackages off=start.install(leaf).change("leaf",leaf.digest,false);
    conflict("disabled_dependency",()->off.plan(left,live,loader));
    conflict("dependency",()->start.plan(data("bad",new JSONObject().put("leaf",pin(leaf).put("digest","0".repeat(64)))),live,loader));
    conflict("dependency",()->start.plan(data("bad",new JSONObject().put("leaf",pin(leaf).put("commit","main"))),live,loader));
    conflict("binding",()->start.plan(left,new JSONObject().put(SkillScope.FILE,"{\"leaf\":false}"),loader));
    reject(()->start.plan(root,live,(id,url,rev)->{
      if(id.equals("leaf"))throw new java.io.IOException("offline");
      return sources.get(id);
    }));
    check(start.records.length()==0);
    SkillImport back=data("back",new JSONObject().put("loop",local));
    SkillImport loop=data("loop",new JSONObject().put("back",pin(back)));
    conflict("cycle",()->start.plan(loop,live,(id,url,rev)->back));
    String manifest=RuntimePackages.path("native_app"), entry=SkillImport.ROOT+"native_app/native/Example.kt";
    String spec=new JSONObject(TEXT).put("id","native_app").put("runtime","compiled").put("nativeEntry","Example").toString();
    SkillImport compiled=new SkillImport(live,"example/native_app @ "+REV,"5".repeat(64),Map.of(manifest,spec,entry,"class Example"));
    SkillImport consumer=data("consumer",new JSONObject().put("native_app",local));
    conflict("missing_dependency",()->start.plan(consumer,live,loader));
    conflict("native_dependency",()->start.plan(data("consumer",new JSONObject().put("native_app",pin(compiled))),live,(id,url,rev)->compiled));
    JSONObject installed=new JSONObject().put(manifest,spec).put(entry,"class Example");
    JSONObject recovery=new JSONObject(installed.toString()).put(SkillScope.FILE,"{\"native_app\":\"1.0.0\"}");
    JSONObject limits=new JSONObject(), clean=new JSONObject().put(SkillScope.FILE,"{}");
    JSONObject other=new JSONObject().put(RuntimePackages.path("other"),new JSONObject(spec).put("id","other").toString())
        .put(SkillScope.FILE,"{\"other\":\"1.0.0\"}");
    InstalledModules.withdrawals(limits,clean,other,4);
    InstalledModules.withdrawals(limits,other,other,5);
    check(InstalledModules.missing(limits,other,InstalledModules.pinned(other),5).isEmpty());
    check(InstalledModules.missing(limits,other,InstalledModules.pinned(recovery),1).containsKey("native_app"));
    InstalledModules.withdrawals(limits,other,clean,6);
    check(InstalledModules.missing(limits,clean,InstalledModules.pinned(other),5).isEmpty());
    check(InstalledModules.missing(limits,clean,InstalledModules.pinned(recovery),1).size()==1);
    check(InstalledModules.missing(limits,clean,InstalledModules.pinned(other),8).size()==1);
    String revisionKey="1.0.0+"+"c".repeat(40);
    JSONObject editionLine=new JSONObject().put("1.0.0",new JSONObject().put("tree","A"));
    check(InstalledModules.edition(editionLine,null,"Theme","1.0.0").getString("tree").equals("A"));
    String localTag="1.0.0+local.123456789abc";
    editionLine.put(localTag,new JSONObject().put("adaptedFrom","1.0.0").put("tree","C"));
    check(InstalledModules.edition(editionLine,null,"Theme","1.0.0").getString("tree").equals("A"));
    check(InstalledModules.edition(editionLine,new JSONObject().put("Theme",localTag),"Theme","1.0.0")
        .getString("tree").equals("C"));
    JSONObject adapted=editionLine.getJSONObject(localTag);
    JSONObject hostC=new JSONObject().put("screen","C");
    check(!InstalledModules.matchesReview(adapted,hostC,hostC));
    adapted.put("retained",new JSONArray().put("screen"));
    check(InstalledModules.matchesReview(adapted,new JSONObject().put("screen","C").put("other","X"),hostC));
    check(!InstalledModules.matchesReview(adapted,new JSONObject().put("screen","B"),hostC));
    check(!InstalledModules.matchesReview(adapted,new JSONObject(),hostC));
    editionLine.put(revisionKey,new JSONObject().put("tree","B"));
    JSONObject selectedRevision=new JSONObject().put("Theme",revisionKey);
    check(InstalledModules.edition(editionLine,selectedRevision,"Theme","1.0.0").getString("tree").equals("B"));
    conflict("unknown_base",()->InstalledModules.edition(editionLine,null,"Theme","1.0.0"));
    conflict("binding",()->InstalledModules.edition(editionLine,selectedRevision,"Theme","2.0.0"));
    String original=recovery.toString();
    SkillImport batch=new SkillImport(live,recovery,"Previously installed",REV);
    check(batch.files.size()==3 && batch.id.isEmpty() && batch.hostChanges && !batch.dataOnly);
    reject(()->new SkillImport(recovery,live,"Unexpected removal",REV));
    reject(()->new SkillImport(live,new JSONObject(recovery.toString()).put("../unrelated","bad"),"Invalid",REV));
    String dependent=new JSONObject(spec).put("dependencies",shared).toString();
    SkillImport module=new SkillImport(live,"local",REV,Map.of(manifest,dependent,entry,"class Example"));
    conflict("disabled_dependency",()->off.plan(module,recovery,null));
    check(original.equals(recovery.toString()) && !off.active.has(RuntimePackages.path("leaf")));
    check(start.plan(consumer,installed,null).next.active.length()==1);
    installed.put(manifest,new JSONObject(spec).put("dependencies",shared).toString());
    conflict("referenced",()->start.install(leaf).change("leaf",leaf.digest,null,installed));
    installed.put(manifest,new JSONObject(spec).put("version","1.1.0").toString());
    conflict("dependency",()->start.plan(consumer,installed,null));
    System.out.println("Pinned cross-repository dependencies: diamond, rollback, lifecycle and native boundary passed");
  }
  static void publicRead()throws Exception {
    String path="org/repo/git/blobs/"+REV;
    for(int scenario:new int[]{0,1,2,3,4,5}){
      int[] closed={0};
      SkillRepository.Open open=n->new java.net.HttpURLConnection(new java.net.URL("https://example.invalid")){
        public boolean usingProxy(){return false;}
        public void connect(){}
        public void disconnect(){closed[0]++;}
        public String getHeaderField(String key){return null;}
        public int getResponseCode()throws java.io.IOException{
          if(scenario==2)return 403;
          if(scenario==3)return 429;
          if(scenario==4)return n==1?503:200;
          if(n==1 || scenario==1)throw new java.net.SocketTimeoutException("private-marker");
          return 200;
        }
        public java.io.InputStream getInputStream(){return new java.io.ByteArrayInputStream("{}".getBytes(UTF_8));}
      };
      try{
        SkillRepository.readPublic(path,()->scenario!=5 || closed[0]==0,open);
        check((scenario==0 || scenario==4) && closed[0]==2);
      }catch(SkillImport.Conflict e){
        check(switch(scenario){
          case 1 -> closed[0]==2 && "blob:headers_timeout:0:2".equals(e.related);
          case 2 -> closed[0]==1 && "auth".equals(e.getMessage());
          case 3 -> closed[0]==1 && "rate_limited".equals(e.getMessage());
          case 5 -> closed[0]==1 && "stale".equals(e.getMessage());
          default -> false;
        });
      }
    }
  }

  static void publicCatalog()throws Exception {
    int[] reads={0}; long[] time={0};
    SkillRepository.Catalog catalog=new SkillRepository.Catalog();
    SkillRepository.Open open=n->new java.net.HttpURLConnection(new java.net.URL("https://example.invalid")){
      public boolean usingProxy(){return false;}
      public void connect(){reads[0]++;}
      public void disconnect(){}
      public String getHeaderField(String name){return "Retry-After".equals(name)?"90":null;}
      public int getResponseCode(){return reads[0]==2?429:200;}
      public java.io.InputStream getInputStream(){
        return new java.io.ByteArrayInputStream(("{total_count:5,items:["+
            "{full_name:'A1623040547-source/vivy-reach',private:false,description:'Reach'},"+
            "{full_name:'org/lang',private:false,description:'Lang (译笔) · Vivy translations 本地化',topics:['vivy-skill','layout-check']},"+
            "{full_name:'org/theme',private:false,description:'Mismatch (晴空) · Vivy visual theme for Android'},{full_name:'org/hidden',private:true},"+
            "{full_name:'org/name?x',private:false}]}").getBytes(UTF_8));
      }
    };
    JSONObject first=catalog.find("本地化",0,()->true,open,()->time[0]);
    check(first.getJSONArray("candidates").length()==1 && first.getBoolean("untrusted"));
    for(String term:new String[]{"请用译笔处理","需要本地化检查","find a translation for Vivy","layout","translation","translations"}) {
      JSONObject result=catalog.find(term,0,()->true,open,()->time[0]);
      JSONArray matches=result.getJSONArray("candidates");
      check(result.getBoolean("keywordMatch") && matches.length()==1 &&
          matches.getJSONObject(0).getString("url").endsWith("/lang"));
    }
    for(String unrelated:new String[]{"org","让晴空帮我","本地招聘","them","visual tax calculator","visual editor","an Android tool for Vivy","找个安卓应用"}) {
      check(!catalog.find(unrelated,0,()->true,open,()->time[0]).getBoolean("keywordMatch"));
    }
    JSONArray ranked=catalog.find("theme translation layout",0,()->true,open,()->time[0]).getJSONArray("candidates");
    check(ranked.length()==2 && ranked.getJSONObject(0).getString("url").endsWith("/theme"));
    check(!catalog.find("Reach",0,()->true,open,()->time[0]).toString().contains("vivy-reach"));
    var core=new CoreCatalog(new JSONArray("[{id:'environment',version:'1'}]"),1,true,"",false,false,false);
    var defs=new JSONArray("[{name:'skill_search'}]");
    var filtered=new JSONObject("{member:'environment',query:'unrelated'}");
    var miss=core.query(filtered,defs,"");
    check("filtered_member".equals(CoreCatalog.missCode(filtered)));
    check(!miss.has("publicSearch") && miss.has("retryArguments"));
    var retry=miss.getJSONObject("retryArguments");
    check("environment".equals(core.query(retry,defs,"").getJSONArray("members").getJSONObject(0).getString("id")));
    check(core.query(retry,defs,"").getBoolean("unchanged"));
    check(core.query(new JSONObject("{offset:1}"),defs,"").getBoolean("end"));
    check(core.query(new JSONObject("{query:'absent'}"),defs,"").has("error"));
    conflict("builtin_only",()->data("reach",new JSONObject()));
    for(String key:new String[]{"","dev.reach/Home@legacy"}) {
      check(!SkillRepository.externalRow("reach","dev.reach",key));
      check(!SkillRepository.externalRow("reach","",key));
      check(!SkillRepository.externalRow("alias","dev.reach",key));
    }
    check(!SkillRepository.externalRow("alias","","dev.reach/Home@legacy"));
    check(SkillRepository.externalRow("reef","dev.reef","dev.reef/Home@old"));
    check(SkillRepository.internalOnly("renamed","dev.reach"));
    check(SkillRepository.internalOnly("reach","renamed.package"));
    check(!SkillRepository.internalOnly("reef","dev.reef"));
    JSONObject fallback=catalog.find("unknown",0,()->true,open,()->time[0]);
    check(fallback.getBoolean("cached") && !fallback.getBoolean("keywordMatch")
        && fallback.getJSONArray("candidates").length()==2 && reads[0]==1);
    conflict("stale",()->catalog.find("theme",0,()->false,open,()->time[0]));
    time[0]+=301_000_000_000L;
    conflict("rate_limited",()->catalog.find("theme",0,()->true,open,()->time[0]));
    time[0]+=65_000_000_000L;
    conflict("rate_limited",()->catalog.find("theme",0,()->true,open,()->time[0]));
    check(reads[0]==2);
    time[0]+=30_000_000_000L;
    check(!catalog.find("theme",0,()->true,open,()->time[0]).getBoolean("cached") && reads[0]==3);
    System.out.println("Public Skill search: scope, matching, cache, stale, rate limit and recovery passed");
  }

  public static void main(String[] args)throws Exception{
    publicCatalog();
    String pixels="base64:iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAADklEQVR4nGMQVDJmAGEAA8EAzSvquIYAAAAASUVORK5CYII=", asset=MANIFEST.replace("skill.json","sample.png");
    String marked=new JSONObject(TEXT).put("icon","sample.png").put("iconSampling","nearest").toString();
    check(SourceTree.editable(asset));
    check(new SkillImport(new JSONObject(),ORIGIN,"png",Map.of(MANIFEST,marked,asset,pixels)).dataOnly);
    conflict("icon_path",()->new SkillImport(new JSONObject(),ORIGIN,"png",Map.of(MANIFEST,marked)));
    conflict("icon_png",()->new SkillImport(new JSONObject(),ORIGIN,"png",Map.of(MANIFEST,marked,asset,pixels.substring(0,50))));
    conflict("icon_sampling",()->new SkillImport(new JSONObject(),ORIGIN,"png",Map.of(MANIFEST,marked.replace("nearest","cubic"),asset,pixels)));
    reject(()->new SkillImport(new JSONObject(),ORIGIN,"png",Map.of(MANIFEST,marked.replace("sample.png","../sample.png"),asset,pixels)));
    reject(()->SkillPng.bytes("base64:iVBORw0KGgoAAAANSUhEUgAAAgEAAAABCAYAAABHeX1IAAAAGklEQVR4nGMQVDJmGMWjeBSP4lE8ikfxyMMA8RLMZyPJE0oAAAAASUVORK5CYII="));
    reject(()->SkillPng.bytes(pixels.substring(0,pixels.length()-4)));
    reject(()->SkillPng.bytes(pixels.substring(0,50)+"xx"+pixels.substring(52)));
    System.out.println("Skill PNG: binary, bounds, integrity, path and sampling passed");

    publicRead();
    check("rate_limited".equals(SkillRepository.failure(403,"0",null)));
    check("rate_limited".equals(SkillRepository.failure(429,null,null)));
    check("auth".equals(SkillRepository.failure(403,"8",null)));
    check("repository".equals(SkillRepository.failure(404,null,null)));
    check("unavailable".equals(SkillRepository.failure(503,null,null)));
    dependencies();
    String rev="1".repeat(40),tree="2".repeat(40),hash=oid(TEXT),doc=oid(DOC),patch=oid(PATCH);
    JSONArray rows=new JSONArray().put(entry(MANIFEST,hash)).put(entry("skills/hand/SKILL.md",doc))
        .put(entry("skills/hand/scripts/do.sh","6".repeat(40)));
    List<String> fetched=new ArrayList<>();
    Map<String,JSONObject> api=new HashMap<>();
    api.put("commits/main",new JSONObject().put("sha",rev).put("commit",new JSONObject().put("tree",new JSONObject().put("sha",tree))));
    api.put("git/trees/"+tree+"?recursive=1",new JSONObject().put("sha",tree).put("tree",rows));
    api.put("git/blobs/"+hash,blob(hash,TEXT));
    api.put("git/blobs/"+doc,blob(doc,DOC));
    SkillRepository.Fetch fetch=path->{
      check(path.startsWith("example/test/"));
      fetched.add(path);
      return Objects.requireNonNull(api.get(path.substring("example/test/".length())));
    };
    String device="{id:handoff,runtime:device}", deviceHash=oid(device);
    SkillRepository hardware=new SkillRepository(ORIGIN,"main",path->{
      if(path.endsWith("/"+deviceHash))return blob(deviceHash,device);
      if(path.contains("/git/trees/"))return new JSONObject().put("sha",tree)
        .put("tree",new JSONArray().put(entry(MANIFEST,deviceHash)));
      return fetch.get(path);
    });
    check(hardware.deviceManifest("handoff").getString("runtime").equals("device"));
    for(String ref : List.of("dev","a".repeat(40))) {
      try {
        new SkillRepository("https://github.com/A1623040547-SOURCE/Vivy-Reach.git",ref,
            path->{throw new AssertionError("Reserved module fetched as an external package");});
        throw new AssertionError("Built-in accepted as external");
      } catch(SkillImport.Conflict blocked) {
        check("builtin_only".equals(blocked.getMessage()));
      }
    }
    check(hardware.deviceManifest("../handoff")==null && hardware.deviceManifest("other")==null);
    check(new SkillRepository(ORIGIN,"main",fetch).deviceManifest("handoff")==null);
    reject(()->hardware.prepare("handoff",new JSONObject(),null,null));
    byte[] rawPng=SkillPng.bytes(pixels);
    String pngHash=oid(rawPng), markedHash=oid(marked);
    JSONObject pngBlob=new JSONObject().put("sha",pngHash).put("size",rawPng.length)
        .put("encoding","base64").put("content",pixels.substring(7));
    JSONObject pngTree=new JSONObject().put("sha",tree).put("tree",
        new JSONArray().put(entry(MANIFEST,markedHash)).put(entry(asset,pngHash)));
    SkillRepository.Fetch withImage=path->{
      if(path.endsWith("/"+pngHash))return pngBlob;
      if(path.endsWith("/"+markedHash))return blob(markedHash,marked);
      if(path.contains("/git/trees/"))return pngTree;
      return fetch.get(path);
    };
    SkillImport imported=new SkillRepository(ORIGIN,"main",withImage).prepare("handoff",new JSONObject(),null,null);
    check(imported.dataOnly && pixels.equals(imported.files.get(asset)));
    RuntimePackages installedPng=new RuntimePackages("{}").install(imported);
    check(installedPng.active.getString(asset).equals(pixels));
    fetched.clear();
    System.out.println("Repository PNG: Git blob to active package checked");
    boolean[] allowed={true};
    SkillRepository.Fetch cache=new SkillRepository.PublicObjects(path->{
      if(!allowed[0])throw new SkillImport.Conflict("auth");
      return fetch.get(path);
    });
    for(int n=0;n<4;n++)new SkillRepository(ORIGIN,"main",cache).prepare("handoff",new JSONObject(),null,null);
    check(fetched.size()==6 && fetched.stream().filter(p->p.contains("/commits/")).count()==4);
    allowed[0]=false;
    reject(()->new SkillRepository(ORIGIN,"main",cache));
    reject(()->cache.get("example/test/git/blobs/"+hash,()->false));
    fetched.clear();
    // A cancelled or rejected authorized request must not retry anonymously,
    // switch to a different endpoint or continue fetching the next object.
    SkillRepository.checkPath("example/test/commits/feature/next");
    SkillRepository.checkPath("example/test/git/trees/"+tree+"?recursive=1");
    SkillRepository.checkPath("example/test/git/blobs/"+hash);
    for(String invalid:new String[]{"https://other/commits/master","owner@host/name/commits/main",
        "example/test/commits//master","example/test/commits/f/../x","example/test/commits/x%2Fy",
        "example/test/commits/./x","example/test/commits/x?token=1","example/test/commits/x#ref",
        "example/test/contents/secret","example/test/git/trees/"+tree+"?recursive=2",
        "example/test/git/blobs/"+hash+"/else","example/test/git/blobs/main"})
      reject(()->SkillRepository.checkPath(invalid));
    reject(()->new SkillRepository(ORIGIN,"bad//branch",fetch));
    reject(()->new SkillRepository(ORIGIN,"main",SkillRepository.guarded(fetch,()->false)));
    check(fetched.isEmpty());
    boolean[] current={true};
    reject(()->new SkillRepository(ORIGIN,"main",SkillRepository.guarded(path->{
      current[0]=false;
      return fetch.get(path);
    },()->current[0])));
    check(fetched.equals(List.of("example/test/commits/main")));
    fetched.clear();
    current[0]=true;
    SkillRepository pinned=new SkillRepository(ORIGIN,"main",SkillRepository.guarded(fetch,()->current[0]));
    current[0]=false;
    reject(()->pinned.prepare("handoff",new JSONObject(),null,null));
    check(fetched.size()==2);
    fetched.clear();
    int[] reads={0};
    var in=new java.io.ByteArrayInputStream(("{payload:'"+"a".repeat(20000)+"'}").getBytes(UTF_8));
    reject(()->SkillRepository.readResponse(in,()->++reads[0]<2));
    check(in.available()>0 && reads[0]==2);
    int[] attempts={0};
    reject(()->new SkillRepository(ORIGIN,"main",SkillRepository.guarded(path->{
      attempts[0]++;
      throw new SkillImport.Conflict("auth");
    },()->true)));
    check(attempts[0]==1);
    SkillRepository repo=new SkillRepository(ORIGIN,"main",fetch);
    check(repo.ids.equals(List.of("handoff","skills/hand/SKILL.md")) && fetched.size()==2);
    JSONObject basis=new JSONObject().put(SkillScope.FILE,"{\"web\":false,\"another\":\"1.2.3\"}");
    SkillImport item=repo.prepare("handoff",basis,null,null);
    check(fetched.size()==3 && item.source.contains(rev) && !item.hostChanges);
    check(item.dataOnly && !item.files.containsKey(SkillScope.FILE));
    RuntimePackages installed=new RuntimePackages("{}").install(item);
    check(installed.active.has(MANIFEST));
    // Two project consumers share a single data package. Trial updates never mutate their input.
    JSONObject refs=new JSONObject().put(SkillScope.FILE,"{handoff:'1.0.0'}")
        .put("other/"+SkillScope.FILE,"{handoff:'1.0.1'}");
    SkillScope project=new SkillScope(refs,"");
    check(project.reason(item.id,item.version,false).isEmpty());
    check(!new SkillScope(refs,"other").reason(item.id,item.version,false).isEmpty());
    String peerPath=MANIFEST.replace("handoff","peer");
    SkillImport peer=new SkillImport(basis,ORIGIN,"peer1",Map.of(peerPath,TEXT.replace("handoff","peer")));
    RuntimePackages pair=installed.install(peer);
    check(pair.records.length()==2 && installed.records.length()==1);
    check(pair.change(peer.id,peer.digest,null).active.has(MANIFEST));
    check(!pair.change(item.id,item.digest,false).active.has(MANIFEST));
    check(pair.active.has(MANIFEST) && pair.active.has(peerPath));
    reject(()->new SkillImport(basis,ORIGIN,"group",Map.of(peerPath,
        new JSONObject(TEXT.replace("handoff","peer")).put("members",new JSONArray().put(item.id)).toString())));
    reject(()->new SkillImport(new JSONObject().put(peerPath,TEXT),ORIGIN,"collision",peer.files));
    JSONObject task=new JSONObject().put("skillBindings",new JSONObject().put(item.id,item.digest).put(peer.id,peer.digest));
    SkillScope.resume(task,new JSONObject().put(item.id,"replacement").put(peer.id,peer.digest).put("extra","unknown"));
    check(task.getJSONObject("skillBindings").length()==1 && task.getJSONObject("skillBindings").has(peer.id));
    RuntimePackages paused=installed.change(item.id,item.digest,false);
    check(!paused.active.has(MANIFEST) && installed.active.has(MANIFEST));
    SkillImport update=new SkillImport(basis,ORIGIN,"new",Map.of(MANIFEST,TEXT.replace("1.0.0","1.0.1")));
    check(project.reason(item.id,update.version,false).equals("version_mismatch"));
    RuntimePackages newer=new RuntimePackages(paused.install(update).records.toString());
    check(!newer.active.has(MANIFEST));
    reject(()->newer.change(item.id,item.digest,true));
    RuntimePackages enabled=newer.change(item.id,"new",true);
    check(enabled.active.getString(MANIFEST).contains("1.0.1"));
    check(enabled.change(item.id,"new",null).records.length()==0);
    SkillScope scope=new SkillScope(basis,"");
    check(scope.reason("handoff","1.0.0",true).isEmpty() && scope.reason("another","1.2.3",false).isEmpty());
    JSONObject files=new JSONObject().put("Main.kt","x".repeat(7999)+"🌊end");
    JSONObject req=new JSONObject().put("path","/local/org.example.app").put("file","").put("revision","");
    check(SourceReference.read(req,files,"a").getJSONArray("files").getString(0).equals("Main.kt"));
    req.put("file","Main.kt").put("revision","a");
    JSONObject chunk=SourceReference.read(req,files,"a");
    check(chunk.getInt("next")==7999);
    req.put("offset",7999);
    check(SourceReference.read(req,files,"a").getString("content").equals("🌊end"));
    reject(()->SourceReference.read(req,files,"b"));
    reject(()->SourceReference.read(req.put("file","../Main.kt"),files,"a"));
    check(!scope.reason("web","1.0.0",true).isEmpty() && !basis.has(MANIFEST));
    SkillImport note=repo.prepare("skills/hand/SKILL.md",basis,null,null);
    check(fetched.size()==4 && note.id.equals("doc_handoff"));
    String root=SkillImport.ROOT+note.id+"/";
    JSONObject m=new JSONObject(note.files.get(root+"skill.json"));
    check(!m.getBoolean("ui") && !m.has("scripts") && !m.has("actions") && m.getString("runtime").equals("runtime"));
    check(!m.toString().contains("private_instruction") && note.files.get(root+"resources/part_01.json").contains("private_instruction"));
    CoreCatalog catalog=new CoreCatalog(new JSONArray().put(m),500,true,"",false,false,true);
    check(catalog.index().equals(note.id));
    check(catalog.query(new JSONObject().put("query","garden"),new JSONArray(),"").getJSONArray("members").length()==1);
    JSONObject details=catalog.query(new JSONObject().put("member",note.id),new JSONArray(),"");
    check(details.toString().contains("part_02") && !details.toString().contains("private_instruction"));
    // The declared ID and length alone must not authorize different bytes.
    String changed=TEXT.replace("notes","other");
    api.put("git/blobs/"+hash,blob(hash,changed));
    reject(()->repo.prepare("handoff",basis,null,null));
    api.put("git/blobs/"+hash,blob(oid(changed),TEXT));
    reject(()->repo.prepare("handoff",basis,null,null));
    api.put("git/blobs/"+hash,blob(hash,TEXT));
    reject(()->SkillDocument.prepare(basis,"file",new byte[65537]));
    reject(()->new SkillRepository("http://github.com/example/test","main",fetch));
    reject(()->new SkillRepository("https://github.com@example.test/x","main",fetch));
    reject(()->repo.prepare("handoff",new JSONObject(item.files),null,null));
    reject(()->repo.prepare("handoff",new JSONObject().put(SkillScope.FILE,"{\"handoff\":false}"),null,null));
    reject(()->repo.prepare("handoff",new JSONObject().put(SkillScope.FILE,"{\"handoff\":\"2.0.0\"}"),null,null));
    Path temp=Files.createTempDirectory("import-test");
    api.put("git/blobs/"+patch,blob(patch,PATCH));
    rows.put(entry("dist/handoff.patch.txt",patch));
    SkillRepository release=new SkillRepository(ORIGIN,"main",fetch);
    check(release.prepare("handoff",basis,temp,"git").files.equals(item.files));
    api.put("git/blobs/"+patch,blob(patch,PATCH.replace("notes","other")));
    reject(()->release.prepare("handoff",basis,temp,"git"));
    api.put("git/blobs/"+patch,blob(patch,PATCH));
    // Two valid Git blobs can still disagree on the bundled Skill.
    String other=oid(changed);
    rows.put(0,entry(MANIFEST,other));
    api.put("git/blobs/"+other,blob(other,changed));
    SkillRepository mixed=new SkillRepository(ORIGIN,"main",fetch);
    check(release.reviewPatch("handoff").equals(PATCH));
    reject(()->release.reviewPatch("../handoff"));
    reject(()->mixed.prepare("handoff",basis,temp,"git"));
    reject(()->SkillImport.patch(basis,"test",PATCH.replace(MANIFEST,"../skill.json").getBytes(UTF_8),temp,"git"));
    reject(()->SkillImport.patch(basis,"test",PATCH.replace("100644","120000").getBytes(UTF_8),temp,"git"));
    reject(()->SkillImport.patch(basis,"test",(PATCH+PATCH).getBytes(UTF_8),temp,"git"));
    Files.delete(temp);
    api.get("git/trees/"+tree+"?recursive=1").put("truncated",true);
    reject(()->new SkillRepository(ORIGIN,"main",fetch));
    System.out.println("Skill import: pinned repo, release, scope, data-only discovery and rejection checks passed");
  }
}
