package app.vivy.android;
import java.io.*;
import java.util.*;
import org.json.*;
public class TraceTest {
  static void check(boolean ok){if(!ok)throw new AssertionError();}
  public static void main(String[] args)throws Exception{
    File root=new File(args[0]);
    check(SessionLog.crashCategory(new RuntimeException("secret",new NoClassDefFoundError("private"))).equals("crash_linkage"));
    check(SessionLog.crashCategory(new SecurityException("secret")).equals("crash_permission"));
    check(SessionLog.crashCategory(new OutOfMemoryError()).equals("crash_memory"));
    if(args[1].equals("crash")){
      Thread.setDefaultUncaughtExceptionHandler((thread,error)->{});
      SessionLog.start(root,"mock",()->946L);
      Thread fault=new Thread(()->{throw new IllegalStateException("private-data-must-not-appear");});
      fault.start();fault.join();return;
    }
    SessionLog.start(root);
    SessionLog a=new SessionLog("p","a","first");
    Main bulk=new Main(){ @Override public String getPackageName(){return "bulk";} };
    SessionLog b=SessionLog.forTask(bulk,"b",new JSONObject("{projectId:p,taskId:first}"));
    SessionLog c=new SessionLog("q","a","first");
    if(args[1].equals("read")){
      JSONObject r=a.query(new JSONObject(),null);
      check(r.getJSONArray("rows").length()>0);
      System.out.println("recovered without partial tail");
      return;
    }
    String id=SessionLog.span();
    for(int j=0;j<60;j++){
      for(int i=0;i<1000;i++)b.event("tool","ok",id,"git",0,0,0,0);
      b.query(new JSONObject().put("limit",1),null);
    }
    for(int i=0;i<45;i++)a.event("tool","ok",id,"grep",0,0,0,0);
    c.event("build","ok",id,"",0,1,0,0);
    a.event("model","error",id,"tool_format",400,1,0,23);
    JSONObject page=a.query(new JSONObject().put("limit",99),null);
    JSONArray rows=page.getJSONArray("rows");
    check(rows.length()==32);
    long cap=SessionLog.watermark();
    JSONObject brief=a.repairSummary(a.turn,cap);
    check(brief.getInt("retainedEvents")==46 && brief.getInt("retainedErrors")==1);
    check(brief.getJSONArray("rows").length()==1);
    JSONObject latestError=brief.getJSONArray("rows").getJSONObject(0);
    check(latestError.getInt("http")==400 && latestError.getLong("seq")==cap && !latestError.has("span"));
    check(a.repairSummary(a.turn,cap-1).getInt("retainedErrors")==0);
    check(a.repairSummary(SessionLog.id("missing"),cap).has("error"));
    check(c.repairSummary(a.turn,cap).getInt("retainedErrors")==0);
    SessionLog shared=new SessionLog("p","link","failed");
    shared.event("model","error",id,"service",400,0,0,1);
    new SessionLog("p","link","other").event("tool","ok","failed","git",0,0,0,2);
    long frozen=SessionLog.watermark();
    shared.event("model","error",id,"service",503,0,0,1);
    JSONObject filters=new JSONObject().put("limit",32);
    check(shared.repairSummary(shared.turn,frozen).getInt("retainedEvents")==1);
    JSONArray linked=shared.repairPage(shared.turn,frozen,filters).getJSONArray("rows");
    check(linked.length()==1 && linked.getJSONObject(0).getInt("http")==400 && filters.length()==1);
    check(shared.query(new JSONObject().put("subtree",shared.turn),null).getInt("count")==3);
    SessionLog late=new SessionLog("p","other","late");
    for(int i=0;i<9;i++)late.event("model","error",id,"service",500+i,0,0,1);
    late.event("turn","end",id,"",0,0,0,2);
    long until=SessionLog.watermark();
    late.event("model","error",id,"service",599,0,0,1);
    JSONObject report=late.repairSummary(late.turn,until);
    JSONArray events=report.getJSONArray("rows");
    check(events.length()==4 && report.getInt("retainedErrors")==9);
    check(events.getJSONObject(0).getInt("http")==506 && events.getJSONObject(3).getLong("seq")==until);
    check(report.toString().length()<640);
    System.out.println("Repair log: late errors, frozen boundary, project isolation, missing data and compact tail OK");
    check(a.query(new JSONObject().put("after",page.getLong("next")).put("limit",32),null).getInt("count")==14);
    long seq=rows.getJSONObject(0).getLong("seq");
    check(a.query(new JSONObject().put("seq",seq),null).getInt("count")==1);
    check(a.query(new JSONObject().put("subtree",a.turn).put("kind","model"),null).getInt("count")==1);
    check(a.query(new JSONObject().put("subtree",SessionLog.id(id)).put("kind","model"),null).getInt("count")==1);
    check(a.query(new JSONObject().put("subtree",a.chat).put("kind","model"),null).getInt("count")==1);
    check(a.query(new JSONObject().put("subtree",SessionLog.id("absent")),null).getInt("count")==0);
    check(c.query(new JSONObject(),null).getInt("count")==1);
    check(new SessionLog("p","a","second").previousFailure().contains("HTTP 400"));
    ByteArrayOutputStream tmp=new ByteArrayOutputStream();
    a.query(new JSONObject(),tmp);
    String[] lines=tmp.toString("UTF-8").trim().split("\n");
    check(lines.length==46);
    for(String l:lines){ long n=new JSONObject(l).getLong("seq");check(n>=seq);seq=n+1; }
    JSONObject summary=a.query(new JSONObject("{metrics:true}"),null).getJSONObject("metrics");
    check(summary.getInt("events")==46 && summary.getInt("toolResults")==1 && summary.getLong("modelMsTotal")==23 && summary.getInt("errorEvents")==1);
    check(summary.getInt("modelResponses")==1 && summary.getInt("http400")==1);
    JSONObject errors=a.query(new JSONObject("{status:error,limit:16}"),null);
    check(errors.getInt("count")==1 && !errors.has("next"));
    JSONObject failure=errors.getJSONArray("rows").getJSONObject(0);
    check(failure.getString("code").equals("tool_format") && failure.getLong("ms")==23);
    check(a.query(new JSONObject("{limit:16}"),null).getJSONArray("rows").length()==16);
    SessionLog rejected=new SessionLog("p","capability","one");
    JSONObject error=new JSONObject().put("param","tools").put("code","unsupported_parameter")
        .put("message","Bearer synthetic-private");
    ModelFailure reason=ModelFailure.service(422,new JSONObject().put("error",error).toString(),null);
    rejected.event("model","error",id,reason.code+"/"+reason.providerCode,reason.http,0,0,1);
    String prior=new SessionLog("p","capability","two").previousFailure();
    check(prior.contains("HTTP 422 tools_unsupported/unsupported_parameter"));
    rejected.event("model","error",id,"tools_unsupported/synthetic-private",422,0,0,1);
    ByteArrayOutputStream export=new ByteArrayOutputStream();
    rejected.query(new JSONObject(),export);
    check(!export.toString("UTF-8").contains("synthetic-private"));
    JSONObject step=new JSONObject().put("kind","model").put("message",error.getString("message"));
    TaskTrace.problem(step,reason.code,reason.http,false);
    JSONObject safe=TaskTrace.export(new JSONArray().put(step)).getJSONObject(0);
    check(safe.getString("code").equals("tools_unsupported") && safe.getInt("http")==422 && !safe.has("message"));
    SessionLog requests=new SessionLog("counts","sample","only");
    requests.event("model","start",id,"",0,0,0,0);
    requests.event("model","ok",id,"",200,0,0,17);
    // Older or truncated logs can have terminal events without starts.
    for(String entry:new String[]{"ok:7","cancelled:4813","error:11"}){
      String[] parts=entry.split(":");
      requests.event("model",parts[0],SessionLog.span(),"",0,0,0,Integer.parseInt(parts[1]));
    }
    JSONObject measurements=requests.query(new JSONObject("{metrics:true}"),null).getJSONObject("metrics");
    check(measurements.getInt("modelRequests")==4 && measurements.getInt("cancelledModels")==1 &&
        measurements.getLong("modelMsTotal")==4848 && measurements.getInt("modelResponses")==3);
    check(measurements.getInt("modelStarts")==1 && measurements.getInt("unresolvedModels")==0);
    // An unmatched start in the same turn cannot pair with an unrelated legacy result.
    String lost=SessionLog.span();
    requests.event("model","start",lost,"",0,0,0,0);
    requests.event("model","start",lost,"",0,0,0,0);
    requests.event("model","ok",id,"",200,0,0,17);
    JSONObject partialRequests=requests.query(new JSONObject("{metrics:true}"),null).getJSONObject("metrics");
    check(partialRequests.getInt("modelRequests")==5 && partialRequests.getInt("modelStarts")==2 &&
        partialRequests.getInt("unresolvedModels")==1 && partialRequests.getInt("errorEvents")==1 &&
        partialRequests.getLong("modelMsTotal")==4848);
    JSONObject onlyStarts=requests.query(new JSONObject("{metrics:true,status:start}"),null).getJSONObject("metrics");
    check(onlyStarts.getInt("modelRequests")==2 && onlyStarts.getInt("unresolvedModels")==2 &&
        onlyStarts.getInt("modelResponses")==0 && onlyStarts.getLong("modelMsTotal")==0);
    c.skill("sample").event("tool","ok",id,"skill_call",0,0,0,12);
    String skill=c.query(new JSONObject("{kind:tool}"),null).getJSONArray("rows").getJSONObject(0).getString("skill");
    check(!skill.isEmpty()&&!skill.equals("sample"));
    JSONObject filter=new JSONObject("{metrics:true}").put("skill",skill);
    check(c.query(filter,null).getInt("count")==1 && a.query(filter,null).getInt("count")==0);
    SessionLog attempts=new SessionLog("isolated","failed-chat","failed-turn").skill("sample");
    attempts.event("tool","error",SessionLog.span(),"skill_call",0,0,0,15);
    attempts.event("tool","ok",SessionLog.span(),"skill_call",0,0,0,13);
    JSONObject calls=attempts.query(filter,null).getJSONObject("metrics").getJSONArray("skills").getJSONObject(0);
    check(calls.getInt("toolsN")==2 && calls.getInt("toolsOk")==1 &&
        calls.getString("latestFailedSession").equals(SessionLog.id("failed-chat")) &&
        calls.getString("latestFailedTurn").equals(SessionLog.id("failed-turn")));
    for(int i=0;i<10;i++){
      SessionLog scope=new SessionLog("eval","session","task"+i);
      for(int j=0;j<2;j++)scope.event("assessment","end","",i<6?"verified":i<8?"failed":"pending",0,0,0,0);
    }
    JSONObject stats=new SessionLog("eval","session","").query(new JSONObject("{metrics:true}"),null)
        .getJSONObject("metrics").getJSONObject("evaluation");
    check(stats.getInt("sample")==10&&stats.getDouble("verifiedRate")==0.6&&stats.getDouble("coverage")==0.8);
    check(stats.getInt("verified")==6 && stats.getInt("failed")==2 && stats.getInt("pending")==2);
    System.out.println(stats);
    Main host=new Main();host.thread="original";host.task=new JSONObject().put("taskId","job");
    SessionLog original=SessionLog.of(host);
    original.event("model","error","example","SECRET_TEST_897",400,0,0,0);
    original.event("turn","error","","failed",0,0,0,0);
    host.thread="repair";host.task.put("taskId","other");
    SessionLog.of(host).event("turn","end","","completed",0,0,0,0);
    ByteArrayOutputStream all=new ByteArrayOutputStream();
    JSONObject summaryAll=original.exportAll(all);
    check(summaryAll.getInt("count")==3);
    check(summaryAll.getJSONObject("metrics").getInt("failedTurns")==1);
    check(summaryAll.getJSONObject("metrics").getInt("finishedTurns")==2);
    check(all.toString("UTF-8").contains("retained_summary")&&!all.toString("UTF-8").contains("SECRET_TEST_897"));
    SessionLog first=new SessionLog("latency","test","first");
    SessionLog partial=new SessionLog("latency","test","partial");
    partial.event("feedback","ok","","",0,0,0,0);
    for(SessionLog log:List.of(first,first,partial)){
      log.event("turn","start","","",0,0,0,0);
      log.event("feedback","ok","","",0,0,0,0);
    }
    JSONObject samples=first.query(new JSONObject("{metrics:true}"),null).getJSONObject("metrics");
    check(samples.getInt("firstPublicSamples")==1);
    // The same tool call ID can occur in different chats. Deduplicate only within one.
    host.task.put("taskId","job");
    for(SessionLog scope:List.of(original,original,SessionLog.of(host)))
      scope.skill("sample").event("tool","ok",id,"skill_call",0,0,0,1);
    JSONObject app=original.appMetrics().getJSONObject("metrics");
    check(app.getInt("toolResults")==2 && app.getJSONArray("skills").getJSONObject(0).getInt("toolsN")==2);
    // Reuse a span in two chats. Only one was cancelled, the other has no end.
    original.event("model","start",id,"",0,0,0,0);
    SessionLog.of(host).event("model","start",id,"",0,0,0,0);
    SessionLog.of(host).event("model","cancelled",id,"",0,0,0,19);
    JSONObject ui=original.appMetrics().getJSONObject("metrics");
    check(ui.getInt("modelStarts")==2 && ui.getInt("modelRequests")==3 &&
        ui.getInt("modelResponses")==1 && ui.getInt("cancelledModels")==1 &&
        ui.getInt("unresolvedModels")==1 && ui.getLong("modelMsTotal")==19);
    ByteArrayOutputStream exported=new ByteArrayOutputStream();
    original.exportAll(exported);
    String[] records=exported.toString("UTF-8").trim().split("\n");
    check(new JSONObject(records[records.length-1]).getJSONObject("metrics").toString().equals(ui.toString()));
    // A slow export must not lose its next segment when the live writer rolls.
    JSONObject overview=b.appMetrics().getJSONObject("metrics");
    int expected=overview.getInt("events");
    check(expected>20000 && overview.getBoolean("segmentsExpired"));
    long through=SessionLog.watermark();
    class SlowSink extends OutputStream {
      int lines; boolean footer;
      public void write(int ignored){throw new AssertionError();}
      public void write(byte[] line,int offset,int size) throws IOException {
        try{
          JSONObject event=new JSONObject(new String(line,offset,size,"UTF-8"));
          check(!footer);
          if("retained_summary".equals(event.optString("record"))){
            check(event.getInt("records")==lines);
            check(overview.toString().equals(event.getJSONObject("metrics").toString()));
            footer=true;
            return;
          }
          check(event.getLong("seq")<=through);
          if(++lines==1) {
            for(int j=0;j<5;j++){
              for(int k=0;k<1000;k++)b.event("tool","ok",id,"git",0,0,0,0);
              SessionLog.watermark();
            }
          }
        }catch(Exception e){throw new IOException(e);}
      }
    }
    SlowSink sink=new SlowSink();
    check(b.exportAll(sink).getInt("count")==expected && sink.lines==expected && sink.footer);
    System.out.println("Stable export during rotation: "+expected+" events");
    File[] files=new File(root,"diagnostics").listFiles();
    Arrays.sort(files);check(files.length==16);
    roomTrace();
    System.out.println("16 segments, 60000 background events, 46 filtered records, scoped pages, subtree, single and export OK");
  }

