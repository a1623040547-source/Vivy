package app.vivy.android;

import java.util.*;
import org.json.*;

/** Match only actual tool results after the latest user boundary. Never scan message text. */
final class ViewObservations {
  interface Sink { void image(String path, String data) throws Exception; }
  private final Set<String> seen = new HashSet<>();

  synchronized void collect(JSONArray input, Sink sink) {
    if (input == null || seen.size() >= 32) return;
    int start=input.length()-1;
    while (start>=0) {
      JSONObject row=input.optJSONObject(start);
      if(row!=null && "user".equals(row.optString("role")))break;
      start--;
    }
    if (start<0) return;
    Map<String,String> paths=new HashMap<>();
    for(int i=start+1;i<input.length() && seen.size()<32;i++) {
      JSONObject row=input.optJSONObject(i);
      if(row==null)continue;
      String id=row.optString("call_id");
      if(id.isEmpty() || seen.contains(id))continue;
      try {
        String type=row.optString("type");
        if ("function_call".equals(type) && "view_image".equals(row.optString("name"))) {
          paths.put(id,new JSONObject(row.getString("arguments")).getString("path"));
        } else if ("function_call_output".equals(type) && paths.containsKey(id)) {
          String path=paths.remove(id);
          JSONArray parts=row.optJSONArray("output");
          if(parts==null)continue;
          for(int j=0;j<parts.length();j++){
            JSONObject part=parts.optJSONObject(j);
            if(part==null || !"input_image".equals(part.optString("type")))continue;
            String url=part.optString("image_url");
            if(!url.startsWith("data:image/") || url.length()>8*1024*1024)continue;
            seen.add(id);
            sink.image(path,url);
            break;
          }
        }
      } catch(Exception ignored) { /* Optional local display must not break a turn. */ }
    }
  }
}
