package app.vivy.android;

import org.json.JSONException;
import org.json.JSONObject;

/** Immutable sending surface. It conveys neither a write target nor a permission. */
final class ChatOrigin {
  static JSONObject page(String owner,String thread,String project) throws JSONException {
    int split=owner.indexOf('/');
    boolean role=split>0 && !owner.startsWith("chat/");
    return new JSONObject().put("applicationId",role?owner.substring(0,split):"vivy")
        .put("pageId","chat").put("session",role?owner.substring(split+1):thread)
        .put("projectId",project);
  }
}
