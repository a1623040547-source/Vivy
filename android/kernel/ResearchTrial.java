package app.vivy.android;

import java.util.*;
import org.json.*;

/** Both models see the same isolated project. A second project checks the proposed result. */
final class ResearchTrial {
  static final int TASKS=6, SUITE=3;
  interface Send { byte[] send(String model,JSONObject request,ChatWire wire)throws Exception; }
  record Score(int correct,long millis,int receipts) {
    // Older score snapshots do not distinguish tool failures from answer failures.
    Score(int correct,long millis){this(correct,millis,-1);}
  }
  record Pair(String current,String candidate,Score baseline,Score alternative,boolean qualified) {}
  record Sample(String name,JSONObject args,String prompt,String answer) {}

  static Pair compare(String current,String candidate,Send send)throws Exception {
    return compare(current,candidate,send,new JSONArray(),rows->{});
  }

  // Commit one whole model/tool/answer sample at a time. A partial exchange
  // is never counted, and no prompt or provider response enters the journal.
  interface Commit { void save(JSONArray completed)throws Exception; }
  static Pair compare(String current,String candidate,Send send,JSONArray completed,Commit commit)throws Exception {
    if(completed.length()>TASKS*2)throw new IllegalArgumentException();
    // Validate the whole prefix before issuing any further model request.
    for(int i=0;i<completed.length();i++){
      JSONObject row=completed.optJSONObject(i);
      if(row==null || !(row.opt("passed") instanceof Boolean passed) ||
          row.has("receipt") && (!(row.opt("receipt") instanceof Boolean received) || passed && !received) ||
          !(row.opt("nanos") instanceof Long || row.opt("nanos") instanceof Integer) ||
          row.getLong("nanos")<0 || row.getLong("nanos")>600_000_000_000L)
        throw new IllegalArgumentException("Invalid comparison checkpoint");
    }
    int step=0;
    NativeTools tools=new NativeTools(false,true,true,false,null);
    tools.restrictResearch();
    JSONArray specs=new JSONArray();
    for(int i=0;i<tools.definitions.length();i++){
      JSONObject def=new JSONObject(tools.definitions.getJSONObject(i).toString());
      // Responses providers may require every declared property. These samples
      // score one lookup, so don't offer batch or paging arguments here.
      JSONObject schema=(JSONObject)def.remove("inputSchema");
      JSONObject fields=schema.getJSONObject("properties");
      fields.remove("also");
      fields.remove("offset");
      switch(def.getString("name")){
        case "project_read" -> def.put("description","Read one project-relative file.");
        case "project_search" -> def.put("description","Search the project for one case-sensitive literal. Matches include line text.");
      }
      def.put("parameters",schema);
      specs.put(def);
    }
    int[] correct={0,0},receipts={0,0};
    long[] elapsed={0,0};
    boolean gain=true;
    for(int round=0;round<2;round++){
      String path=round==0?"files/notes.txt":"files/index.txt";
      String field=round==0?"region":"stage",value=round==0?"north":"west";
      String key=round==0?"release":"origin",code=round==0?"maple":"cedar";
      String rev=round==0?"r17":"r25";
      JSONObject files=new JSONObject().put(path,field+"="+value+"\n"+key+"="+code)
          .put("files/archive.txt","status=retired").put("android/app/AndroidManifest.xml","<manifest/>");
      Sample[] cases={
          new Sample("project_list",new JSONObject(),"List the selected project and return only the revision.",rev),
          new Sample("project_read",new JSONObject().put("path",path),"Read "+path+" and return only the value of "+field+".",value),
          new Sample("project_search",new JSONObject().put("query",key),"Search the project for the exact word \""+key+"\". Return only its value after the equals sign.",code)};
      long[] time={0,0};
      int before=correct[0];
      for(int i=0;i<cases.length;i++)for(int turn=0;turn<2;turn++){
        int side=(i+turn+round)%2;
        if(step==completed.length()){
          long start=System.nanoTime();
          RoutingTrial.Outcome outcome=run(side==0?current:candidate,tools,specs,files,rev,cases[i],send);
          completed.put(new JSONObject().put("nanos",System.nanoTime()-start)
              .put("passed",outcome==RoutingTrial.Outcome.PASSED)
              .put("receipt",outcome!=RoutingTrial.Outcome.WRONG_TOOL));
          commit.save(completed);
        }
        JSONObject row=completed.getJSONObject(step++);
        long duration=row.getLong("nanos");
        if(duration<0 || duration>600_000_000_000L)throw new IllegalArgumentException();
        if(row.getBoolean("passed"))correct[side]++;
        if(!row.has("receipt"))receipts[side]=-1;
        else if(receipts[side]>=0 && row.getBoolean("receipt"))receipts[side]++;
        time[side]+=duration;
      }
      for(int i=0;i<2;i++)elapsed[i]+=time[i];
      // Compare speed only when both finished all tasks. Both rounds must agree.
      gain &= correct[0]-before<cases.length || time[1]<time[0]*0.8;
    }
    return new Pair(current,candidate,new Score(correct[0],elapsed[0]/1000000,receipts[0]),
        new Score(correct[1],elapsed[1]/1000000,receipts[1]),gain && correct[1]==TASKS && receipts[1]==TASKS && receipts[0]>=0);
  }

