package app.vivy.android;

import org.json.JSONObject;

/** Only a committed, user-facing outcome can trigger a task notification. */
final class TaskNotice {
  static String kind(JSONObject task, String thread, String result, boolean viewing) {
    if (viewing || thread == null || thread.isEmpty() || !thread.equals(task.optString("thread"))
        || task.optString("taskId").isEmpty() || !result.equals(task.optString("status"))
        || task.optBoolean("manual") || task.optBoolean("reviewOnly")
        || task.optBoolean("roomForeground") || task.has("roomOrigin")
        || task.optBoolean("userStopped")) return "";
    return switch (result) {
      case "Answered" -> "reply";
      case "Completed", "Exported" -> "done";
      case "Draft saved" -> "draft";
      case "Waiting", "Review required" -> "attention";
      case "Failed", "Provider failed" -> "failed";
      default -> "";
    };
  }

  static boolean current(JSONObject saved, String job, String result) {
    return job.equals(saved.optString("taskId")) && result.equals(saved.optString("status"));
  }

  static boolean newReceipt(String job, String kind, String previous) {
    return !job.isEmpty() && !kind.isEmpty() && !(job + "/" + kind).equals(previous);
  }

  static boolean matches(String stored, String incoming) {
    return stored != null && !stored.isEmpty() && stored.equals(incoming);
  }

  static String access(int api, boolean granted, boolean enabled, boolean channelEnabled) {
    if (api >= 33 && !granted) return "permission_required";
    return enabled && channelEnabled ? "available" : "unavailable";
  }
}
