package app.vivy.android;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

public final class CompositionTest {
  static void check(boolean value){if(!value)throw new AssertionError();}
  static int size(Object obj){return obj.toString().getBytes(StandardCharsets.UTF_8).length;}
  public static void main(String[] args)throws Exception{
    JSONObject source=new JSONObject().put("module/.skill/skills.json","{shared:'2.1.1',disabled:false}")
        .put("files/skills.json","not a project declaration")
        .put("broken/.skill/skills.json","{");
    check(SkillScope.affected(source,Collections.singletonMap("shared",null)));
    check(SkillScope.affected(source,Collections.singletonMap("shared","2.1.2")));
    check(!SkillScope.affected(source,Collections.singletonMap("shared","2.1.1")));
    check(!SkillScope.affected(source,Collections.singletonMap("disabled",null)));
    check(!SkillScope.affected(source,Collections.singletonMap("unrelated",null)));
    JSONObject host=new JSONObject().put(SkillScope.FILE,"{device:'1'}");
    Map<String,String> removal=Collections.singletonMap("device",null);
    check(SkillScope.affected(host,removal));
    check(!SkillScope.affected(host,removal,"device","1"));
    check(SkillScope.affected(host,removal,"device","2"));
    host.put("nested/"+SkillScope.FILE,"{device:'1'}");
    check(SkillScope.affected(host,removal,"device","1"));
    check(!new SkillScope(host,"",Map.of("device","1")).requested().contains("device"));
    check(new SkillScope(host,"nested",Map.of("device","1")).requested().contains("device"));
    Map<String,List<String>> graph=new HashMap<>();
    JSONArray apps=new JSONArray();
    try(var dirs=Files.walk(Path.of("application/skills"))){
      for(Path dir:dirs.filter(p -> SkillAssembly.appId(p.toString())!=null).sorted().toList()){
        JSONObject src=new JSONObject(Files.readString(dir));
        JSONArray children=src.optJSONArray("members");
        List<String> ids=new ArrayList<>();
        if(children!=null)for(int i=0;i<children.length();i++)ids.add(children.getString(i));
        check(src.getString("id").equals(SkillAssembly.appId(dir.toString())));
        check(graph.put(src.getString("id"),ids)==null);apps.put(src);
      }
    }
    SkillAssembly.checkMembers(graph);
    check(graph.get("vivy_core").equals(List.of("agent","connection","environment","build","observability","mobile_design","interaction_design","ui_preview")));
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
    check(catalog.index().contains("git") && catalog.index().length()<270 && !catalog.index().contains("DO_NOT_INLINE"));
    JSONObject terms=new JSONObject().put("query","github file compare");
    JSONObject best=catalog.query(terms,tools.definitions,"{}").getJSONArray("members").getJSONObject(0);
    check(best.getString("id").equals("git") && !best.has("actionSpecs"));
    CoreCatalog order=new CoreCatalog(new JSONArray("[{id:east,description:lantern},{id:west,description:orchard}]"),
        312,true,"Running",false,false,true);
    for(String first:List.of("orchard lantern","lantern orchard","skill orchard lantern")) {
      String id=order.query(new JSONObject().put("query",first).put("refresh",true),tools.definitions,"{}")
          .getJSONArray("members").getJSONObject(0).getString("id");
      check(id.equals(first.startsWith("lantern")?"east":"west"));
    }
    JSONObject wrong=catalog.query(terms.put("member","skill"),tools.definitions,"{}");
    check(wrong.has("error") && wrong.getJSONArray("suggestedIds").getString(0).equals("git") && !wrong.has("members"));
    JSONObject near=catalog.query(new JSONObject("{member:'mobile-design'}"),tools.definitions,"{}");
    check(near.has("error") && !near.has("members") && near.getJSONArray("suggestedIds").getString(0).equals("mobile_design"));
    JSONObject unknown=new JSONObject("{member:nonexistentextension}");
    check(!catalog.query(unknown,tools.definitions,"{}").has("publicSearch"));
    check(catalog.query(unknown,new JSONArray("[{name:skill_search}]"),"{}").getJSONObject("publicSearch").getString("tool").equals("skill_search"));
    JSONArray publicTools=new JSONArray("[{name:skill_search}]");
    for(String term:List.of("zqnorth-skill","zqnorth app","extension zqnorth","zqnorth applications")){
      for(String field:List.of("member","query")){
        JSONObject miss=new JSONObject().put(field,term);
        JSONObject answer=catalog.query(miss,publicTools,"{}");
        check(answer.getJSONArray("suggestedIds").length()==0 && answer.has("publicSearch")
            && answer.getString("retry").contains("skill_search") && !answer.toString().contains("zqnorth"));
        check(!catalog.query(miss,tools.definitions,"{}").has("publicSearch"));
        check(!catalog.query(miss.put("offset",5),publicTools,"{}").has("publicSearch"));
      }
    }
    JSONObject alias=catalog.query(new JSONObject("{member:'skill-creator'}"),publicTools,"{}");
    check(alias.getJSONArray("suggestedIds").getString(0).equals("skill_creator") &&
        !alias.has("publicSearch") && !alias.has("members"));
    check(catalog.query(new JSONObject("{query:'Skill Creator'}"),publicTools,"{}")
        .getJSONArray("members").getJSONObject(0).getString("id").equals("skill_creator"));
    JSONObject design=catalog.query(new JSONObject("{member:mobile_design}"),tools.definitions,"{}");
    check(design.toString().contains("session_log") && design.toString().contains("patterns"));
    JSONObject ui=catalog.query(new JSONObject("{member:UI,refresh:true}"),tools.definitions,"{}")
        .getJSONArray("members").getJSONObject(0);
    check(ui.getString("id").equals("mobile_design") && ui.getJSONObject("actionSpecs").has("contrast")
        && !ui.getJSONObject("actionSpecs").has("render") && !ui.has("searchAliases"));
    for(String term:List.of("UI","UI design","contrast","animation","界面设计","动效","数据表达")){
      JSONObject first=catalog.query(new JSONObject().put("query",term).put("refresh",true),tools.definitions,"{}")
          .getJSONArray("members").getJSONObject(0);
      check(first.getString("id").equals("mobile_design") && !first.has("searchAliases") && !first.has("actionSpecs"));
    }
    check(catalog.query(new JSONObject("{query:UI,refresh:true}"),tools.definitions,"{}")
        .getJSONArray("members").toString().contains("ui_preview"));
    // Search via the runtime directory, then use the returned id and registered action.
    NativeTools designTools=new NativeTools(true,false,false,
        new JSONArray("[{skill:mobile_design,action:contrast},{skill:mobile_design,action:resource,entry:patterns},{skill:skill_creator,action:search_public}]"));
    for(String term:List.of("页面布局","文字对比度","点击热区","检查弹窗的触控目标","按钮的动效是否自然")){
      JSONObject searchRequest=designTools.action("core_info",new JSONObject().put("query",term).put("refresh",true));
      JSONObject matches=catalog.query(searchRequest,designTools.definitions,"{}");
      check(!matches.has("publicSearch") && matches.has("members"));
      JSONObject summary=matches.getJSONArray("members").getJSONObject(0);
      String id=summary.getString("id");
      check(id.equals("mobile_design") && summary.getBoolean("available") && !summary.has("agentGuide"));
      JSONObject expand=designTools.action("core_info",new JSONObject().put("member",id).put("refresh",true));
      JSONObject detailRow=catalog.query(expand,designTools.definitions,"{}")
          .getJSONArray("members").getJSONObject(0);
      if(!term.contains("对比度")){
        JSONObject read=designTools.action("skill_call",new JSONObject("{action:resource,args:{name:patterns}}").put("namespace",id));
        String file=detailRow.getJSONObject("resources").getString(read.getString("name"));
        String patterns=Files.readString(Path.of("application/skills/vivy_core/skills",read.getString("namespace"),file));
        check(patterns.contains("48dp") && patterns.contains("Tab pages"));
        continue;
      }
      check(detailRow.getJSONObject("actionSpecs").has("contrast"));
      JSONObject request=new JSONObject("{action:contrast,args:{foreground:'#111111',background:'#FFFFFF'}}").put("namespace",id);
      JSONObject routed=designTools.action("skill_call",request);
      check(routed.getString("op").equals("skill") && routed.getString("namespace").equals(id)
          && routed.getString("action").equals("contrast") && routed.getString("foreground").equals("#111111"));
    }
    check(catalog.query(new JSONObject("{query:'查看天气预报'}"),designTools.definitions,"{}").has("publicSearch"));
    check(!catalog.query(new JSONObject("{member:'文字对比度'}"),designTools.definitions,"{}").has("members"));
    JSONArray independent=new JSONArray("[{id:mobile_design,version:'1'}]");
    JSONObject uiKey=new JSONObject("{member:ui}");
    check(new CoreCatalog(independent,312,true,"Running",false,false,false)
        .query(uiKey,tools.definitions,"{}").has("error"));
    independent.put(new JSONObject("{id:vivy_core,members:[mobile_design]}"))
        .put(new JSONObject("{id:ui,version:'1',reason:disabled}"));
    JSONObject exact=new CoreCatalog(independent,312,true,"Running",false,false,false)
        .query(uiKey,tools.definitions,"{}").getJSONArray("members").getJSONObject(0);
    check(exact.getString("id").equals("ui") && !exact.getBoolean("available"));
    check(!new CoreCatalog(apps,312,true,"Running",false,true,false)
        .query(uiKey,tools.definitions,"{}").toString().contains("actionSpecs"));
    JSONObject interaction=catalog.query(new JSONObject("{member:interaction_design}"),tools.definitions,"{}")
        .getJSONArray("members").getJSONObject(0);
    check(interaction.getJSONObject("resources").has("interactions"));
    check(interaction.getJSONObject("actionSpecs").getJSONObject("check").getString("effect").equals("read"));
    JSONObject member=new JSONObject().put("member","observability");
    JSONObject action=catalog.query(member,tools.definitions,"{}");
    check(action.toString().contains("session_log")&&!action.toString().contains("DO_NOT_INLINE"));
    JSONObject repeated=catalog.query(member,tools.definitions,"{}");
    check(repeated.getBoolean("unchanged"));
    check(repeated.getInt("build")==312 && !repeated.has("version")
        && repeated.getString("memberVersion").equals(action.getJSONArray("members").getJSONObject(0).getString("version")));
    JSONObject repeatSearch=catalog.query(q,tools.definitions,"{}");
    check(repeatSearch.getBoolean("unchanged") && repeatSearch.getInt("build")==312
        && !repeatSearch.has("version") && !repeatSearch.has("memberVersion"));
    check(catalog.query(member.put("refresh",true),tools.definitions,"{}").has("members"));
    JSONObject connection=catalog.query(new JSONObject("{member:connection}"),tools.definitions,"{}")
        .getJSONArray("members").getJSONObject(0);
    check(connection.getJSONObject("actionSpecs").getJSONObject("capabilities").getString("effect").equals("read"));
    check(catalog.query(new JSONObject("{query:media}"),tools.definitions,"{}").toString().contains("connection"));
    for (String term : new String[]{"生图","video","audio","3D"}) check(catalog.query(new JSONObject().put("query",term).put("refresh",true),tools.definitions,"{}").toString().contains("connection"));
    // Simulate the device directory, which retains only the current locale and local aliases.
    for (String term : new String[]{"生图","media"}) {
      JSONObject projected=new JSONObject().put("id","connection").put("name","Connection")
          .put("searchAliases",term+" privateAlias");
      CoreCatalog mobile=new CoreCatalog(new JSONArray().put(projected),312,true,"Running",false,false,false);
      JSONObject match=mobile.query(new JSONObject().put("query",term),tools.definitions,"{}");
      check(match.getJSONArray("members").getJSONObject(0).getString("id").equals("connection"));
      check(!match.toString().contains("privateAlias"));
      check(!mobile.query(new JSONObject("{member:connection}"),tools.definitions,"{}").toString().contains("privateAlias"));
    }
    JSONObject lookup=new JSONObject("{member:image_studio}");
    JSONObject image=catalog.query(lookup,tools.definitions,"{}").getJSONArray("members").getJSONObject(0);
    check(!image.has("selected") && image.getJSONObject("actionSpecs").has("generate") &&
        image.getJSONObject("actionSpecs").has("inspect") && !image.has("resources"));
    CoreCatalog readOnly=new CoreCatalog(apps,412,true,"Running",false,true,false);
    check(!readOnly.query(lookup,tools.definitions,"{}").toString().contains("actionSpecs"));
    JSONObject git=catalog.query(new JSONObject("{member:git}"),tools.definitions,"{}").getJSONArray("members").getJSONObject(0);
    check(git.has("actionSpecs") && git.getJSONArray("operations").length()>0);
    JSONObject preview=catalog.query(new JSONObject("{member:ui_preview}"),tools.definitions,"{}").getJSONArray("members").getJSONObject(0);
    check(preview.getJSONObject("actionSpecs").has("render"));
    check(preview.getJSONObject("resources").has("html_review"));
    check(!preview.toString().contains("preview_layers.py"));
    JSONObject src=new JSONObject().put(".skill/skills.json","{editor:'1',web:false}")
        .put("android/.skill/skills.json","{editor:'2',web:'1',local:'1'}");
    SkillScope root=new SkillScope(src,""), nested=new SkillScope(src,"android/app/");
    check(root.reason("editor","1",false).isEmpty() && root.reason("local","1",false).equals("outside_project"));
    check(!nested.reason("editor","2",true).isEmpty() && !nested.reason("web","1",true).isEmpty());
    check(nested.reason("local","1",false).isEmpty() && nested.reason("local","2",false).equals("version_mismatch"));
    check(!new SkillScope(new JSONObject(),"").reason("editor","1",false).isEmpty());
    check(!new SkillScope(src.put(".skill/skills.json","bad"),"").reason("web","1",true).isEmpty());
    JSONObject provider=new JSONObject("{member:skill_creator}");
    JSONObject local=catalog.query(provider,tools.definitions,"{}");
    check(local.toString().contains("workspace") && !local.has("publicSearch"));
    NativeTools searchTools=new NativeTools(true,false,false,
        new JSONArray("[{skill:skill_creator,action:search_public}]"));
    JSONObject route=searchTools.action("skill_search",new JSONObject("{query:zqnorth}"));
    JSONObject detail=catalog.query(provider,searchTools.definitions,"{}");
    JSONObject owner=detail.getJSONArray("members").getJSONObject(0);
    JSONObject search=detail.getJSONObject("publicSearch");
    check(search.getString("provider").equals(route.getString("namespace"))
        && owner.getString("id").equals(search.getString("provider"))
        && search.getString("tool").equals("skill_search") && !search.getBoolean("targetChecked")
        && !search.has("version") && !search.has("installed"));
    JSONObject again=catalog.query(provider,searchTools.definitions,"{}");
    check(again.getBoolean("unchanged") && again.getString("member").equals(owner.getString("id"))
        && again.getString("memberVersion").equals(owner.getString("version"))
        && !again.getJSONObject("publicSearch").getBoolean("targetChecked"));
    check(!catalog.query(member,searchTools.definitions,"{}").has("publicSearch"));
    check(!readOnly.query(provider,searchTools.definitions,"{}").has("publicSearch"));
    System.out.println(count+" reachable, index page="+bytes+" search+detail="+(size(action)+size(found))+
        " repeated="+size(repeated)+" all manifests="+size(apps)+" UTF8 bytes");
  }
  private static JSONArray graphArray(JSONArray apps)throws Exception{
    for(int i=0;i<apps.length();i++)if("vivy_core".equals(apps.getJSONObject(i).getString("id")))
      return apps.getJSONObject(i).getJSONArray("members");
    throw new AssertionError();
  }
}
