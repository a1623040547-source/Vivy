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
  public static void main(String[] ignored)throws Exception {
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
