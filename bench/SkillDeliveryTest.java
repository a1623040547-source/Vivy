package app.vivy.android;
import org.json.*;

public class SkillDeliveryTest {
  static void check(boolean valid) { if(!valid)throw new AssertionError(); }
  static JSONObject copy(JSONObject row)throws Exception{return new JSONObject(row.toString());}
  static JSONObject bindings=new JSONObject().put("skill_creator","pin");
  static String op="skill.skill_creator.run_routine."+"a".repeat(32);
  static JSONObject arguments=new JSONObject().put("namespace","skill_creator").put("action","run_routine")
      .put("args",new JSONObject().put("owner","root").put("name","private_target"));
  static JSONObject make(String scope)throws Exception {
    JSONObject call=new JSONObject().put("namespace","skill_creator").put("action","run_routine")
        .put("binding","pin").put("operation",op).put("effectEpoch",3).put("callId","id"+scope)
        .put("taskId","job"+scope).put("thread",scope);
    return new JSONObject().put("thread",scope).put("taskId","job"+scope).put("status","Running")
        .put("inFlightOp",op).put("skillCall",call).put("checkpoint",new JSONObject().put("turn",new JSONObject()));
  }
  public static void main(String[] argv)throws Exception {
    JSONObject spec=new JSONObject(argv[0]), response=new JSONObject().put("ok",true).put("verified",true)
        .put("proof","a".repeat(64)).put("status","executed").put("revision","b".repeat(64)).put("data","private_result");
    JSONObject a=make("A"), b=make("B"), call=a.getJSONObject("skillCall");
    for(String code:new String[]{"partial","uncertain","unconfirmed"})
      check("uncertain".equals(SkillDelivery.phase(spec,copy(response).put("code",code))));
    check("uncertain".equals(SkillDelivery.phase(spec,copy(response).put("proof",""))));
    check("uncertain".equals(SkillDelivery.phase(spec,copy(response).put("verified",false))));
    check("cancelled".equals(SkillDelivery.phase(spec,copy(response).put("code","cancelled"))));
    check("failed".equals(SkillDelivery.phase(spec,copy(response).put("ok",false))));
    String hash=SkillDelivery.digest(arguments);
    check(!SkillDelivery.stage(a,call,spec,copy(response).put("verified",false),"key","proof","span",hash,3));
    check(!SkillDelivery.stage(a,call,spec,copy(response).put("code","unconfirmed"),"key","proof","span",hash,3));
    check(!SkillDelivery.stage(b,call,spec,response,"key","proof","span",hash,3));
    check(a.has("inFlightOp") && b.has("inFlightOp"));
    check(SkillDelivery.stage(a,call,spec,response,"key","proof","span",hash,3));
    call.put("ended",true).put("phase","completed");
    check(!SkillDelivery.stage(a,call,spec,response,"key","proof","span",hash,3));
    check(!a.has("inFlightOp") && !a.toString().contains("private_"));
    JSONObject marker=copy(call.getJSONObject("outbox"));
    check(SkillDelivery.matches(copy(a),marker,"key","A",3,bindings));
    System.out.println(a);
    call.remove("outbox");
    JSONObject receipts=a.getJSONObject("checkpoint").getJSONObject("turn").getJSONObject("skillReceipts");
    receipts.put(op,new JSONObject(argv[1]));
    check(SkillDelivery.matches(copy(a),marker,"key","A",3,bindings));
    check(!SkillDelivery.matches(a,marker,"key","B",3,bindings));
    check(!SkillDelivery.matches(a,marker,"key","A",4,bindings));
    check(!SkillDelivery.matches(a,marker,"key","A",3,copy(bindings).put("skill_creator","changed")));
    check(!SkillDelivery.matches(copy(a).put("userStopped",true),marker,"key","A",3,bindings));
    check(!SkillDelivery.matches(a,marker,"foreign","A",3,bindings));
    check(!SkillDelivery.matches(a,copy(marker).put("id","previous"),"key","A",3,bindings));
    receipts.getJSONObject(op).put("proof","c".repeat(64));
    check(!SkillDelivery.matches(a,marker,"key","A",3,bindings));
    JSONObject input=new JSONObject().put("type","function_call").put("call_id","span")
        .put("name","skill_call").put("arguments",arguments.toString());
    JSONArray rows=new JSONArray().put(input);
    check(!SkillDelivery.restore(rows,marker,"stale"));
    check(SkillDelivery.restore(rows,marker,"proof"));
    check(SkillDelivery.restore(rows,marker,"proof") && rows.length()==2);
    rows.getJSONObject(1).put("output","aborted");
    check(SkillDelivery.restore(rows,marker,"proof"));
    JSONObject full=new JSONObject(argv[1]).put("tool","skill").put("data",new JSONObject().put("output","ok"));
    rows.getJSONObject(1).put("output",full.toString());
    check(SkillDelivery.restore(rows,marker,"proof") && rows.getJSONObject(1).getString("output").equals(full.toString()));
    rows.getJSONObject(1).put("output",full.put("proof","d".repeat(64)).toString());
    check(!SkillDelivery.restore(rows,marker,"proof"));
    rows.getJSONObject(1).put("output","different");
    check(!SkillDelivery.restore(rows,marker,"proof"));
    application();
    arguments.getJSONObject("args").put("name","other");
    check(!SkillDelivery.restore(new JSONArray().put(input.put("arguments",arguments.toString())),marker,"proof"));
  }

