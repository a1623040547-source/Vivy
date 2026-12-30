package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

public final class VerificationRunsTest {
  static void check(boolean yes) { if(!yes)throw new AssertionError(); }
  interface Attempt { void run() throws Exception; }
  static void reject(Attempt attempt) throws Exception {
    try{attempt.run();throw new AssertionError();}catch(IOException|IllegalArgumentException|JSONException expected){}
  }
  static void evidence(String input,String output,boolean action,boolean assertions) throws Exception {
    PreviewCase test=new PreviewCase(new JSONObject(input),new JSONObject(),false);
    JSONObject receipt=new JSONObject(output);
    boolean original=receipt.getBoolean("ok");
    test.assess(receipt);
    JSONObject data=receipt.getJSONObject("data");
    check(receipt.getBoolean("ok")==original);
    check(data.getBoolean("actionAccepted")==action && data.getBoolean("assertionsPassed")==assertions);
    check(!data.getBoolean("effectVerified"));
  }
  public static void main(String[] args) throws Exception {
    String tap="{component:'demo.Copy',steps:[{action:tap,tag:copy}]}";
    String observed="{component:'demo.Copy',steps:[{action:tap,tag:copy},{action:expect,label:Copied}]}";
    String steps="[{action:tap,accepted:true},{action:expect,accepted:true}]";
    evidence("{component:'demo.Copy'}","{ok:true,data:{}}",false,false);
    evidence(tap,"{ok:true,data:{steps:[{action:tap,accepted:true}],nodes:[{label:Copied}]}}",true,false);
    evidence(observed,"{ok:true,data:{steps:"+steps+",effectVerified:true}}",true,true);
    evidence(observed,"{ok:true,data:{steps:"+steps+",settle_timeout:true}}",true,false);
    evidence(observed,"{ok:false,data:{steps:[{action:tap,accepted:true},{action:expect,accepted:false}]}}",true,false);
    evidence(tap,"{ok:false,data:{stale:true}}",false,false);
    String trace="{component:'demo.Copy',steps:[{action:tap,tag:copy,timeline:{tag:feedback}}]}";
    evidence(trace,"{ok:true,data:{steps:[{action:tap,accepted:true}],timeline:{verdict:pass}}}",true,true);
    evidence(trace,"{ok:false,data:{steps:[{action:tap,accepted:true}],timeline:{verdict:inconclusive}}}",true,false);
    evidence("{function:'demo.Check'}","{ok:true,data:{passed:true}}",false,true);
    evidence("{function:'demo.Check'}","{ok:false,data:{passed:false}}",false,false);
    File cache=new File(args[0]);
    JSONObject q=new JSONObject("{component:'demo.Send',scenario:'send',files:['Send.kt']}");
    String path="files/verification/send.json";
    String raw="{schema:1,component:'demo.Send',data:{draft:'private-text'},steps:[{action:'tap',tag:'send'}],baseline:{visible:[{tag:'stop'}]}}";
    JSONObject snapshot=new JSONObject().put(path,raw);
    PreviewCase scenario=new PreviewCase(q,snapshot,false);
    check(scenario.request.getJSONArray("steps").getJSONObject(1).getString("action").equals("expect"));
    check(scenario.request.getJSONObject("data").has("draft")&&!q.has("data"));
    reject(()->new PreviewCase(q,snapshot,true));
    reject(()->new PreviewCase(new JSONObject(q.toString()).put("scenario","../send"),snapshot,false));
    reject(()->new PreviewCase(q,new JSONObject().put(path,raw.replace("demo.Send","other.Run")),false));
    reject(()->new PreviewCase(q,new JSONObject().put(path,raw.replace("schema:1","schema:1,observe:true")),false));
    reject(()->new PreviewCase(new JSONObject(q.toString()).put("data",new JSONObject()),snapshot,false));
    JSONObject render=new JSONObject("{ok:true,data:{nodes:[{label:'private-text'}],steps:[{action:tap,accepted:true},{action:expect,accepted:true}]}}");
    scenario.assess(render);
    check(render.getJSONObject("data").getJSONObject("baseline").getBoolean("passed"));
    check(render.getJSONObject("data").getBoolean("assertionsPassed"));
    check(!render.getJSONObject("data").getBoolean("effectVerified"));
    JSONObject missing=new JSONObject("{ok:true,data:{steps:[{action:tap,accepted:true}]}}");
    scenario.assess(missing);
    check(!missing.getBoolean("ok"));
    JSONObject logic=new JSONObject("{function:'demo.Retry',scenario:'retry'}");
    PreviewCase test=new PreviewCase(logic,new JSONObject().put("application/verification/retry.json",
        "{schema:1,function:'demo.Retry',data:{_verification:{sample:true}},baseline:{passed:true,maxWallMs:20}}"),true);
    for(int wall:new int[]{-1,20,21}) {
      JSONObject answer=new JSONObject("{ok:true,data:{passed:true}}");
      if(wall>=0)answer.getJSONObject("data").put("sample",new JSONObject().put("wallMs",wall));
      test.assess(answer);
      check(answer.getBoolean("ok")== (wall==20));
      check(answer.getJSONObject("data").getBoolean("assertionsPassed")== (wall==20));
    }
    JSONObject target=new JSONObject("{id:'local',path:'/local/demo',revision:'r1'}");
    String id=UUID.randomUUID().toString(),sha=VerificationRuns.source(snapshot);
    JSONObject env=new JSONObject("{scenario:send,api:35,secret:'private-text'}");
    render.getJSONObject("data").put("timeline",new JSONObject("{tag:'private-text',count:11,peakJumpDp:4.5,sampleCpuUs:13,verdict:'pass'}"));
    JSONObject brief=VerificationRuns.record(cache,target,"chat-a","task-a",id,"render",env,sha,render,8);
    check(brief.getString("result").equals("asserted"));
    reject(()->VerificationRuns.record(cache,target,"chat-b","task-b",id,"render",env,sha,render,8));
    reject(()->VerificationRuns.read(cache,target,"../run",0));
    reject(()->VerificationRuns.read(cache,new JSONObject(target.toString()).put("unavailable",true),id,0));
    check(VerificationRuns.read(cache,new JSONObject(target.toString()).put("path","/shared/demo"),id,0)==null);
    File png=new File(cache,"ui-preview/"+id+"/frame.png");
    check(png.getParentFile().mkdirs()&&png.createNewFile());
    target.put("revision","r2");
    JSONObject detail=VerificationRuns.read(cache,target,id,0);
    check(!detail.getBoolean("sameRevision") && detail.getString("sourceSha256").equals(sha));
    check(detail.getJSONObject("motion").getInt("count")==11 && detail.getJSONObject("motion").getDouble("peakJumpDp")==4.5);
    check(detail.getJSONObject("motion").getInt("sampleCpuUs")==13);
    check(detail.getJSONArray("artifacts").getJSONObject(0).getString("sha256").equals(VerificationRuns.hash("")));
    check(!detail.toString().contains("private-text")&&!detail.toString().contains("chat-a"));
    check(png.delete() && VerificationRuns.read(cache,target,id,0).getJSONArray("artifacts").length()==0);
    check(new File(cache,"verification-runs/"+id).setLastModified(1000));
    check(VerificationRuns.read(cache,target,id,0)==null);
    for(int i=0;i<66;i++)VerificationRuns.record(cache,target,"chat-b","task-b",UUID.randomUUID().toString(),
        "render",env,sha,new JSONObject("{ok:true,data:{}}"),12);
    check(new File(cache,"verification-runs").list().length==64);
    JSONObject recent=VerificationRuns.read(cache,target,"",0);
    check(recent.getInt("next")==5 && recent.getJSONArray("runs").getJSONObject(0).getString("result").equals("rendered"));
    check(VerificationRuns.read(cache,target,"",60).getJSONArray("runs").length()==4);
    System.out.println("Verification cases, limits, session redaction, scope and eviction passed");
  }
}
