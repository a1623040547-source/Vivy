package app.vivy.android;

import org.json.JSONObject;

/** A handoff belongs only to the latest, complete assistant message in the same chat. */
final class PlanHandoff {
  private static final String OPEN = "<proposed_plan>", CLOSE = "</proposed_plan>";

  // Core can finalize an unterminated plan at EOF. Check the original envelope too.
  // A delimiter alone never creates an action: Core must emit a plan item for this turn.
  static String visible(String source) {
    String text=source.replace(OPEN,"").replace(CLOSE,"");
    int last=text.lastIndexOf('<');
    if(last>=0 && (OPEN.startsWith(text.substring(last)) || CLOSE.startsWith(text.substring(last))))
      text=text.substring(0,last);
    return text;
  }

  // An empty envelope must not close the native turn and lose tool results.
  static boolean emptyProposal(byte[] stream) throws Exception {
    String text=ChatWire.validate(stream).trim();
    return text.startsWith(OPEN) && text.endsWith(CLOSE)
        && text.substring(OPEN.length(),text.length()-CLOSE.length()).isBlank()
        && ChatWire.textOnly(stream);
  }

  static String closedBody(String source) {
    int first = source.lastIndexOf(OPEN);
    if (first < 0) return "";
    int end = source.indexOf(CLOSE, first + OPEN.length());
    if (end < 0) return "";
    return source.substring(first + OPEN.length(), end).trim();
  }

  static boolean matches(String body, JSONObject event, String thread, String turn) {
    JSONObject item = event.optJSONObject("item");
    return item != null && thread.equals(event.optString("threadId")) && turn.equals(event.optString("turnId"))
        && "plan".equals(item.optString("type")) && !body.isEmpty()
        && !"commentary".equals(item.optString("phase"))
        && body.equals(item.optString("text").trim()) && item.optString("text").length() <= 16000;
  }

  // Called inside the answer transaction, before the final status is committed.
  static boolean document(JSONObject task, String thread, int seq) {
    return task != null && seq >= 2 && !task.optString("taskId").isEmpty()
        && thread.equals(task.optString("thread")) && task.optBoolean("planMode")
        && task.optInt("finalPlanSeq") == seq && task.optInt("historyEnd", -1) == seq - 2
        && !task.optBoolean("userStopped") && !task.optString("targetId").isEmpty();
  }

  static boolean available(JSONObject task, String thread, String job, int latest) {
    return document(task, thread, latest) && job.equals(task.optString("taskId"))
        && task.optString("status").matches("Completed|Answered|Draft saved");
  }
}
