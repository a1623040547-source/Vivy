package app.vivy.android;

import java.util.ConcurrentModificationException;
import org.json.*;

final class RoutineTest {
  interface Step { void run() throws Exception; }
  static void reject(Step step) throws Exception {
    try { step.run(); throw new AssertionError("Unexpected acceptance"); }
    catch (JSONException | IllegalArgumentException | ConcurrentModificationException | java.io.IOException expected) {}
  }
  static void check(boolean b){ if(!b) throw new AssertionError(); }
  static void pipeline() throws Exception {
    RoutineFiles files=new RoutineFiles("root","shared");
    String count="{\"description\":\"Count\",\"prompt\":\"Count lines\",\"android\":\"wc -l\"}";
    String[] live={count};
    files.add("lines.json",()->live[0]);
    files.add("echo.json",()->count.replace("wc -l","cat"));
    files.add("java.json",()->count.replace("android","java"));
    files.add("jni.json",()->count.replace("android","jni").replace("wc -l","arithmetic@1/multiply"));
    class Steps implements RoutineFiles.Runner {
      String mode="";
      int executed;
      JSONObject ref(String id)throws Exception{
        JSONObject row=files.inspect(new JSONObject().put("name",id));
        return new JSONObject().put("name",id).put("digest",row.getString("digest"));
      }
      public String refusal(RoutineFiles.Invocation call)throws Exception{
        if(mode.equals("revoked") && executed==1)throw new SecurityException();
        return mode.equals("approval") && call.jni!=null?"approval_required":null;
      }
      public JSONObject execute(RoutineFiles.Invocation call)throws Exception{
        files.requireCurrent(call);
        executed++;
        if(mode.equals("stale") && executed==1)live[0]=count.replace("wc -l","wc -c");
        if(mode.equals("timeout") && executed==2)return call.receipt(new JSONObject().put("status","timeout"));
        if(mode.equals("bad"))return new JSONObject().put("ok",true);
        String out=call.program()?"java:"+call.stdin:call.jni!=null?"jni:"+call.stdin:
            call.command().equals("cat") ? call.stdin : Long.toString(call.stdin.chars().filter(c->c=='\n').count());
        if(mode.equals("drain"))out=call.stdin.isEmpty()?"":call.stdin.substring(1);
        JSONObject receipt=call.receipt(new JSONObject().put("status","ok").put("output",out));
        if(call.program() || call.jni!=null){
          JSONObject data=receipt.getJSONObject("data");
          if(call.program())data.put("sourceDigest",call.sourceDigest);
          else data.put("provider",call.jni).put("installation","fixture");
          String tag=call.program()?"java-v1\n"+call.sourceDigest:"jni-v1\nfixture";
          receipt.put("proof",Gateway.hash((tag+"\n"+receipt.getString("proof")).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        return receipt;
      }
    }
    Steps steps=new Steps();
    String input="alpha\n复核\n";
    JSONObject args=steps.ref("echo").put("owner","current").put("input",new JSONObject().put("stdin",input));
    JSONObject single=files.run(args,"root",steps);
    check(single.getJSONObject("data").getString("output").equals(input));
    steps.executed=0;
    args.put("then",new JSONArray().put(steps.ref("lines")));
    JSONObject success=files.run(args,"root",steps);
    check(steps.executed==2 && success.getBoolean("verified") && success.getJSONObject("data").getString("output").equals("2"));
    check(!success.toString().contains("alpha") && success.getJSONObject("data").getJSONArray("steps").length()==2);
    check(!success.getString("proof").equals(single.getString("proof")));
    check(success.getString("proof").equals(files.run(args,"root",steps).getString("proof")));
    steps.executed=0;
    JSONObject guarded=steps.ref("lines").put("when","nonempty");
    args.put("then",new JSONArray().put(guarded));
    JSONObject continued=files.run(args,"root",steps);
    check(steps.executed==2 && continued.getJSONObject("data").getString("output").equals("2"));
    check(!continued.getJSONObject("data").has("skipped") && !continued.getString("proof").equals(success.getString("proof")));
    steps.executed=0;
    args.getJSONObject("input").put("stdin","");
    args.getJSONArray("then").put(steps.ref("java"));
    JSONObject stopped=files.run(args,"root",steps);
    JSONObject data=stopped.getJSONObject("data");
    check(steps.executed==1 && stopped.getBoolean("ok") && data.getString("output").isEmpty());
    check(data.getJSONArray("steps").length()==1 && data.getString("unmet").equals("nonempty"));
    JSONArray skipped=data.getJSONArray("skipped");
    check(skipped.length()==2 && !skipped.getJSONObject(0).has("proof") && skipped.getJSONObject(1).getString("name").equals("java"));
    args.getJSONArray("then").put(1,steps.ref("echo"));
    check(!files.run(args,"root",steps).getString("proof").equals(stopped.getString("proof")));
    steps.executed=0;
    guarded.put("when","empty");
    args.getJSONArray("then").getJSONObject(1).put("when","empty");
    data=files.run(args,"root",steps).getJSONObject("data");
    check(steps.executed==2 && data.getString("output").equals("0") && data.getJSONArray("skipped").length()==1);
    steps.executed=0;
    args.getJSONObject("input").put("stdin"," \n");
    check(files.run(args,"root",steps).getJSONObject("data").getString("output").equals(" \n") && steps.executed==1);
    steps.executed=0;
    steps.mode="approval";
    args.getJSONArray("then").put(1,steps.ref("jni"));
    check(files.run(args,"root",steps).getString("code").equals("approval_required") && steps.executed==0);
    steps.mode="";
    args.getJSONObject("input").put("stdin",input);
    for(Object bad:new Object[]{new JSONArray().put(steps.ref("lines").put("when",JSONObject.NULL)),
        new JSONArray().put(steps.ref("lines").put("when",true)),new JSONArray().put(steps.ref("lines").put("when","blank")),
        new JSONArray().put(steps.ref("lines").put("when","empty").put("owner","root")),new JSONArray(),true,new JSONArray().put(steps.ref("echo")).put(steps.ref("lines")).put(steps.ref("lines")),
        new JSONArray().put(steps.ref("lines").put("owner","root")),new JSONArray().put(steps.ref("lines").put("input","bad")),
        new JSONArray().put(steps.ref("lines").put("digest","0".repeat(64)))})
      reject(()->files.run(args.put("then",bad),"root",steps));
    check(steps.executed==0);
    args.put("then",new JSONArray().put(steps.ref("java")).put(steps.ref("jni")));
    steps.mode="approval";
    check(files.run(args,"root",steps).getString("code").equals("approval_required") && steps.executed==0);
    steps.mode="";
    check(files.run(args,"root",steps).getJSONObject("data").getString("output").equals("jni:java:"+input));
    class Journal extends Steps {
      String key;
      String[] slots=new String[8];
      int interrupt=-1;
      public JSONObject resume(String plan,int index)throws Exception{
        check(plan.matches("[0-9a-f]{64}"));
        if(key==null)key=plan;
        check(plan.equals(key));
        if("pending".equals(slots[index]))throw new java.io.IOException();
        if(slots[index]!=null)return new JSONObject(slots[index]);
        slots[index]="pending";
        return null;
      }
      public void checkpoint(String plan,int index,JSONObject reply)throws Exception{
        check(plan.equals(key) && "pending".equals(slots[index]));
        if(index==interrupt)throw new java.io.IOException();
        slots[index]=reply.toString();
        if(mode.equals("stop") && index==1)throw new java.io.IOException();
      }
    }
    JSONObject loop=steps.ref("echo").put("repeat",4).put("when","nonempty");
    JSONObject tail=steps.ref("lines").put("repeat",3);
    args.put("then",new JSONArray().put(loop).put(tail));
    Journal saved=new Journal();
    saved.mode="stop";
    check(files.run(args,"root",saved).getString("code").equals("partial") && saved.executed==2);
    saved.mode="revoked";
    saved.executed=1;
    try{files.run(args,"root",saved);throw new AssertionError();}
    catch(SecurityException denied){check(saved.executed==1);}
    saved.mode="";
    saved.executed=0;
    JSONObject recovered=files.run(args,"root",saved);
    JSONArray trace=recovered.getJSONObject("data").getJSONArray("steps");
    check(trace.length()==8 && saved.executed==6 && trace.getJSONObject(1).getBoolean("resumed") && !trace.getJSONObject(2).has("resumed"));
    check(files.run(args,"root",saved).getString("proof").equals(recovered.getString("proof")) && saved.executed==6);
    saved.slots[0]=new JSONObject(saved.slots[0]).put("proof","0".repeat(64)).toString();
    check(files.run(args,"root",saved).getString("code").equals("unconfirmed") && saved.executed==6);
    Journal unknown=new Journal();
    unknown.interrupt=1;
    for(int retry=0;retry<2;retry++){
      JSONObject lost=files.run(args,"root",unknown);
      check(lost.getString("code").equals("partial") && unknown.executed==2 && !lost.has("proof"));
    }
    args.getJSONObject("input").put("stdin","abc");
    Journal drain=new Journal();
    drain.mode="drain";
    data=files.run(args,"root",drain).getJSONObject("data");
    check(drain.executed==3 && data.getJSONArray("skipped").length()==5 && data.getString("output").isEmpty());
    check(!drain.key.equals(saved.key));
    args.getJSONObject("input").put("stdin",input);
    Journal once=new Journal();
    loop.put("repeat",1);
    check(files.run(args,"root",once).getBoolean("ok") && once.executed==5 && !once.key.equals(saved.key));
    for(Object invalid:new Object[]{0,5,1.5,"2",true,JSONObject.NULL,4294967297L}){
      Journal bad=new Journal();
      loop.put("repeat",invalid);
      reject(()->files.run(args,"root",bad));
      check(bad.key==null && bad.executed==0);
    }
    loop.put("repeat",4);
    tail.put("repeat",4);
    Journal excess=new Journal();
    reject(()->files.run(args,"root",excess));
    check(excess.key==null);
    System.out.println("PASS bounded repeats, guard per round, resume, pending refusal, invalid proofs and bounds");
    args.put("then",new JSONArray().put(steps.ref("lines").put("when","nonempty")).put(steps.ref("echo")));
    for(String mode:new String[]{"bad","revoked","timeout","stale"}){
      steps.executed=0;
      steps.mode=mode;
      JSONObject failed=files.run(args,"root",steps);
      check(!failed.getBoolean("ok") && !failed.has("proof") && !failed.has("verified"));
      check(steps.executed==(mode.equals("timeout")?2:1));
      if(!mode.equals("bad"))check(failed.getString("code").equals("partial") &&
          failed.getJSONObject("data").getInt("failedStep")==2);
    }
    System.out.println("PASS same-owner pipeline: exact empty/nonempty, skipped suffix, stdin, ordered proofs, preflight, stale/revoked/timeout and malformed receipt");
  }
  static void search() throws Exception {
    RoutineFiles files=new RoutineFiles("root","one"), other=new RoutineFiles("root","two");
    int[] reads={0};
    String[] bodies=new String[65];
    for(int i=0;i<bodies.length;i++){
      int k=i;
      bodies[i]=new JSONObject().put("description",i<48?"Other":"Café / 声音")
          .put("prompt","Secret phrase").put("android","cat").toString();
      String path="entry_"+(100+i)+".json";
      files.add(path,()->{ reads[0]++; return bodies[k]; });
      other.add(path,()->bodies[k]);
    }
    JSONObject q=new JSONObject().put("query","CAFÉ");
    JSONObject first=files.inspect(q);
    check(first.getJSONArray("routines").length()==0 && reads[0]==48);
    q.put("offset",first.getString("next"));
    reject(()->other.inspect(q));
    reject(()->files.inspect(new JSONObject(q.toString()).put("query","entry")));
    JSONObject second=files.inspect(q);
    check(second.getJSONArray("routines").length()==12 && reads[0]==60);
    check(!second.toString().contains("Secret") && !second.toString().contains("cat"));
    JSONObject hit=second.getJSONArray("routines").getJSONObject(0);
    check("entry_148".equals(hit.getString("name")));
    JSONObject last=files.inspect(q.put("offset",second.getString("next")));
    check(!last.has("next") && last.getJSONArray("routines").length()==5 && reads[0]==65);
    check("entry_164".equals(last.getJSONArray("routines").getJSONObject(4).getString("name")));
    check(files.inspect(hit).has("prompt"));
    bodies[48]=bodies[0];
    reject(()->files.inspect(hit));
    files.add("aaa.json",()->bodies[0]);
    reject(()->files.inspect(q));
    check(files.inspect(new JSONObject().put("query","ENTRY_100")).getJSONArray("routines").length()==1);
    check(files.inspect(new JSONObject().put("query","Secret")).getJSONArray("routines").length()==0);
    reject(()->files.inspect(new JSONObject().put("query"," ")));
    reject(()->files.inspect(new JSONObject().put("query","text").put("name","aaa")));
    System.out.println("PASS scoped search: bounded reads, empty continuation, Unicode, private body, stale cursor and revision");
  }

  public static void main(String[] ignored)throws Exception {
    search();
    {
      JSONObject doc=new JSONObject().put("description","Example").put("prompt","Private body");
      JSONObject edit=new JSONObject().put("name","sample").put("document",doc);
      RoutineFiles media=new RoutineFiles("root","demo");
      media.add("sample.json",()->RoutineFiles.candidate(edit));
      for(String kind:new String[]{"image","audio","video","3d"}){
        doc.put("output",kind);
        JSONObject row=media.inspect(new JSONObject()).getJSONArray("routines").getJSONObject(0);
        check(kind.equals(row.getString("output")) && !row.has("prompt"));
        JSONObject match=media.inspect(new JSONObject().put("query",kind.toUpperCase(java.util.Locale.ROOT)));
        JSONArray hits=match.getJSONArray("routines");
        check(hits.length()==1 && !match.toString().contains("Private body"));
        check(media.inspect(hits.getJSONObject(0)).getString("output").equals(kind));
        String other=kind.equals("video")?"audio":"video";
        check(media.inspect(new JSONObject().put("query",other)).getJSONArray("routines").length()==0);
      }
      doc.put("output","unknown");
      reject(()->RoutineFiles.candidate(edit));
    }
    pipeline();
    JSONObject source=new JSONObject().put("description","Count lines").put("prompt","Review input").put("android","wc -l");
    JSONObject request=new JSONObject().put("name","count").put("document",source);
    String raw=RoutineFiles.candidate(request);
    RoutineFiles root=new RoutineFiles("root","s"), app=new RoutineFiles("/local/demo.app","s");
    root.add("count.json",()->raw);
    app.add("count.json",()->raw);
    root.add("SKILL.md",()->{throw new AssertionError();});
    root.add("../escape.json",()->{throw new AssertionError();});
    JSONObject page=root.inspect(new JSONObject());
    check(page.getJSONArray("routines").length()==1 && !page.toString().contains("wc -l"));
    String digest=root.inspect(request).getString("digest");
    JSONObject response=new JSONObject().put("digest",digest).put("output","2\n").put("status","ok");
    String proof=RoutineFiles.receipt("run_routine",response,"a\nb\n").getString("proof");
    check(proof.equals(RoutineFiles.receipt("run_routine",response.put("output","3"),"a\nb\n").getString("proof")));
    check(!proof.equals(RoutineFiles.receipt("run_routine",response,"a\nc\n").getString("proof")));
    check(!proof.equals(RoutineFiles.receipt("run_routine",response.put("digest",app.inspect(request).getString("digest")),"a\nb\n").getString("proof")));
    for (String status : new String[]{"timeout","quota","exit_2"}) {
      JSONObject failed=RoutineFiles.receipt("run_routine",response.put("status",status),"");
      check(!failed.getBoolean("ok") && !failed.has("proof") && !failed.has("verified"));
      check(failed.getString("code").equals(status.equals("quota")?"too_large":status.equals("timeout")?"timeout":"check_failed"));
    }
    JSONObject run=new JSONObject().put("owner","current").put("name","count").put("digest",digest);
    check(root.prepare(run,"root").stdin.isEmpty());
    reject(()->root.prepare(run,"/local/demo.app"));
    reject(()->app.prepare(run,"/local/demo.app"));
    run.put("owner","root").put("input",new JSONObject().put("stdin","a\nb\n"));
    RoutineFiles.Invocation call=root.prepare(run,"/local/demo.app");
    for(Object bad : new Object[]{JSONObject.NULL,"raw",new JSONObject(),
        new JSONObject().put("stdin",true),new JSONObject().put("stdin","").put("path","bad"),
        new JSONObject().put("stdin","x".repeat(96001)),new JSONObject().put("stdin","\ud800")})
      reject(()->root.prepare(run.put("input",bad),"root"));
    run.put("input",new JSONObject().put("stdin","x".repeat(96000)));
    check(root.prepare(run,"root").stdin.length()==96000);
    for(String field:new String[]{"owner","name","digest"}) {
      Object original=run.remove(field);
      reject(()->root.prepare(run,"root"));
      reject(()->root.prepare(run.put(field,123),"root"));
      run.put(field,original);
    }
    reject(()->root.prepare(run.put("digest","new"),"root"));
    reject(()->root.prepare(run.put("digest","f".repeat(64)),"root"));
    check(call.command().equals("wc -l") && call.stdin.equals("a\nb\n"));
    JSONObject bound=call.receipt(new JSONObject().put("status","ok").put("output","2").put("digest","bad"));
    check(bound.getString("revision").equals(digest) && bound.getString("proof").equals(proof));
    check(!call.receipt(new JSONObject().put("status","timeout")).has("proof"));
    RoutineFiles prompt=new RoutineFiles("root","s");
    prompt.add("note.json",()->"{\"description\":\"note\",\"prompt\":\"read\"}");
    JSONObject note=prompt.inspect(new JSONObject().put("name","note"));
    reject(()->prompt.prepare(note,"root").command());
    String code="public class Program { public static String run(String s){ return s; } }";
    JSONObject src=new JSONObject().put("description","Echo").put("prompt","Echo input").put("java",code);
    JSONObject save=new JSONObject().put("name","echo").put("document",src);
    String manifest=RoutineFiles.candidate(save);
    RoutineFiles programs=new RoutineFiles("root","scope");
    programs.add("echo.json",()->manifest);
    JSONObject info=programs.inspect(new JSONObject().put("name","echo"));
    check(info.getString("sourceDigest").equals(Gateway.hash(code.getBytes("UTF-8"))));
    check(programs.inspect(new JSONObject()).getJSONArray("routines").getJSONObject(0).getBoolean("program"));
    RoutineFiles.Invocation program=programs.prepare(info,"root");
    check(program.program() && code.equals(program.javaSource));
    programs.requireCurrent(program);
    reject(program::command);
    RoutineFiles history=new RoutineFiles("root","scope");
    history.addBackup("echo.json",()->manifest);
    check(history.inspect(info).getBoolean("recoveryOnly"));
    reject(()->history.prepare(info,"root"));
    reject(()->history.requireCurrent(program));
    RoutineFiles other=new RoutineFiles("root","other");
    other.add("echo.json",()->manifest);
    reject(()->other.requireCurrent(program));
    RoutineFiles edit=new RoutineFiles("root","scope");
    edit.add("echo.json",()->manifest.replace("return s;", "return s+s;"));
    reject(()->edit.requireCurrent(program));
    reject(()->edit.prepare(info,"root"));
    src.put("jni","arith_test@1/multiply");
    reject(()->RoutineFiles.candidate(save));
    src.remove("jni");
    RoutineFiles device=new RoutineFiles("root","scope");
    JSONObject entry=new JSONObject().put("description","Scale").put("prompt","Run").put("jni","arith_test@1/multiply");
    device.add("scale.json",entry::toString);
    JSONObject ref=device.inspect(new JSONObject().put("name","scale"));
    for (String body : new String[]{raw, manifest, entry.toString(),
        new JSONObject().put("description","Note").put("prompt","Read").toString()}) {
      RoutineFiles live=new RoutineFiles("root","s"), backup=new RoutineFiles("root","s");
      live.add("example.json",()->body);
      backup.addBackup("example.json",()->body);
      JSONObject current=live.inspect(new JSONObject().put("name","example"));
      check(!current.has("recoveryOnly"));
      reject(()->backup.prepare(current,"root"));
      check(backup.inspect(current).getBoolean("recoveryOnly"));
      check(backup.inspect(new JSONObject()).getJSONArray("routines").getJSONObject(0).getBoolean("recoveryOnly"));
      backup.expect("example",current.getString("digest"));
      reject(()->backup.expect("example","new"));
    }
    RoutineFiles.Invocation nativeCall=device.prepare(ref,"root");
    check("arith_test@1/multiply".equals(nativeCall.jni) && !nativeCall.program());
    reject(nativeCall::command);
    device.requireCurrent(nativeCall);
    entry.put("jni","arith_test@2/multiply");
    reject(()->device.requireCurrent(nativeCall));
    for(String bad:new String[]{"../file","arith_test@0/f","arith_test@1/../f","/data/lib.so","file:///tmp"}){
      entry.put("jni",bad);
      reject(()->device.inspect(new JSONObject().put("name","scale")));
    }
    src.put("android","cat");
    reject(()->RoutineFiles.candidate(save));
    src.remove("android");
    src.put("java","\ud800");
    reject(()->RoutineFiles.candidate(save));
    root.expect("count",digest);
    reject(()->root.expect("count","new"));
    reject(()->app.inspect(request.put("digest",digest)));
    reject(()->root.add("count.json",()->raw));
    reject(()->root.inspect(new JSONObject().put("name","../count")));
    RoutineFiles changed=new RoutineFiles("root","s");
    changed.add("count.json",()->raw+" ");
    reject(()->changed.inspect(request));
    RoutineFiles replaced=new RoutineFiles("root","other");
    replaced.add("count.json",()->raw);
    reject(()->replaced.inspect(request));
    run.put("digest",digest);
    reject(()->replaced.prepare(run,"root"));
    reject(()->changed.prepare(run,"root"));
    reject(()->RoutineFiles.candidate(request.put("document",source.put("android","a\nb"))));
    source.remove("android");
    check(!RoutineFiles.candidate(request).contains("android"));
    reject(()->RoutineFiles.candidate(request.put("document",source.put("description","x".repeat(181)))));
    root.add("invalid.json",()->"[]");
    check(root.inspect(new JSONObject()).getJSONArray("routines").getJSONObject(1).getBoolean("invalid"));
    reject(()->root.inspect(new JSONObject().put("name","invalid")));
    for(int i=0;i<12;i++)root.add("row"+i+".json",()->raw);
    check(root.inspect(new JSONObject()).getInt("next")==12);
    check(root.inspect(new JSONObject().put("offset","12")).getJSONArray("routines").length()==2);
    System.out.println("PASS routine owner and tree pins, invalid and duplicate files, bounded discovery, stale scripts");
  }
}
