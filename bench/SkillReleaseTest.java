package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** bash bench/protocol.sh "$JSON_JAR" [previous.patch next.patch]
 * Optional fixtures are two full release patches for this checkout. */
public final class SkillReleaseTest {
  static void check(boolean ok){if(!ok)throw new AssertionError();}
  static JSONObject apply(JSONObject base,JSONObject edits)throws Exception {
    JSONObject result=new JSONObject(base.toString());
    for(String key:(Iterable<String>)edits::keys)
      if(edits.isNull(key))result.remove(key);else result.put(key,edits.get(key));
    return result;
  }
  static JSONObject clean(JSONObject merged)throws Exception{
    if(merged.getJSONArray("conflicts").length()>0)throw new AssertionError(merged.getJSONArray("conflicts"));
    return merged.getJSONObject("source");
  }
  static final String origin="example/releases @ "+"a".repeat(40);
  static final String next="example/releases @ "+"b".repeat(40);
  static final String manifest="application/skills/reader/skill.json";
  static final String nativePath="application/skills/reader/native/Read.kt";
  static final String image="android/app/res/drawable/reader.png";
  static SkillImport release(JSONObject src,String version,boolean first)throws Exception{
    Map<String,String> input=new TreeMap<>();
    input.put(manifest,new JSONObject().put("name","Reader").put("description","Reader")
        .put("runtime","compiled").put("nativeEntry","Read").put("id","reader")
        .put("schema",2).put("hostApi",1).put("version",version).toString());
    input.put(nativePath,"class Read");
    if(first)input.put(image,"base64:AQID");
    SkillImport item=new SkillImport(src,first?origin:next,"c".repeat(64),input);
    JSONObject identity=item.provenance();
    check(identity.getString("id").equals("reader") && identity.getString("version").equals(version));
    check(identity.getString("source").equals(first?origin:next) &&
        identity.getString("sha256").equals("c".repeat(64)));
    identity.put("draftRef","draft");
    check(!item.provenance().has("draftRef"));
    return item;
  }
  public static void main(String[] args)throws Exception {
    Path tmp=Path.of(args[1]);
    LocalHistory repo=new LocalHistory(tmp.toFile(),new File(args[0]),"edition-test");
    String record=origin+" · "+"c".repeat(64);
    check(SkillImport.historyName(" Reach ").equals("Reach"));
    check(SkillImport.historyName("Reader: "+"读".repeat(80)).length()==88);
    try{SkillImport.historyName("A\nB");throw new AssertionError();}catch(SkillImport.Conflict ok){}
    SkillImport.verifyOrigin(record,origin,"c".repeat(64));
    for(String other:List.of("Git patch",next)){
      try{SkillImport.verifyOrigin(record,other,"c".repeat(64));throw new AssertionError();}
      catch(SkillImport.Conflict blocked){check("version_conflict".equals(blocked.getMessage()));}
    }
    check(SkillImport.sameRepository(record,next));
    check(SkillImport.sameRepository(record,next.replace("example/","Example/")));
    for(String bad:List.of(record.replace("releases","releases2"),"Git patch · "+"c".repeat(64),origin,"local"))
      check(!SkillImport.sameRepository(bad,next));
    JSONObject base=new JSONObject(),old=apply(base,release(base,"1.0.9",true).edits());
    String before=repo.commit("test/base",base,"Base");
    String after=repo.commit("test/old",old,"Reader",before);
    JSONObject ours=new JSONObject(old.toString()).put("android/app/Peer.kt","class Peer")
        .put(SkillScope.FILE,"{\"reader\":\"1.0.9\",\"peer\":\"3.0.0\"}\n");
    String current=repo.commit("test/current",ours,"Peer",after);
    JSONObject withdrawn=clean(repo.merge(after,current,before));
    check(!withdrawn.has(image) && withdrawn.has("android/app/Peer.kt"));
    SkillImport upgrade=new SkillImport(release(withdrawn,"1.0.10",false),ours,withdrawn,"1.0.9");
    check(upgrade.removals.equals(Set.of(image)) && upgrade.edits().get(image)==JSONObject.NULL);
    JSONObject staged=apply(ours,upgrade.edits());
    check(!staged.has(image) && staged.has(nativePath) && !upgrade.files.containsKey(nativePath));
    check(new SkillScope(staged,"").reason("peer","3.0.0",false).isEmpty());
    check(new SkillScope(staged,"").reason("reader","1.0.10",false).isEmpty());
    RuntimePackages shelf=new RuntimePackages("{}");
    shelf.plan(upgrade,ours,null);
    SkillImport delta=SkillImport.reviewedDelta(release(withdrawn,"1.0.9",false),ours,withdrawn,"1.0.9");
    check(delta.removals.equals(Set.of(image)) && !delta.files.containsKey(manifest));
    shelf.plan(delta,ours,null);
    check(clean(repo.merge(after,current,before)).similar(withdrawn));
    try{SkillImport.reviewedDelta(release(withdrawn,"1.0.8",false),ours,withdrawn,"1.0.9");
      throw new AssertionError("downgrade");}catch(SkillImport.Conflict expected){}
    for(String consumer:List.of("application/skills/peer/skill.json","android/.skill/skills.json")){
      JSONObject pinned=new JSONObject(ours.toString()).put(consumer,consumer.endsWith("/skills.json") ?
          "{\"reader\":\"1.0.9\"}" : "{\"dependencies\":{\"reader\":{\"version\":\"1.0.9\"}}}");
      try { shelf.plan(upgrade,pinned,null);throw new AssertionError(); }
      catch(SkillImport.Conflict blocked){check("referenced".equals(blocked.getMessage()));}
    }
    String start=repo.commit("test/clean",withdrawn,"Other contributions");
    String end=repo.commit("test/new",staged,"Update",start);
    JSONObject removed=clean(repo.merge(end,end,start));
    check(!removed.has(nativePath) && removed.has("android/app/Peer.kt"));
    check(clean(repo.merge(base,removed,old)).has(image));
    for(String key:List.of(nativePath,image)){
      JSONObject changed=new JSONObject(ours.toString()).put(key,key.equals(image)?"base64:BAUG":"class Custom");
      check(repo.merge(old,changed,base).getJSONArray("conflicts").getString(0).equals(key));
      check(changed.has(key));
    }
    for(String version:List.of("1.0.8","1.0.9")){
      try {new SkillImport(release(withdrawn,version,false),ours,withdrawn,"1.0.9");throw new AssertionError();}
      catch(SkillImport.Conflict expected){}
    }
    System.out.println("Git release transition: ownership, version, removal, user edits, peer and reversal passed");
    if(args.length<4)return;
    byte[] a=Files.readAllBytes(Path.of(args[2])),b=Files.readAllBytes(Path.of(args[3]));
    JSONObject src=new JSONObject();
    for(byte[] patch:List.of(a,b))for(String line:SkillImport.text(patch).split("\n"))if(line.startsWith("diff --git ")){
      String path=line.split(" ")[2].substring(2);
      if(!SourceTree.editable(path))throw new IOException(path);
      if(Files.isRegularFile(Path.of(path)))src.put(path,Files.readString(Path.of(path)));
    }
    SkillImport first=SkillImport.patch(src,origin,a,tmp,args[0]);
    JSONObject active=apply(src,first.edits());
    try {SkillImport.patch(active,next,b,tmp,args[0]);throw new AssertionError();}
    catch(SkillImport.Conflict expected){check(expected.getMessage().equals("existing"));}
    JSONObject plain=clean(repo.merge(active,active,src));
    SkillImport item=new SkillImport(SkillImport.patch(plain,next,b,tmp,args[0]),active,plain,first.version);
    JSONObject result=apply(active,item.edits());
    check(result.similar(apply(src,SkillImport.patch(src,next,b,tmp,args[0]).edits())));
    check(clean(repo.merge(result,result,plain)).similar(src));
    System.out.println(first.version+" -> "+item.version+" "+item.edits().names()+" matched fresh release; removal restored host");
  }
}
