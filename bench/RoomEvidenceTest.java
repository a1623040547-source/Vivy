package app.vivy.android;

import org.json.JSONObject;

final class RoomEvidenceTest {
  public static void main(String[] args) throws Exception {
    JSONObject e=new JSONObject().put("job","j").put("status","Completed");
    JSONObject r=new JSONObject(e.toString()).put("mode","research").put("taskVersion",2)
        .put("truncated",false).put("goal","Read only").put("reply","a".repeat(1900)+" END");
    String raw=RoomEvidence.bind(e,r);
    JSONObject data=new JSONObject(raw.substring(raw.indexOf('{')));
    if(!data.getString("reply").equals(r.getString("reply")) || data.getInt("taskVersion")!=2)
      throw new AssertionError();
    for(String key:new String[]{"job","mode","status","truncated","reply"}){
      JSONObject changed=new JSONObject(r.toString()).put(key,key.equals("truncated")?"true":"" );
      if(!RoomEvidence.bind(e,changed).isEmpty())throw new AssertionError(key);
    }
    if(!RoomEvidence.bind(e,r.put("reply","界".repeat(2300))).isEmpty())throw new AssertionError();
    if(!RoomEvidence.bind(e,r.put("reply","\n".repeat(3500)+"END")).isEmpty())throw new AssertionError();
    System.out.println("Receipt identity, completeness, UTF-8 and escaping passed.");
  }
}