  private static RoutingTrial.Outcome run(String model,NativeTools tools,JSONArray specs,JSONObject files,String rev,
      Sample sample,Send send)throws Exception {
    ChatWire wire=new ChatWire();
    JSONArray input=new JSONArray().put(new JSONObject().put("role","user").put("type","message")
        .put("content",sample.prompt+" Use one tool. No explanation."));
    JSONObject request=new JSONObject().put("input",input).put("tools",specs)
        .put("instructions","Look up the requested field in a read-only project. Your final answer must contain only the raw value with no label, quotes or punctuation.");
    byte[] first=send.send(model,request,wire);
    ChatWire.validate(first);
    JSONObject call=null;
    JSONArray output=RoutingTrial.outputs(first);
    for(int i=0;i<output.length();i++){
      JSONObject item=output.getJSONObject(i);
      if("reasoning".equals(item.optString("type")))continue;
      if(call!=null || !"function_call".equals(item.optString("type")) ||
          !sample.name.equals(item.optString("name")))return RoutingTrial.Outcome.WRONG_TOOL;
      call=item;
    }
    if(call==null || !call.optString("call_id","").matches("[A-Za-z0-9_-]{1,128}"))return RoutingTrial.Outcome.WRONG_TOOL;
    JSONObject args=RoutingTrial.arguments(call);
    if(args==null)return RoutingTrial.Outcome.WRONG_TOOL;
    if("project_read".equals(sample.name) && Integer.valueOf(0).equals(args.opt("offset")))args.remove("offset");
    if(args.length()!=sample.args.length())return RoutingTrial.Outcome.WRONG_TOOL;
    for(Iterator<String> it=sample.args.keys();it.hasNext();){
      String k=it.next();
      if(!sample.args.get(k).equals(args.opt(k)))return RoutingTrial.Outcome.WRONG_TOOL;
    }
    JSONObject receipt=ProjectInspection.inspect("app.example.notes",rev,"Notes",files,tools.action(sample.name,args));
    input.put(new JSONObject().put("type","function_call").put("name",sample.name)
        .put("call_id",call.getString("call_id")).put("arguments",call.getString("arguments")));
    input.put(new JSONObject().put("type","function_call_output").put("call_id",call.getString("call_id"))
        .put("output",receipt.toString()));
    byte[] result=send.send(model,request,wire);
    return RoutingTrial.exactAnswer(result,sample.answer)
        ? RoutingTrial.Outcome.PASSED : RoutingTrial.Outcome.WRONG_RESULT;
  }
}
