package app.vivy.android;

import org.json.JSONObject;

/** Installation belongs to a verified artifact, not just to the conversation turn. */
final class ProjectInstall {
  private ProjectInstall() {}

  // Main owns the Android prompt. The writer checks the same attempt immediately
  // before committing; stopping a different task must never cancel this one.
  static final class Attempt {
    final int session;
    final String target;
    private boolean stopped, submitted, showing;

    Attempt(int session,String target){this.session=session;this.target=target;}
    synchronized void stop(){if(!showing)stopped=true;}
    synchronized boolean stopped(){return stopped;}
    synchronized boolean submitOnce(){
      if(stopped || submitted)return false;
      submitted=true;
      return true;
    }
    synchronized boolean showOnce(){
      if(stopped || !submitted || showing)return false;
      showing=true;
      return true;
    }
  }

  static boolean orphan(int id,Attempt active,boolean sealed,String target,String packageName) {
    // Never abandon a sealed session. Android may already be asking the user.
    return !sealed && id>=0 && (active==null || active.session!=id) && target.equals(packageName);
  }

  static boolean authorized(JSONObject owner, String chat, String task, String project, String target) {
    return owner!=null && !task.isEmpty() && task.equals(owner.optString("taskId"))
        && chat.equals(owner.optString("thread")) && project.equals(owner.optString("projectId"))
        && target.equals(owner.optString("targetId")) && !owner.optBoolean("planMode")
        && !owner.optBoolean("userStopped") && !owner.optBoolean("readOnly") && !owner.optBoolean("draftQuestion") && !InstallScope.held(owner);
  }

  // A live Android prompt cannot be superseded, even by a different chat.
  // A cancelled or uncertain result needs a fresh user task, not a rebuilt APK.
  static String refusal(JSONObject prior, JSONObject next, boolean liveSession) {
    if(liveSession)return "An installation is still pending. Wait for Android.";
    if(!next.optString("chat").equals(prior.optString("chat")) ||
        !next.optString("task").equals(prior.optString("task")))return null;
    if(!"installed".equals(prior.optString("status")))
      return "The previous installation did not complete. Do not retry automatically.";
    if(!next.optString("packageId").equals(prior.optString("packageId")) ||
        prior.optInt("versionCode")<=0 || next.optInt("versionCode")<=prior.optInt("versionCode") ||
        prior.optString("revision").isEmpty() || prior.optString("revision").equals(next.optString("revision")) ||
        !prior.optString("sha256").matches("[0-9a-f]{64}") || prior.optString("sha256").equals(next.optString("sha256")))
      return "No newer verified APK in this task. Check the previous installation result.";
    return null;
  }
}
