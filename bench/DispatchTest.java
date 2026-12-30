package app.vivy.android;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

final class DispatchTest {
  static JSONObject installed(String id)throws Exception {
    try(var files=Files.walk(Path.of("application/skills"))){
      String path=SkillAssembly.path(files.map(Path::toString).iterator(),id);
      return new JSONObject(Files.readString(Path.of(path)));
    }
  }
  static JSONArray worker(boolean external,JSONArray entries,JSONArray actions)throws Exception {
    Process p=new ProcessBuilder("node","bench/scoped-dispatch.cjs").redirectError(ProcessBuilder.Redirect.INHERIT).start();
    try(var stream=p.getOutputStream()){
      stream.write(new JSONObject().put("external",external).put("entries",entries).put("actions",actions)
          .toString().getBytes(StandardCharsets.UTF_8));
    }
    String data=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
    if(p.waitFor()!=0)throw new AssertionError("Worker failed");
    return new JSONArray(data);
  }
  static void reject(NativeTools tools,String args)throws Exception {
    try{tools.action("skill_call",new JSONObject(args));throw new AssertionError("Unexpected dispatch");}
    catch(ModelFailure denied){if(!denied.code.equals("unsupported_tool"))throw denied;}
  }
  public static void main(String[] args)throws Exception {
    for (String folder : new String[]{"quality","tools","prompts","tests"}) {
      JSONObject metadata=new JSONObject().put("application/"+folder+"/.skill/skills.json","{\"web\":false}");
      for(boolean prior:new boolean[]{false,true}) {
        QualityPlan plan=QualityPlan.compile(prior?new JSONObject():metadata,prior?metadata:new JSONObject(),java.util.List.of());
        JSONObject counts=plan.summary();
        for(var keys=counts.keys();keys.hasNext();) if(counts.getInt(keys.next())!=0)throw new AssertionError(folder);
        if(!plan.warnings.isEmpty())throw new AssertionError("invalid warning "+folder);
      }
    }
    JSONObject restored=new JSONObject("{skillBindings:{same:x,replaced:old,removed:y}}");
    SkillScope.resume(restored,new JSONObject("{same:x,replaced:new,added:z}"));
    JSONObject pins=restored.getJSONObject("skillBindings");
    if(pins.length()!=1 || !"x".equals(pins.getString("same")))throw new AssertionError("restored scope");
    JSONObject legacy=new JSONObject();
    SkillScope.resume(legacy,new JSONObject("{added:z}"));
    if(legacy.getJSONObject("skillBindings").length()!=0)throw new AssertionError("legacy scope");
    JSONArray publicTools=new JSONArray();
    for(String name:new String[]{"web","skill_creator"})
      publicTools.put(installed(name));
    for(boolean external:new boolean[]{false,true}) {
      NativeTools plan=new NativeTools(true,external,false,true,worker(external,publicTools,null));
      reject(plan,"{namespace:web,action:fill,args:{}}");
      String digest="a".repeat(64);
      String runRoutine="{namespace:skill_creator,action:run_routine,args:{owner:root,name:count,digest:'"+digest+"',input:{stdin:\"one\\ntwo\\n\"}}}";
      reject(plan,runRoutine);
      NativeTools execute=new NativeTools(true,external,false,false,worker(external,publicTools,null));
      for(String request:new String[]{
          "{namespace:skill_creator,action:routine,args:{owner:root,name:count}}",
          "{namespace:skill_creator,action:save_routine,args:{owner:root,name:count,digest:new,document:{description:Count,prompt:Review}}}",
          runRoutine}){
        JSONObject action=execute.action("skill_call",new JSONObject(request));
        String op=action.getString("action");
        JSONObject data=new JSONObject().put("owner","root").put("name","count").put("digest",digest);
        if(op.equals("run_routine"))data.put("status","ok").put("output","2\n");
        else data.put("description","Count").put("prompt","Review");
        action.put("testReply",RoutineFiles.receipt(op,data,"one\ntwo\n"));
        worker(external,publicTools,new JSONArray().put(action));
      }
      reject(plan,"{namespace:skill_creator,action:stage_skill,args:{}}");
      for(JSONObject action:new JSONObject[]{
          plan.action("skill_search",new JSONObject("{query:'本地化'}")),
          plan.action("skill_call",new JSONObject("{namespace:web,action:search,args:{query:Android}}")),
          plan.action("skill_call",new JSONObject("{namespace:web,action:fetch,args:{url:'https://example.org/'}}"))})
        worker(external,publicTools,new JSONArray().put(action));
    }
    System.out.println("Plan research: packaged Creator and Web reached the read-only bridge for host and standalone projects.");
    JSONArray connection=new JSONArray().put(installed("connection"));
    for(boolean external:new boolean[]{false,true}) {
      NativeTools tools=new NativeTools(true,external,false,worker(external,connection,null));
      worker(external,connection,new JSONArray().put(tools.action("skill_call",
          new JSONObject("{namespace:connection,action:capabilities,args:{}}"))));
      reject(tools,"{namespace:connection,action:configure,args:{}}");
    }
    JSONObject preview=installed("ui_preview");
    JSONObject script=new JSONObject("{id:formatter,version:'1.0.0',scripts:[report],tools:[count]}");
    String review="{namespace:ui_preview,action:resource,args:{name:html_review}}";
    String render="{namespace:ui_preview,action:render,args:{component:'test.Header',files:['android/app/Header.kt']}}";
    String run="{namespace:formatter,action:run,args:{name:report,args:{text:'pinned'}}}";
    for(boolean external:new boolean[]{false,true}){
      JSONObject src=new JSONObject().put(".skill/skills.json","{formatter:'1.0.0'}")
          .put("android/.skill/skills.json","{formatter:false}");
      for(String root:new String[]{"","android/","other"}){
        SkillScope scope=new SkillScope(root.equals("other")?new JSONObject():src,root);
        JSONArray entries=new JSONArray();
        if(!root.equals("android/"))entries.put(preview);
        if(scope.reason("formatter","1.0.0",false).isEmpty())entries.put(script);
        JSONArray rows=worker(external,entries,null);
        NativeTools tools=new NativeTools(true,external,false,rows);
        if(root.isEmpty()){
          JSONArray calls=new JSONArray().put(tools.action("skill_call",new JSONObject(run)))
              .put(tools.action("skill_call",new JSONObject(render)));
          worker(external,entries,new JSONArray().put(tools.action("skill_call",new JSONObject(review))));
          worker(external,entries,calls);
          reject(tools,run.replace("report","unknown"));
          reject(new NativeTools(true,external,true,rows),render);
          tools.planning=true;
          reject(tools,render);
          reject(tools,run);
        } else {
          reject(tools,run);
          if(root.equals("android/")){reject(tools,render);reject(tools,review);}
        }
      }
    }
    System.out.println("Worker -> NativeTools -> Worker: installed script ran, preview request reached bridge, undeclared/revoked/plan denied.");
  }
}
