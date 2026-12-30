package app.vivy.android;

import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

// Call only after validating the active room, notification and job ownership.
final class RoomEvidence {
  static String bind(JSONObject event,JSONObject receipt) throws Exception {
    if(!"research".equals(receipt.optString("mode")) ||
        !event.getString("job").equals(receipt.optString("job")) ||
        !event.getString("status").equals(receipt.optString("status")) ||
        receipt.optBoolean("truncated",true) || receipt.isNull("reply"))return "";
    String text=receipt.getString("reply");
    if(text.trim().isEmpty())return "";
    JSONObject data=new JSONObject();
    for(String key:new String[]{"job","status","reply","requestedAt","replyAt","readPaths","moreReads"})
      data.put(key,receipt.opt(key));
    data.put("taskVersion",receipt.getInt("taskVersion"));
    String assignment=receipt.getString("goal");
    if(assignment.length()<=600)data.put("assignment",assignment);
    else data.put("assignmentOmitted",true);
    String bound="\nBound result data: "+data;
    // Keep existing short receipts. Larger results must fit in full, including escaped metadata.
    return text.length()<=1200 || bound.getBytes(StandardCharsets.UTF_8).length<=6144 ? bound : "";
  }
}
