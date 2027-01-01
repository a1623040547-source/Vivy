package app.vivy.android;
import org.json.*;
public class RejectionTest {
 public static void main(String[] args)throws Exception {
  for (int status : new int[]{400,422}) {
    ModelFailure unavailable = ModelFailure.planService(status,
        "{error:{code:subscription_sharing_usage_unavailable}}",null);
    assert !new ModelFailure.Retry().scheduleRoom(unavailable,0,true);
  }
  for(boolean paired:new boolean[]{true,false}){
    JSONArray input=new JSONArray().put(new JSONObject().put("role","user").put("content","Read sample.txt"));
    if(paired)input.put(new JSONObject().put("type","reasoning").put("id","rs_sample"));
    input.put(new JSONObject().put("type","web_search_call").put("id","ws_sample"));
    JSONObject original=new JSONObject().put("input",input).put("model","gpt-5");
    String checkpoint=original.toString();
    JSONObject view=new JSONObject(checkpoint);
    PlanTransport.prepare(view);
    assert checkpoint.equals(original.toString()) && view.getJSONArray("input").length()==input.length();
    for(String msg:new String[]{"Invalid input","Item ws_sample of type web_search_call was provided without its required reasoning item rs_sample.","Unsupported reasoning effort","context length exceeded"}){
      String error=new JSONObject().put("error",new JSONObject().put("type","invalid_request_error").put("message",msg).put("param","input[1]")).toString();
      ModelFailure f=ModelFailure.planService(400,error,null);
      JSONObject summary=PlanTransport.diagnostic(view,error);
      assert !summary.toString().contains("sample");
      if(msg.contains("without"))assert summary.getString("messageClass").equals("reasoning history mismatch");
      if(msg.contains("effort"))assert summary.getString("messageClass").equals("reasoning option rejected");
      if(msg.contains("context"))assert f.code.equals("context_limit");
      assert !f.reconnectable() && !new ModelFailure.Retry().scheduleRoom(f,0,true);
      System.out.println("paired="+paired+" "+f.code+" retry=false "+summary.optString("messageClass"));
    }
  }
 }
}
