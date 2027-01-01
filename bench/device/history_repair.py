"""Run the production rejection parser and bounded Responses sender with a local checkpoint."""
import os, sys, tempfile
from pathlib import Path
from subprocess import run

source = Path('android/kernel')
java = r"""
package app.vivy.android;
import org.json.*;
import java.nio.file.*;

class RepairCheck {
  static final String reason="Item 'ws_5' of type 'web_search_call' was provided without its required 'reasoning' item: 'rs_4'.";
  static String rejection(String message) throws Exception {
    return new JSONObject().put("error",new JSONObject().put("type","invalid_request_error")
        .put("message",message).put("param","input")).toString();
  }

  public static void main(String[] args) throws Exception {
    var request=new JSONObject("{input:[{role:'user',content:'Create Maple'},{type:'web_search_call',id:'ws_5',status:'completed'},"
        +"{role:'user',content:'Pine instead'},{type:'function_call',call_id:'x'},{type:'function_call_output',call_id:'x',output:'ready'}]}");
    String before=request.toString();
    Path file=Path.of(args[0]);
    for(int test=0;test<5;test++){
      final int mode=test;
      int[] count={0};
      try {
        PlanTransport.sendOnceRepaired(new JSONObject(before),body->{
          PlanTransport.prepare(body);
          if(++count[0]==1 || mode==1) {
            String detail=rejection(mode==2?"Invalid field":reason);
            var failure=ModelFailure.planService(mode==3?403:400,detail,null);
            if(mode==4)throw new ModelFailure("changed");
            failure.orphanSearch=PlanTransport.orphan(body,detail);
            throw failure;
          }
          JSONArray rows=body.getJSONArray("input");
          assert rows.length()==4 && !body.toString().equals(before);
          assert rows.getJSONObject(0).getString("content").equals("Create Maple");
          assert rows.getJSONObject(2).getString("call_id").equals(rows.getJSONObject(3).getString("call_id"));
          Files.writeString(file,rows.getJSONObject(1).getString("content").split(" ")[0]);
          return new byte[0];
        });
        assert mode==0 && Files.readString(file).equals("Pine");
        Files.delete(file);
      }catch(ModelFailure stopped){assert mode!=0 && !Files.exists(file);}
      assert count[0]==(mode<2?2:1);
    }
    for(String invalid:new String[]{before.replace("completed","failed"),before.replace("ws_5","ws_8"),
         before.replace("web_search_call","message"),before.replace("user","reasoning").replace("role","type")})
      assert PlanTransport.orphan(new JSONObject(invalid),rejection(reason))<0;
    assert request.toString().equals(before);
    System.out.println("PASS one corrected POST, local file, preserved checkpoint, second rejection and non-repairable errors");
  }
}
"""
with tempfile.TemporaryDirectory() as d:
    j=Path(d)/'RepairCheck.java'
    j.write_text(java)
    jar=sys.argv[1]
    bin=Path(os.environ['JAVA_HOME'])/'bin'
    run([bin/'javac','-cp',jar,'-d',d,j,source/'ModelFailure.java',source/'PlanTransport.java'],check=True)
    run([bin/'java','-ea','-cp',d+':'+jar,'app.vivy.android.RepairCheck',Path(d)/'note.txt'],check=True)