  private static void roomTrace()throws Exception{
    Main host=new Main();
    String source=SessionLog.span(),request=SessionLog.span(),job=SessionLog.span();
    JSONObject task=new JSONObject().put("roomOrigin",source).put("roomForeground",true)
        .put("taskId",job).put("roomOwner","synthetic-private").put("roomPersona","synthetic-private");
    SessionLog log=SessionLog.forTask(host,"room-only",task);
    SessionLog.roomSubmit(host,source,17,23);
    log.event("turn","start","","",0,0,0,0);
    log.roomDispatch(task);
    String[] phases={"snapshot","pool","prepare","lease","spawn","initialized","thread"};
    for(String phase:phases)log.event("dispatch","ok","","room_"+phase,0,0,0,7);
    for(String kind:new String[]{"text","choice","multiple","event","option","question","routed","visible","context"})
      log.skill("room").event("feedback","ok",source,"room_"+kind,0,0,0,0);
    log.event("model","start",request,"",0,1,100,0);
    SessionLog.RoomAttempt attempt=log.new RoomAttempt(request,System.nanoTime());
    attempt.sent(200,5,4,90);
    attempt.output("   ");
    attempt.output("synthetic-private");
    attempt.output("ignored");
    log.event("model","ok",request,"",200,4,0,10);
    JSONObject stats=log.query(new JSONObject("{metrics:true}"),null).getJSONObject("metrics");
    check(stats.getInt("firstPublicSamples")==0);
    log.event("feedback","ok",SessionLog.span(),"",0,0,0,0);
    log.event("turn","end","","",0,0,0,0);
    stats=log.query(new JSONObject("{metrics:true}"),null).getJSONObject("metrics");
    check(stats.getInt("firstPublicSamples")==1 && stats.getInt("modelResponses")==1);
    JSONArray rows=log.query(new JSONObject("{limit:32}"),null).getJSONArray("rows");
    String data=rows.toString();
    for(String raw:new String[]{source,request,job,"synthetic-private","ignored"})check(!data.contains(raw));
    int outputs=0,typed=0,stage=0;
    for(int i=0;i<rows.length();i++){
      JSONObject row=rows.getJSONObject(i);
      check(row.getString("turn").equals(SessionLog.id(job)));
      String code=row.getString("code");
      if(row.getString("kind").equals("dispatch")){
        check(code.equals("room_"+phases[stage++]) && row.getLong("ms")==7);
        continue;
      }
      if(!code.startsWith("room_"))continue;
      typed++;
      String span=row.getString("span");
      if(code.matches("room_(wire|schema|first)"))check(span.equals(SessionLog.id(request)));
      else check(span.equals(SessionLog.id(source)));
      if(code.equals("room_first")){outputs++;check(row.getInt("count")==17);}
    }
    check(outputs==1 && typed==13 && stage==phases.length);
    System.out.println("Room source / turn / transport joins, metadata only and independent first feedback OK");
  }
}
