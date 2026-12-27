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
    Process git=new ProcessBuilder("git","hash-object","--stdin").start();
    try(var input=git.getOutputStream()){input.write(content.getBytes(UTF_8));}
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
  public static void main(String[] args)throws Exception{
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
    SkillRepository repo=new SkillRepository(ORIGIN,"main",fetch);
    check(repo.ids.equals(List.of("handoff","skills/hand/SKILL.md")) && fetched.size()==2);
    JSONObject basis=new JSONObject().put(SkillScope.FILE,"{\"web\":false,\"another\":\"1.2.3\"}");
    SkillImport item=repo.prepare("handoff",basis,null,null);
    check(fetched.size()==3 && item.source.contains(rev) && !item.hostChanges);
    SkillScope scope=new SkillScope(new JSONObject(item.files),"");
    check(scope.reason("handoff","1.0.0",false).isEmpty() && scope.reason("another","1.2.3",false).isEmpty());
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
