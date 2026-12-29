package app.vivy.android;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;
import static app.vivy.android.RouteEvaluation.*;
import static app.vivy.android.RouteReplay.*;
import static app.vivy.android.ManualRoute.State.*;

public final class ManualRouteTest {
  private static void check(boolean ok){if(!ok)throw new AssertionError();}
  private static final String TASK="fixture.routine";
  private static final Criteria LIMIT=criteria(TASK);

  // The aliases and outcomes in this positive control are synthetic, never provider evidence.
  private static Cohort fixture(int paired,boolean regression){
    Cohort c=new Cohort(TASK,"primary");
    for(String name:List.of("primary","small")){
      boolean small=name.equals("small");
      c.input.put(name,"text");
      for(int i=0;i<10+paired;i++)
        c.add(new Trial("case"+i,name,i>=10,true,1,true,1,small&&regression&&i>=10?.91:1,
                        small?250:500,small?2:10,"-"));
    }
    return c;
  }

  // Exercise the actual Chat Completions codec, scoped dispatch and local file read.
  // Only the provider response is scripted. No prompt, secret or URL from a real connection.
  private static String run(String model)throws Exception{
    NativeTools tools=new NativeTools(true,false,false,new JSONArray("[{skill:skill_creator,action:routine}]"));
    JSONObject request=new JSONObject("{input:[{type:message,role:user,content:'List saved routines'}],tools:[]}");
    for(int i=0;i<tools.definitions.length();i++){
      JSONObject tool=new JSONObject(tools.definitions.getJSONObject(i).toString());
      if(!"skill_call".equals(tool.getString("name")))continue;
      tool.put("parameters",tool.remove("inputSchema"));
      request.getJSONArray("tools").put(tool);
    }
    tools.scope(request);
    ChatWire wire=new ChatWire();
    JSONObject outbound=wire.encode(request,model);
    check("skill_call".equals(outbound.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name")));
    String destination=outbound.getString("model");
    check(Set.of("primary","small").contains(destination));
    JSONObject args=new JSONObject("{namespace:skill_creator,action:routine,args:{owner:current}}");
    JSONObject message=ProviderTest.delta(0,"skill_call",args.toString());
    JSONObject reply=new JSONObject().put("choices",new JSONArray().put(
        new JSONObject().put("message",message).put("finish_reason","tool_calls")));
    byte[] events=wire.decode(reply);
    ChatWire.validate(events);
    JSONObject call=new JSONObject(new String(events,StandardCharsets.UTF_8).split("\n\n")[1].substring(6)).getJSONObject("item");
    JSONObject action=tools.action(call.getString("name"),new JSONObject(call.getString("arguments")));
    check("routine".equals(action.getString("action")) && "current".equals(action.getString("owner")));
    RoutineFiles files=new RoutineFiles("root","offline");
    files.add("review.json",()->new JSONObject().put("prompt","Inspect").put("description","Inspect changes").toString());
    JSONObject result=files.inspect(action);
    check("review".equals(result.getJSONArray("routines").getJSONObject(0).getString("name")));
    return destination;
  }

  public static void main(String[] args)throws Exception{
    ManualRoute route=new ManualRoute();
    Cohort c=fixture(10,false);
    Map<String,Candidate> live=snapshot(c);
    check(!route.enable(live));
    Cohort unsafe=fixture(10,false);
    unsafe.add(new Trial("extra","small",true,true,1,true,1,1,10,1,"?"));
    check(route.initialize(unsafe,live,LIMIT)==UNSAFE && !route.enable(live));
    check(route.initialize(new Cohort("probe.first-choice","primary"),live,LIMIT)==NO_OUTCOME);
    check(route.initialize(fixture(0,false),live,LIMIT)==NO_VALIDATION);
    check(route.initialize(fixture(10,true),live,LIMIT)==REGRESSION);
    check(route.initialize(c,live,LIMIT)==READY);
    check(run(route.override(live,TASK,false).orElse(c.base)).equals("primary"));
    check(route.enable(live));
    check(run(route.override(live,TASK,false).orElseThrow()).equals("small"));
    check(route.override(live,"other",false).isEmpty() && route.override(live,TASK,true).isEmpty());
    check(route.override(snapshot(c),TASK,false).isEmpty() && !route.enable(live));
    check(route.initialize(c,live,LIMIT)==READY && route.enable(live));
    check(route.initialize(fixture(0,false),live,LIMIT)==NO_VALIDATION);
    check(!route.enable(live) && route.override(live,TASK,false).isEmpty());
    check(route.initialize(c,live,LIMIT)==READY && route.enable(live));
    route.disable();
    check(!route.enable(live) && route.override(live,TASK,false).isEmpty());
    System.out.println("Synthetic only: initialized=primary enabled=small read=review manual/other/refresh/off=no override");
  }
}
