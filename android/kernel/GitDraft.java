package app.vivy.android;

import org.json.*;

/** Evidence from a real host composition, not an installation grant. */
final class GitDraft {
  private GitDraft() {}

  static JSONObject carry(JSONObject task,String thread,long base,String revision) throws JSONException {
    JSONObject proof=task.optJSONObject("gitDraft");
    if(proof==null || !task.optString("status").matches("Draft saved|Waiting")
        || !thread.equals(task.optString("thread")) || task.optLong("base",-1)!=base
        || !"/vivy".equals(task.optString("targetId")) || task.has("projectId")
        || task.optBoolean("deliveryStarted") || task.optBoolean("userStopped")
        || task.has("failedBuildRevision") || task.has("merge") || task.has("mergeHead")
        || !revision.equals(task.optString("writtenRevision"))
        || !revision.equals(proof.optString("revision")))return null;
    return new JSONObject(proof.toString()).put("owner",task.getString("taskId"));
  }

  static boolean matches(JSONObject proof,JSONObject request,String thread,String task,String live,
                         String draft,JSONObject selected) throws JSONException {
    if(proof==null || selected==null || live.equals(draft)
        || !thread.equals(proof.optString("thread")) || task.equals(proof.optString("owner"))
        || !live.equals(proof.optString("live")) || !draft.equals(proof.optString("revision"))
        || !"install".equals(request.optString("purpose")))return false;
    String action=proof.getString("action"), name=proof.getString("name"), version=proof.getString("version");
    if(!action.equals(request.optString("action")) || !name.equals(request.optString("name"))
        || !version.equals(request.optString("version")))return false;
    return action.equals("remove_change") ? !selected.has(name)
        : action.equals("apply_change") && version.equals(selected.optString(name));
  }
}
