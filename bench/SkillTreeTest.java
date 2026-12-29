package app.vivy.android;

import java.io.IOException;
import java.util.*;
import org.json.*;

public final class SkillTreeTest {
  static void check(boolean value){if(!value)throw new AssertionError();}
  public static void main(String[] args)throws Exception{
    String top="application/skills/parent/", child=top+"skills/handoff/", grand=child+"skills/leaf/";
    String name="skill.json", old="application/skills/handoff/";
    String path=child+name;
    String spec=SkillImportTest.TEXT;
    String parent=spec.replace("handoff","parent");
    Map<String,String> src=new HashMap<>(Map.of(top+name,parent,path,spec,grand+name,spec.replace("handoff","leaf"),
        top+"native/Parent.kt","class Parent",child+"native/Child.kt","class Child",
        "android/app/AndroidManifest.xml","<manifest><application></application></manifest>"));
    Map<String,String> roots=SkillAssembly.roots(src.keySet().iterator());
    check(roots.size()==3 && roots.get("handoff").equals(child) && roots.get("leaf").equals(grand));
    check(SkillAssembly.owns(top,top+"icons/logo.json") && !SkillAssembly.owns(top,path) && !SkillAssembly.owns(top,grand+name));
    String deepest="application/skills/"+"parent/skills/".repeat(7)+"leaf/";
    for(String dir:List.of(old,child,grand,deepest))
      for(String file:List.of("native/Example.kt","native/AndroidManifest.xml","icon.svg","icon.png","docs/file.json","skill.json"))
        check(SourceTree.editable(dir+file));
    check(!SourceTree.editable(deepest+"skills/extra/skill.json"));
    check(SkillAssembly.skillFolder(deepest+"native") && SkillAssembly.skillFile(deepest+"native/View.kt"));
    check(!SkillAssembly.skillFolder(deepest+"skills/extra") && !SkillAssembly.skillFile(deepest+"../native/View.kt"));
    new SkillAssembly(Map.of("application/skills/native/skill.json",spec.replace("handoff","native"),
        "android/app/AndroidManifest.xml",src.get("android/app/AndroidManifest.xml")),Map.of());
    SkillAssembly plan=new SkillAssembly(src,Map.of("parent","Parent","handoff","Child"));
    check(plan.sources.get("modules/handoff/Child.kt").equals("class Child"));
    check(plan.sources.get("InstalledModules.kt").contains("register(\"handoff\", Child())"));
    src.put(old+name,spec);
    try{SkillAssembly.roots(src.keySet().iterator());throw new AssertionError();}
    catch(IllegalArgumentException duplicate){}
    src.remove(old+name);
    src.put(old+"native/Other.kt","class Other");
    try{new SkillAssembly(src,Map.of("parent","Parent","handoff","Child"));throw new AssertionError();}
    catch(IOException orphan){}
    check(ArchitectureContract.check(Map.of(top+"native/Parent.kt","class Parent {}",
        child+"native/Child.kt","class Child { fun call() = Parent() }")).toString().contains("app-owner"));

    String tree="2".repeat(40), hash=SkillImportTest.oid(spec), rootHash=SkillImportTest.oid(parent);
    JSONArray listing=new JSONArray().put(SkillImportTest.entry(top+name,rootHash)).put(SkillImportTest.entry(path,hash));
    Map<String,JSONObject> api=Map.of(
        "commits/HEAD",new JSONObject().put("sha",SkillImportTest.REV).put("commit",new JSONObject().put("tree",new JSONObject().put("sha",tree))),
        "git/trees/"+tree+"?recursive=1",new JSONObject().put("sha",tree).put("tree",listing),
        "git/blobs/"+hash,SkillImportTest.blob(hash,spec),"git/blobs/"+rootHash,SkillImportTest.blob(rootHash,parent));
    SkillRepository.Fetch fetch=key->Objects.requireNonNull(api.get(key.substring("example/test/".length())));
    SkillRepository repo=new SkillRepository(SkillImportTest.ORIGIN,"",fetch);
    SkillImport a=repo.prepare("parent",new JSONObject(),null,null);
    SkillImport b=repo.prepare("handoff",new JSONObject(),null,null);
    check(a.files.size()==1 && a.files.containsKey(top+name) && b.files.size()==1 && b.files.containsKey(path));
    RuntimePackages both=new RuntimePackages("{}").install(a).install(b);
    RuntimePackages remaining=both.change("parent",a.digest,null);
    check(remaining.active.length()==1 && remaining.active.getString(path).equals(spec));
    SkillImportTest.reject(()->new SkillImport(new JSONObject().put(old+name,spec),"test","sha",Map.of(path,spec)));
    SkillImportTest.reject(()->new SkillImport(new JSONObject(),"test","sha",Map.of(top+name,parent,child+"logo.svg","fake")));
    listing.put(SkillImportTest.entry(old+name,hash));
    SkillImportTest.reject(()->new SkillRepository(SkillImportTest.ORIGIN,"",fetch));

    JSONObject past=new JSONObject().put(old+name,new JSONObject(spec).put("runtime","compiled").toString())
        .put(SkillScope.FILE,"{handoff:'1.0.0'}");
    JSONObject current=new JSONObject().put(path,past.getString(old+name)).put(SkillScope.FILE,past.getString(SkillScope.FILE));
    JSONObject limits=new JSONObject();
    InstalledModules.withdrawals(limits,past,current,20);
    check(limits.length()==0 && InstalledModules.pinned(current).containsKey("handoff"));
    String flat="/vivy/"+old+"native", nested="/vivy/"+child+"native";
    JSONObject installed=new JSONObject().put(top+name,new JSONObject(parent).put("members",new JSONArray().put("handoff")).toString())
        .put(path,spec).put(child+"native/Child.kt","class Child");
    SkillMounts mounts=new SkillMounts(installed);
    check(mounts.resolve(flat,null).equals(nested) && mounts.previous(nested).equals(flat));
    check(mounts.resolve("/vivy/application/skills/handoff",installed).equals("/vivy/"+child.substring(0,child.length()-1)));
    check(mounts.resolve(flat+"/missing",installed).equals(flat+"/missing"));
    check(mounts.resolve("/local/example"+flat,null).equals("/local/example"+flat));
    JSONObject edited=new JSONObject(installed.toString()).put(old+"draft.kt","local edit");
    check(mounts.resolve(flat,edited).equals(flat) && edited.getString(old+"draft.kt").equals("local edit"));
    check(new SkillMounts(edited).resolve(flat,null).equals(flat));
    check(new SkillMounts(new JSONObject(installed.toString()).put(top+name,parent)).resolve(flat,null).equals(flat));
    check(new SkillMounts(new JSONObject(installed.toString()).put(old+name,spec)).resolve(flat,null).equals(flat));
    System.out.println("Legacy chat path alias, reverse lookup, unavailable folders and draft protection passed");
    System.out.println("Nested Skill assembly, scoped import, parent removal, migration and ownership passed");
  }
}
