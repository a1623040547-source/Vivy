package app.vivy.android;

import org.json.JSONObject;

final class WorkspaceAccess {
  static boolean sameOrigin(JSONObject origin, JSONObject active) {
    return !active.optBoolean("unavailable") && !origin.optBoolean("unavailable")
        && !origin.optString("id").isEmpty() && origin.optString("id").equals(active.optString("id"))
        && !origin.optString("revision").isEmpty() && origin.optString("revision").equals(active.optString("revision"));
  }

  static boolean current(String chat,String task,String activeChat,JSONObject activeTask,
      boolean automatic,boolean planning,boolean write) {
    return automatic && chat.equals(activeChat) && !task.isEmpty() && task.equals(activeTask.optString("taskId"))
        && (!write || !planning && !activeTask.optBoolean("planMode")
            && !activeTask.optBoolean("readOnly") && !activeTask.optBoolean("draftQuestion"));
  }
}
