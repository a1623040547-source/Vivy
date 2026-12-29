package app.vivy.android;

import java.util.UUID;
import org.json.*;

public class InteractionCheckTest {
  static String id(){return UUID.randomUUID().toString();}
  static void test(JSONObject input,String expected)throws Exception{
    String before=input.toString();
    JSONObject data=InteractionCheck.inspect(input);
    String got=data.optBoolean("valid") ? data.getString("presentation")+"/"+data.getString("receipt") : "invalid";
    if(!expected.equals(got) || !before.equals(input.toString()) || data.toString().contains("private"))
      throw new AssertionError(data.toString());
  }
  public static void main(String[] args)throws Exception{
    String origin=id(),question=id(),selection=id(),none=id(),a=id(),b=id();
    JSONObject card=new JSONObject().put("type","choice").put("id",question)
        .put("fields",new JSONArray("[private,one,two]")).put("optionIds",new JSONArray().put(none).put(a).put(b));
    JSONObject source=new JSONObject().put("uid",origin).put("interaction",card);
    JSONObject input=new JSONObject().put("version","1").put("source",source);
    NativeTools tools=new NativeTools(true,false,false,new JSONArray("[{skill:interaction_design,action:check}]"));
    JSONObject dispatched=tools.action("skill_call",new JSONObject().put("namespace","interaction_design")
        .put("action","check").put("args",new JSONObject(input.toString())));
    if(!"skill".equals(dispatched.getString("op")))throw new AssertionError();
    test(dispatched,"inline/absent");
    test(input.put("version",2),"invalid");
    input.put("version",1);
    JSONObject answer=new JSONObject().put("uid",selection).put("sourceUid",origin).put("responseTo",question)
        .put("responseType","choice").put("options",new JSONArray().put(a));
    test(input.put("receipt",answer),"invalid");
    card.put("answeredBy",selection);
    test(input,"inline/matched");
    for(String field:new String[]{"sourceUid","responseTo","responseType","uid"}){
      String old=answer.getString(field);test(input.put("receipt",answer.put(field,id())),"invalid");answer.put(field,old);
    }
    answer.put("options",new JSONArray().put(a).put(b));test(input,"invalid");
    card.put("type","multiple");answer.put("responseType","multiple");test(input,"inline/matched");
    for(String extra:new String[]{none,a,id()}) {
      answer.put("options",new JSONArray().put(a).put(extra));test(input,"invalid");
    }
    answer.put("options",new JSONArray().put(none));test(input,"inline/matched");
    card.getJSONArray("fields").put(0,"x".repeat(240)).put(1,"b".repeat(20));
    test(input,"detail/matched");
    input.remove("receipt");card.remove("answeredBy");
    card.put("type","flip").getJSONArray("fields").remove(2);card.getJSONArray("optionIds").remove(2);
    test(input,"inline/absent");
    card.put("type","detail");test(input,"invalid");
    card.getJSONArray("fields").put(0,"title");test(input,"detail/absent");
    card.put("type","checklist");test(input,"inline/absent");
    card.put("type","external");test(input,"invalid");
    String token=id(),ref="sent:"+origin+"/2",sha="3".repeat(64);
    JSONObject pair=new JSONObject().put("id","pair").put("revision","2").put("prompt","private");
    JSONObject decision=new JSONObject().put("interaction","pair").put("revision","2").put("selected","a");
    JSONArray images=new JSONArray();
    for(String key:new String[]{"a","b"}){
      boolean sent=key.equals("a");
      JSONObject opt=new JSONObject().put("id",key).put("label",key).put("reference",sent?ref:"render:"+token)
          .put("version",sent?sha:token);
      pair.put(key,opt);
      images.put(new JSONObject().put("id",key).put("ref",opt.getString("reference")).put("version",opt.getString("version")));
    }
    input.put("source",pair).put("receipt",decision.put("images",images));
    test(input,"detail/matched");
    JSONObject frozen=RoomComparison.freeze(pair);
    JSONObject tap=RoomComparison.answer("room",origin,frozen,"a");
    JSONObject retry=RoomComparison.answer("room",origin,RoomComparison.freeze(new JSONObject(pair.toString())),"b");
    JSONObject neither=RoomComparison.answer("room",origin,frozen,null);
    String submission=tap.getString("submissionUid");
    if(!submission.equals(retry.getString("submissionUid")) || !submission.equals(neither.getString("submissionUid"))
        || submission.equals(RoomComparison.answer("room",id(),frozen,"a").getString("submissionUid"))
        || submission.equals(RoomComparison.answer("other",origin,frozen,"a").getString("submissionUid"))
        || RoomComparison.answer("room",origin,frozen,"other")!=null)throw new AssertionError();
    test(input.put("receipt",tap),"detail/matched");
    test(input.put("receipt",neither),"detail/withdrawal_intent");
    try {
      RoomComparison.freeze(new JSONObject(pair.toString()).put("thread","foreign"));
      throw new AssertionError();
    }catch(IllegalArgumentException expected){}
    input.put("receipt",decision);
    decision.put("selected","z");test(input,"invalid");
    decision.put("selected",JSONObject.NULL);test(input,"detail/withdrawal_intent");
    decision.remove("selected");test(input,"invalid");
    decision.put("selected","a").put("revision","1");test(input,"invalid");
    decision.put("revision","2").put("images",new JSONArray().put(images.get(1)).put(images.get(0)));test(input,"invalid");
    decision.put("images",images);
    images.getJSONObject(0).put("version","4".repeat(64));test(input,"invalid");
    images.getJSONObject(0).put("version",sha).put("ref","file:///private");
    pair.getJSONObject("a").put("reference","file:///private");test(input,"invalid");
    System.out.println("Interaction checks passed: source, receipt, presentation, versioned media and invalid paths");
  }
}
