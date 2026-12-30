package app.vivy.android;

import org.json.JSONObject;

/** Only a committed, user-facing outcome can trigger a task notification. */
final class TaskNotice {
  static String kind(JSONObject task, String thread, String result, boolean viewing) {
    if (viewing || thread == null || thread.isEmpty() || !thread.equals(task.optString("thread"))
        || task.optString("taskId").isEmpty() || !result.equals(task.optString("status"))
        || task.optBoolean("manual") || task.optBoolean("reviewOnly")
        || task.optBoolean("roomForeground") || (task.has("roomOrigin") && !roomOrder(task))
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

  static boolean roomOrder(JSONObject task) {
    return task.has("roomOrigin") && !task.optString("roomOrigin").isBlank()
        && !task.optString("roomOwner").isBlank() && !task.optString("roomOwner").startsWith("chat/")
        && !task.optBoolean("roomForeground") && !task.has("reviewPath") && !task.has("scheduledBy");
  }

  // A detached job is a notification identity, never a user-facing destination.
  static final String ROOM_ROUTE = """
      SELECT o.room,o.origin,o.source,r.status
        FROM room_orders o JOIN turn_runs r ON r.job=o.job AND r.thread=o.thread AND r.seq=1
        JOIN turns t ON t.thread=o.thread AND t.seq=1 AND t.role='user' AND t.body=o.goal
       WHERE o.job=? AND o.thread=? AND o.state='accepted'
         AND NOT EXISTS (SELECT 1 FROM room_revisions v WHERE v.previous=o.job)
         AND NOT EXISTS (SELECT 1 FROM room_reviews x WHERE x.job=o.job)
      """;
  static final String SOURCE = """
      SELECT 1 FROM room_turns b
        JOIN room_agents a ON a.thread=b.thread AND a.scope IN (b.scope,b.scope||'/concurrent')
        JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user' AND u.startJob=b.job
       WHERE b.scope=? AND b.origin=? AND b.thread=?
      """;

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
