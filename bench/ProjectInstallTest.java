package app.vivy.android;

import org.json.JSONObject;

final class ProjectInstallTest {
  static final String PKG="local.qa.demo", PROJECT="@device/"+PKG;
  static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
  static JSONObject candidate(int code) throws Exception {
    return new JSONObject().put("packageId",PKG).put("versionCode",code)
        .put("sha256",String.format("%064x",code)).put("revision","rev-"+code)
        .put("chat","chat").put("task","task").put("status","pending");
  }
  static boolean allowed(JSONObject task) {
    return ProjectInstall.authorized(task,"chat","task",PROJECT,PROJECT+"/android");
  }
  public static void main(String[] args)throws Exception{
    JSONObject task=new JSONObject().put("taskId","task").put("thread","chat")
        .put("projectId",PROJECT).put("targetId",PROJECT+"/android");
    check(allowed(task),"authorized project");
    for(String key:new String[]{"taskId","thread","projectId","targetId"})
      check(!allowed(new JSONObject(task.toString()).put(key,"other")),"changed "+key);
    for(String key:new String[]{"installExcluded","planMode","readOnly","draftQuestion","userStopped"})
      check(!allowed(new JSONObject(task.toString()).put(key,true)),"blocked "+key);

    JSONObject a=candidate(1).put("session",101).put("status","installed"), b=candidate(2);
    check(ProjectInstall.refusal(new JSONObject(),a,false)==null,"first");
    check(ProjectInstall.refusal(a,b,false)==null,"same turn after edits");
    check(ProjectInstall.refusal(a,candidate(1),false)!=null,"duplicate APK");
    for(String key:new String[]{"revision","sha256","versionCode"})
      check(ProjectInstall.refusal(a,candidate(2).put(key,a.get(key)),false)!=null,"same "+key);
    check(ProjectInstall.refusal(a,candidate(2).put("packageId","other"),false)!=null,"wrong package");
    for(String status:new String[]{"pending","cancelled","interrupted","failed","unconfirmed"}){
      JSONObject prior=new JSONObject(a.toString()).put("status",status);
      check(ProjectInstall.refusal(prior,b,false)!=null,"replayed "+status);
    }
    JSONObject retry=candidate(1).put("task","new");
    check(ProjectInstall.refusal(a.put("status","pending"),retry,true)!=null,"concurrent task");
    check(ProjectInstall.refusal(a.put("status","cancelled"),retry,false)==null,"explicit fresh retry");
    check(!AppIdentity.acceptsProjectResult(PKG,101,PKG,102,"pending"),"late A affected B");
    check(AppIdentity.acceptsProjectResult(PKG,102,PKG,102,"pending"),"live B");
    check(!AppIdentity.acceptsProjectResult(PKG,102,PKG,102,"installed"),"duplicate B");
    ProjectInstall.Attempt writing=new ProjectInstall.Attempt(101,PKG);
    check(!ProjectInstall.orphan(101,writing,false,PKG,PKG),"live writer abandoned");
    check(ProjectInstall.orphan(101,null,false,PKG,PKG),"dead writer blocks explicit retry");
    check(!ProjectInstall.orphan(101,null,true,PKG,PKG),"real Android confirmation abandoned");
    check(!ProjectInstall.orphan(101,null,false,PKG,"other"),"foreign session abandoned");
    writing.stop();
    check(!writing.submitOnce() && !writing.showOnce(),"submitted after stop");
    ProjectInstall.Attempt deferred=new ProjectInstall.Attempt(102,PKG);
    check(deferred.submitOnce() && !deferred.submitOnce(),"duplicate submit");
    deferred.stop();
    check(!deferred.showOnce(),"showed deferred confirmation after stop");
    ProjectInstall.Attempt shown=new ProjectInstall.Attempt(103,PKG);
    check(shown.submitOnce() && shown.showOnce() && !shown.showOnce(),"duplicate confirmation");
    shown.stop();
    check(!shown.stopped(),"assumed cancellation after real Android confirmation");
    check(ProjectInstall.refusal(a.put("status","pending"),retry,false)==null,
        "explicit retry blocked after process death");
    check(ProjectInstall.refusal(a,b,false)!=null,"replayed pending task after process death");
    System.out.println("Standalone installation: orphan cleanup, stop at write/defer/show and single submission passed");
    System.out.println("Standalone installation: task ownership, changed APK, holds, cancellation and stale Android sessions passed");
  }
}