  static void application() throws Exception {
    JSONObject record=new JSONObject().put("source","local").put("version","1.0.2")
        .put("digest","a".repeat(64)).put("enabled",true);
    JSONObject shelf=new JSONObject().put("sample",record);
    for(String action:new String[]{"create","update","remove"}) {
      JSONObject args=new JSONObject().put("id","sample").put("action",action).put("revision","c".repeat(64))
          .put("html","private_input");
      JSONObject result=action.equals("remove") ? new JSONObject().put("removed","sample")
          : new JSONObject().put("id","sample").put("registered",true).put("enabled",true)
            .put("revision",record.getString("digest")).put("version","1.0.2").put("name","private_name");
      JSONObject state=action.equals("remove")?new JSONObject():shelf;
      JSONObject marker=SkillDelivery.application(args,result,"key","context","span",2);
      check(marker!=null && !marker.toString().contains("private_"));
      check(SkillDelivery.currentApplication(marker,"key",2,state,"local"));
      check(!SkillDelivery.currentApplication(marker,"foreign",2,state,"local"));
      check(!SkillDelivery.currentApplication(marker,"key",3,state,"local"));
      check(!SkillDelivery.currentApplication(marker,"key",2,action.equals("remove")?shelf:new JSONObject(),"local"));
      if(!action.equals("remove")) {
        check(!SkillDelivery.currentApplication(marker,"key",2,shelf,"external"));
        JSONObject newer=copy(shelf);
        newer.getJSONObject("sample").put("digest","d".repeat(64));
        check(!SkillDelivery.currentApplication(marker,"key",2,newer,"local"));
      }
      JSONObject input=new JSONObject().put("type","function_call").put("call_id","span")
          .put("name","vivy_application").put("arguments",args.toString());
      JSONArray rows=new JSONArray().put(input);
      check(SkillDelivery.restore(rows,marker,"context"));
      rows.getJSONObject(1).put("output",result.toString());
      check(SkillDelivery.restore(rows,marker,"context") && rows.length()==2);
      rows.getJSONObject(1).put("output",copy(result).put("ok",false).toString());
      check(!SkillDelivery.restore(rows,marker,"context"));
      check(SkillDelivery.application(args,copy(result).put("ok",false),"key","context","span",2)==null);
      rows.getJSONObject(1).put("output","aborted");
      rows.put(copy(input).put("call_id","later"));
      check(!SkillDelivery.restore(rows,marker,"context"));
      check(SkillDelivery.restore(rows,marker,"context",true) && rows.length()==3);
      rows.remove(2);
      input.put("arguments",copy(args).put("id","other").toString());
      check(!SkillDelivery.restore(rows,marker,"context"));
      check(SkillDelivery.application(args,result.put("error","unknown"),"key","context","span",2)==null);
    }
  }
}
