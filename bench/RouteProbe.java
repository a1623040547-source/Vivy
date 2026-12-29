package app.vivy.android;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Read-only JVM boundary for one decision and one answer. Only two local tools exist. */
public final class RouteProbe {
  private final NativeTools tools;
  private final ChatWire wire=new ChatWire();
  private final JSONObject request=new JSONObject("{input:[],tools:[]}");
  private final JSONObject first;
  private final boolean lookup;

  RouteProbe(String task)throws Exception {
    lookup=switch(task){case "git"->true;case "routine"->false;default->throw new IllegalArgumentException();};
    String question=lookup ? "Check the installed Git Skill version. Reply only with its version number." :
        "Which saved routine in this project checks color contrast? Reply only with its exact name.";
    request.getJSONArray("input").put(new JSONObject().put("type","message").put("role","user").put("content",question));
    tools=new NativeTools(true,false,false,new JSONArray("[{skill:skill_creator,action:routine}]"));
    for(int i=0;i<tools.definitions.length();i++){
      JSONObject tool=new JSONObject(tools.definitions.getJSONObject(i).toString());
      if(!Set.of("skill_call","core_info").contains(tool.getString("name")))continue;
      tool.put("parameters",tool.remove("inputSchema"));
      request.getJSONArray("tools").put(tool);
    }
    tools.scope(request);
    first=wire.encode(request,"offline");
  }

  private JSONObject catalog(JSONObject action)throws Exception{
    JSONArray entries=new JSONArray();
    try(var paths=Files.walk(Path.of("application/skills"))){
      for(Path p:paths.filter(path->path.endsWith("skill.json")).sorted().toList())
        entries.put(new JSONObject(Files.readString(p)));
    }
    return new CoreCatalog(entries,958,false,"",false,false,true).query(action,tools.definitions,"{}");
  }

  private static JSONObject routines(JSONObject action)throws Exception{
    if(!"current".equals(action.optString("owner","current")) || !"routine".equals(action.optString("action"))
        || !"skill_creator".equals(action.optString("namespace")))throw new IllegalArgumentException();
    RoutineFiles files=new RoutineFiles("root","offline");
    files.add("ink-check.json",()->"{\"description\":\"Check color contrast\",\"prompt\":\"Inspect contrast\"}");
    files.add("spacing.json",()->"{\"description\":\"Inspect margins\",\"prompt\":\"Check spacing\"}");
    try{return RoutineFiles.receipt("routine",files.inspect(action),"");}
    catch(java.io.IOException missing){throw new IllegalArgumentException(missing);}
  }

  JSONObject step(JSONObject proposal)throws Exception{
    String name=proposal.optString("name");
    JSONObject parameters=proposal.optJSONObject("arguments");
    boolean selected=lookup?"core_info".equals(name):
        "skill_call".equals(name) && parameters!=null && "skill_creator".equals(parameters.optString("namespace"))
            && "routine".equals(parameters.optString("action"));
    JSONObject result=new JSONObject().put("selected",selected).put("receipt",false);
    if(!Set.of("skill_call","core_info").contains(name))return result.put("rejected","unknown_tool");
    try{
      JSONObject args=proposal.getJSONObject("arguments");
      JSONObject message=ProviderTest.delta(0,name,args.toString());
      byte[] events=wire.decode(new JSONObject().put("choices",new JSONArray().put(
          new JSONObject().put("message",message).put("finish_reason","tool_calls"))));
      ChatWire.validate(events);
      JSONObject call=new JSONObject(new String(events,StandardCharsets.UTF_8).split("\n\n")[1].substring(6)).getJSONObject("item");
      JSONObject action=tools.action(call.getString("name"),new JSONObject(call.getString("arguments")));
      JSONObject output="core_info".equals(name)?catalog(action):routines(action);
      JSONArray rows=output.optJSONArray("members");
      boolean found=false;
      if(lookup && rows!=null)for(int i=0;i<rows.length();i++)
        found|="git".equals(rows.getJSONObject(i).optString("id"));
      if(!lookup && output.optBoolean("ok")){
        JSONObject data=output.getJSONObject("data");
        JSONArray list=data.optJSONArray("routines");
        found="ink-check".equals(data.optString("name"));
        if(list!=null)for(int i=0;i<list.length();i++)found|="ink-check".equals(list.getJSONObject(i).optString("name"));
      }
      request.getJSONArray("input").put(call).put(new JSONObject().put("type","function_call_output")
          .put("call_id",call.getString("call_id")).put("output",output.toString()));
      return result.put("receipt",selected && found).put("next",wire.encode(request,"offline"));
    }catch(JSONException|IllegalArgumentException|ModelFailure e){
      return result.put("rejected","invalid_call");
    }
  }

  public static void main(String[] args)throws Exception{
    if(args.length==0){
      var a=new RouteProbe("git").step(new JSONObject("{name:core_info,arguments:{member:git}}"));
      var b=new RouteProbe("routine").step(new JSONObject("{name:skill_call,arguments:{namespace:skill_creator,action:routine,args:{owner:current}}}"));
      var c=new RouteProbe("routine").step(new JSONObject("{name:skill_call,arguments:{namespace:skill_creator,action:run_routine,args:{}}}"));
      if(!a.getBoolean("receipt") || !b.getBoolean("receipt") || c.has("next") || c.getBoolean("selected"))throw new AssertionError();
      System.out.println("Scripted control: local metadata and routine lookup passed, execution denied");
      return;
    }
    RouteProbe probe=new RouteProbe(args[0]);
    System.out.println(args.length==1?probe.first:probe.step(new JSONObject(new String(System.in.readAllBytes(),StandardCharsets.UTF_8))));
  }
}
