package app.vivy.android;

import org.json.*;
import static app.vivy.android.RoutingTrial.Outcome.*;

final class RoutingTrialTest {
  static void check(boolean condition){ if(!condition)throw new AssertionError(); }

  static void trial(String tool,String args,boolean extra,String answer,RoutingTrial.Outcome expected) throws Exception {
    int[] sent={0};
    RoutingTrial.Result result=RoutingTrial.run((request,wire)->{
      JSONObject body=wire.encode(request,"local");
      JSONArray history=body.getJSONArray("messages");
      JSONObject message=new JSONObject().put("role","assistant");
      String finish;
      if(++sent[0]==1){
        check(history.length()==1 && !body.toString().contains("amber-37") && body.getJSONArray("tools").length()==2);
        JSONObject fn=new JSONObject().put("name",tool).put("arguments",args);
        JSONArray calls=new JSONArray().put(new JSONObject().put("id","a").put("function",fn));
        if(extra)calls.put(new JSONObject().put("id","b").put("function",fn));
        message.put("tool_calls",calls);
        finish="tool_calls";
      } else {
        check(sent[0]==2 && history.length()==3 && history.getJSONObject(2).getString("role").equals("tool")
            && history.getJSONObject(2).getString("content").contains("amber-37"));
        message.put("content",answer);
        finish="stop";
      }
      return wire.decode(new JSONObject().put("choices",new JSONArray().put(
          new JSONObject().put("message",message).put("finish_reason",finish))));
    });
    check(result.outcome()==expected && result.replies()==sent[0] && sent[0]==(expected==WRONG_TOOL?1:2));
  }

  public static void main(String[] args)throws Exception {
    String good="{\"name\":\"contrast\"}";
    trial("lookup_routine",good,false,"amber-37",PASSED);
    trial("lookup_routine",good,false,"unrelated",WRONG_RESULT);
    trial("lookup_skill",good,false,"",WRONG_TOOL);
    trial("lookup_routine","{\"name\":\"other\"}",false,"",WRONG_TOOL);
    trial("lookup_routine","{",false,"",WRONG_TOOL);
    trial("lookup_routine",good+" trailing",false,"",WRONG_TOOL);
    trial("lookup_routine",good,true,"",WRONG_TOOL);
    int[] attempts={0};
    try{
      RoutingTrial.run((request,wire)->{ attempts[0]++;throw new java.io.InterruptedIOException(); });
      throw new AssertionError();
    }catch(java.io.InterruptedIOException stopped){ check(attempts[0]==1); }
    System.out.println("Synthetic routing trial: tool, arguments, result, extra calls and no retry OK");
  }
}
