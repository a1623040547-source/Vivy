package app.vivy.android;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

public final class CompositionTest {
  static void check(boolean value){if(!value)throw new AssertionError();}
  static int size(Object obj){return obj.toString().getBytes(StandardCharsets.UTF_8).length;}
  public static void main(String[] args)throws Exception{
    Map<String,List<String>> graph=new HashMap<>();
    JSONArray apps=new JSONArray();
    try(var dirs=Files.list(Path.of("application/skills"))){
      for(Path dir:dirs.filter(Files::isDirectory).sorted().toList()){
        JSONObject src=new JSONObject(Files.readString(dir.resolve("skill.json")));
        JSONArray children=src.optJSONArray("members");
        List<String> ids=new ArrayList<>();
        if(children!=null)for(int i=0;i<children.length();i++)ids.add(children.getString(i));
        graph.put(src.getString("id"),ids);apps.put(src);
      }
    }
    SkillAssembly.checkMembers(graph);
    check(graph.get("vivy_core").equals(List.of("agent","environment","build","observability","mobile_design")));
    graph.put("build",List.of("environment"));SkillAssembly.checkMembers(graph);
    for(List<String> broken:List.of(List.of("missing"),List.of("build"),List.of("environment","environment"),List.of("vivy_core"))){
      graph.put("build",broken);
      try{SkillAssembly.checkMembers(graph);throw new AssertionError();}
      catch(java.io.IOException expected){System.out.println(expected.getMessage());}
    }
    JSONArray members=graphArray(apps);
    NativeTools tools=new NativeTools(true,false,false,null);
    for(int i=0;i<100;i++){
      String id="helper"+i;
      members.put(id);apps.put(new JSONObject().put("id",id).put("description","sample utility "+i)
          .put("agentGuide","DO_NOT_INLINE_"+i+"-"+"x".repeat(500)).put("version","1.0.0"));
    }
    CoreCatalog catalog=new CoreCatalog(apps,312,true,"Running",false,false,true);
    JSONObject index=catalog.query(new JSONObject(),tools.definitions,"{}");
    check(index.has("next")&&!index.toString().contains("DO_NOT_INLINE"));
    int count=index.getJSONArray("members").length(),bytes=size(index);
    while(index.has("next")){
      index=catalog.query(new JSONObject().put("offset",index.getInt("next")),tools.definitions,"{}");
      count+=index.getJSONArray("members").length();
    }
    check(count==apps.length());
    JSONObject q=new JSONObject().put("query","metrics");
    JSONObject found=catalog.query(q,tools.definitions,"{}");
    check(found.toString().contains("observability"));
    JSONObject design=catalog.query(new JSONObject("{member:mobile_design}"),tools.definitions,"{}");
    check(design.toString().contains("session_log") && design.toString().contains("patterns"));
    JSONObject member=new JSONObject().put("member","observability");
    JSONObject action=catalog.query(member,tools.definitions,"{}");
    check(action.toString().contains("session_log")&&!action.toString().contains("DO_NOT_INLINE"));
    JSONObject repeated=catalog.query(member,tools.definitions,"{}");
    check(repeated.getBoolean("unchanged"));
    check(catalog.query(member.put("refresh",true),tools.definitions,"{}").has("members"));
    JSONObject lookup=new JSONObject("{member:image_studio}");
    JSONObject image=catalog.query(lookup,tools.definitions,"{}").getJSONArray("members").getJSONObject(0);
    check(!image.getBoolean("selected") && image.getJSONObject("actionSpecs").has("generate") &&
        image.getJSONObject("actionSpecs").has("inspect") && !image.has("resources"));
    CoreCatalog readOnly=new CoreCatalog(apps,412,true,"Running",false,true,false);
    check(!readOnly.query(lookup,tools.definitions,"{}").toString().contains("actionSpecs"));
    JSONObject git=catalog.query(new JSONObject("{member:git}"),tools.definitions,"{}").getJSONArray("members").getJSONObject(0);
    check(!git.has("resources")&&!git.has("actions")&&!git.has("actionSpecs"));
    check(catalog.query(new JSONObject("{member:skill_creator}"),tools.definitions,"{}").toString().contains("workspace"));
    System.out.println(count+" reachable, index page="+bytes+" search+detail="+(size(action)+size(found))+
        " repeated="+size(repeated)+" all manifests="+size(apps)+" UTF8 bytes");
  }
  private static JSONArray graphArray(JSONArray apps)throws Exception{
    for(int i=0;i<apps.length();i++)if("vivy_core".equals(apps.getJSONObject(i).getString("id")))
      return apps.getJSONObject(i).getJSONArray("members");
    throw new AssertionError();
  }
}
