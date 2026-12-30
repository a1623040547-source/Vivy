package app.vivy.android;

import org.json.*;
import java.util.UUID;

/** Resolve only the message surface. The regular workspace and permission fences still apply. */
final class ChatSource {
  static String resolve(JSONObject task, String thread, JSONObject live) throws JSONException {
    if(thread.isBlank() || task.has("roomReceipt") || task.has("reviewPath"))return "";
    boolean role=task.optBoolean("roomForeground");
    String owner=task.optString("roomOwner");
    JSONObject page=task.optJSONObject("sourcePage");
    if(!role && !owner.isEmpty())return "";
    String surface="vivy", session=thread;
    if(role){
      int slash=owner.indexOf('/');
      if(slash<=0 || task.optString("roomOrigin").isBlank())return "";
      surface=owner.substring(0,slash);
      session=owner.substring(slash+1);
      try { if(!UUID.fromString(session).toString().equals(session))return ""; }
      catch(IllegalArgumentException invalid){return "";}
    }
    if(page!=null && (!"chat".equals(page.optString("pageId")) ||
        !surface.equals(page.optString("applicationId")) || !session.equals(page.optString("session"))))return "";
    if(!role)return "/vivy";
    String root=SkillAssembly.roots(live.keys()).get(surface);
    if(root==null || !surface.equals(new JSONObject(live.getString(root+"skill.json")).opt("id")))return "";
    for(java.util.Iterator<String> files=live.keys();files.hasNext();){
      String file=files.next();
      if(file.startsWith(root+"native/") && SkillAssembly.nativePath(file) &&
          (file.endsWith(".kt") || file.endsWith(".java")))
        return "/vivy/"+root+"native";
    }
    return "";
  }
}
