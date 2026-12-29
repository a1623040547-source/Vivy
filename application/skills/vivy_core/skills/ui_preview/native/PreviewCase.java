package app.vivy.android;

import java.util.*;
import org.json.*;

/** A project case cannot add executable source, select a new entry or opt into image sharing. */
final class PreviewCase {
  final String path,raw;
  final JSONObject request;
  private long limit;
  PreviewCase(JSONObject q,JSONObject snapshot,boolean host) throws Exception {
    request=new JSONObject(q.toString());
    if(!q.has("scenario")) { path=raw="";return; }
    String id=q.getString("scenario");
    require(id.matches("[A-Za-z0-9_-]{1,48}"),"Invalid scenario");
    path=(host?"application/verification/":"files/verification/")+id+".json";
    raw=snapshot.getString(path);
    require(raw.length()<=32768,"Case too large");
    JSONObject spec=new JSONObject(raw);
    boolean logic=q.has("function");
    String entry=logic?"function":"component";
    require(Integer.valueOf(1).equals(spec.get("schema")) && q.getString(entry).equals(spec.getString(entry)),"Case entry changed");
    Set<String> fields=new HashSet<>(Arrays.asList("schema",entry,"data","baseline"));
    if(!logic)fields.addAll(Arrays.asList("width","height","font","steps"));
    for(Iterator<String> it=spec.keys();it.hasNext();)require(fields.contains(it.next()),"Unknown case field");
    for(String key:Arrays.asList("data","width","height","font","steps")) {
      require(!q.has(key),"Use only stored case inputs");
      if(spec.has(key))request.put(key,spec.get(key));
    }
    if(spec.has("data"))spec.getJSONObject("data");
    JSONObject baseline=spec.getJSONObject("baseline");
    if(baseline.has("maxWallMs")) {
      limit=Long.parseLong(baseline.get("maxWallMs").toString());
      require(limit>0 && spec.getJSONObject("data").getJSONObject("_verification").getBoolean("sample"),"Enable sample for maxWallMs");
    }
    require(baseline.length()==(limit>0?2:1),"Invalid baseline");
    if(logic)require(Boolean.TRUE.equals(baseline.get("passed")),"Check must pass");
    else {
      JSONArray steps=spec.has("steps")?spec.getJSONArray("steps"):new JSONArray();
      JSONArray expected=baseline.getJSONArray("visible");
      require(expected.length()>0 && steps.length()+expected.length()<=16,"Expected 1..16 steps including assertions");
      for(int i=0;i<expected.length();i++) {
        JSONObject node=expected.getJSONObject(i);
        String selector=node.has("tag")?"tag":"label";
        require(node.length()==1 && node.get(selector) instanceof String && !node.getString(selector).trim().isEmpty(),"Use one tag or label");
        steps.put(new JSONObject().put("action","expect").put(selector,node.getString(selector)));
      }
      request.put("steps",steps);
    }
  }
  private static void require(boolean ok,String message) {if(!ok)throw new IllegalArgumentException(message);}
  void assess(JSONObject receipt) throws JSONException {
    if(path.isEmpty()||!receipt.optBoolean("ok"))return;
    JSONObject data=receipt.getJSONObject("data");
    boolean pass=request.has("function")?Boolean.TRUE.equals(data.opt("passed")):!data.optBoolean("settle_timeout");
    if(!request.has("function")){
      JSONArray results=data.optJSONArray("steps");
      if(results==null||results.length()!=request.getJSONArray("steps").length())pass=false;
      else for(int i=0;i<results.length();i++)if(!results.getJSONObject(i).optBoolean("accepted"))pass=false;
    }
    JSONObject baseline=new JSONObject();
    if(limit>0) {
      JSONObject sample=data.optJSONObject("sample");
      long wall=sample==null?-1:sample.optLong("wallMs",-1);
      baseline.put("maxWallMs",limit).put("actualMs",wall);
      pass &= wall>=0 && wall<=limit;
    }
    data.put("baseline",baseline.put("passed",pass));
    if(!pass) {
      String code=data.optBoolean("settle_timeout")?"inconclusive":"check_failed";
      receipt.put("ok",false).put("code",code).put("error",code);
    }
  }
}
