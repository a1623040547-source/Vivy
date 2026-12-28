package app.vivy.android;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.regex.Pattern;
import org.json.*;

/** One host transaction shared by the conversation and the offline command path. */
final class Delivery {
  static final int SAVE = 44;
  private Delivery() {}

  static JSONObject describe(Main a, BuildClient.Capabilities cap, JSONObject exported) throws JSONException {
    return new JSONObject().put("target", cap.target).put("label", AppIdentity.LABEL)
        .put("installedBuild", cap.targetCode)
        .put("nextBuild", cap.next).put("route", cap.route).put("reason", cap.local.code)
        .put("canCompile",LocalBuild.canCompile(cap.local)).put("canSignUpdate",cap.localReady()).put("source", "current").put("export", cap.localReady())
        .put("exported", exported)
        .put("installSnapshot", a.task.has("deliverySnapshot") && "install_update".equals(a.task.optString("snapshotOp")))
        .put("installExcluded", excludesInstall(a.task.optString("requirement")))
        .put("canBuildCurrent", cap.localReady());
  }

  private static JSONObject error(String msg) throws JSONException {
    return new JSONObject().put("ok",false).put("error",msg).put("installerInvoked",false);
  }

  private static boolean changesScope(JSONObject prior, String target, boolean install) {
    return prior != null && (!target.equals(prior.optString("target",target))
        || install && !prior.optBoolean("install",true));
  }

  // Match direct commands, not reported speech such as "I asked why it wasn't installed".
  private static final Pattern NO_INSTALL = Pattern.compile(
      "(?:^|[，,。；;!！\\n])\\s*(?:"
          + "(?:请你?|你|帮我|给我|先|我|这次|现在|就|暂时|但(?:是)?){0,4}"
          + "(?:(?:不要|禁止|无需|不必|不用|不需要|切勿|暂不|不许|不允许|别)"
          + "(?:再|自动|直接|帮我|给我|现在|进行|\\s){0,4}(?:安装|装上|部署)"
          + "(?:它|这个包|apk|vivy|了|吧)?|不安装(?:了|吧)?"
          + "|(?:只|仅)(?:需|要|想|需要)?(?:重新)?(?:编译|构建|打包|导出|保存)(?:安装包|包|apk)?)"
          + "|(?:please )?(?:(?:do not|don['’]t|never|without|no|skip)\\s+"
          + "(?:auto[- ]?|automatically\\s+)?(?:install(?:ation|ing)?|deploy(?:ment|ing)?)(?: it)?"
          + "|(?:build|export|apk) only|only (?:build|export)(?: (?:an? |the )?apk)?))"
          + "\\s*(?:$|[，,。；;!！.\\n])", Pattern.CASE_INSENSITIVE);

  static boolean excludesInstall(String text) {
    return NO_INSTALL.matcher(text).find();
  }

  static JSONObject request(Main a, JSONObject q) throws Exception {
    String action = q.optString("action", "build");
    if (action.equals("inspect")) return describe(a, a.builder.capabilities(), ExportedBuild.describe(a));
    if (!action.equals("build")) return error("Unknown delivery action");
    JSONObject task = a.task;
    if (!a.running || !a.authorized || a.steps < 1 || !a.thread.equals(task.optString("thread"))
        || task.optLong("base") != a.versions.id)
      return error("The request no longer belongs to the active turn and source.");
    if (a.busy || a.hasCandidate() || a.workspaces.busy() || task.optBoolean("deliveryStarted"))
      return error("A delivery or review is already running.");
    if (task.optBoolean("sentMedia") || task.has("projectId") || task.optBoolean("manual")
        || task.optBoolean("draftQuestion") || task.optBoolean("reviewOnly"))
      return error("This turn is handling media, another project, or a draft review.");
    String source = q.optString("source","current");
    boolean draft = "draft".equals(source);
    if (!(q.opt("install") instanceof Boolean) || !(draft || "current".equals(source)))
      return error("Specify source and whether installation was requested.");
    if (draft && (q.optBoolean("fresh") || !q.optString("resumeId").isEmpty()))
      return error("Draft delivery cannot resume another transaction.");
    if (draft != (a.versions.changes().length() != 0) || a.workspaces.editing() != null ||
        task.has("merge") || task.has("reviewOf") || task.has("mergeHead") ||
        task.optBoolean("startedOnDraft") && !draft)
      return error("An active draft must follow its own verification path.");

    String target = AppIdentity.VIVY;
    if (!target.equals(q.optString("target"))) return error("Wrong package. Read delivery.target on this device.");
    boolean install = q.getBoolean("install");
    JSONObject previous = UpgradeJournal.latest(a);
    if (previous != null && target.equals(previous.optString("target"))
        && previous.optString("status").matches("Installing|Awaiting install|Checking update"))
      return error("A matching installation is still pending. Read lastInstall.");
    String goal = q.optString("goal").trim();
    if (goal.isEmpty()) return error("Missing delivery goal");
    String intent = action + "/" + target + "/" + install;
    if (task.has("repairIntent") && !intent.equals(task.optString("repairIntent")))
      return error("Keep the original delivery scope while repairing a draft.");
    if (intent.equals(task.optString("lastDelivery")))
      return error("This attempt already ran. Use its evidence or another route.");
    String resume = q.optString("resumeId");
    if (q.has("fresh") && !(q.opt("fresh") instanceof Boolean)) return error("Use a boolean fresh flag.");
    boolean fresh = q.optBoolean("fresh");
    if (fresh && !resume.isEmpty()) return error("A new request cannot resume an old transaction.");
    String text = task.optString("requirement").trim();
    if (!text.matches("(?s).*[\\p{L}\\p{N}].*"))
      return error("No request in the current turn. Nothing was submitted.");
    if (install && excludesInstall(text))
      return error("The user excluded installation. No Android installer request was made.");

    JSONObject origin = task.optJSONObject("deliveryOrigin");
    JSONObject prior = TaskGoals.pending(a);
    if (origin == null && prior != null && "delivery".equals(prior.optString("kind"))) origin = prior;
    if (!fresh && changesScope(origin, target, install))
      return error("This previous delivery has a different target or was export only. For an independently requested new operation use fresh:true without resumeId.");
    if (!resume.isEmpty()) {
      if (prior == null || !"delivery".equals(prior.optString("kind")) ||
          !resume.equals(prior.optString("id")) || changesScope(prior,target,install) ||
          (origin != null && !resume.equals(origin.optString("id"))))
        return error("This transaction no longer matches the requested effect.");
      JSONObject receipt = UpgradeJournal.receipt(a, (origin == null ? prior : origin).optString("taskId"));
      if (receipt != null && !receipt.optBoolean("retryable"))
        return error("Read the existing installation result before starting a new delivery.");
    } else if (fresh) {
      task.put("goalId", task.getString("taskId")).put("goalTarget",target).put("goalInstall",install);
    }
    if (draft) {
      String revision = Distribution.revision(a);
      if (revision.equals(task.optString("failedBuildRevision")))
        return error("The same draft already failed verification. Repair it before submitting again.");
      String pinned = (install ? "install_update" : "export_apk").equals(task.optString("snapshotOp"))
          && task.has("deliverySnapshot") ? task.getString("deliverySnapshot") : task.optString("writtenRevision");
      if (install && task.optBoolean("gitRevalidated") && !a.access.automatic())
        return error("Full access changed. Review the draft again.");
      if (!revision.equals(pinned)) return error("Draft changed. Review the current revision before delivery.");
      JSONObject settings;
      try {
        settings = new ScreenSpec(a.versions.draft).changedSettings(new ScreenSpec(a.versions.live));
      } catch (Exception invalid) {
        return error("Invalid preview. Repair the draft before export.");
      }
      boolean screenEdited = !a.versions.live.getString(ScreenSpec.PATH)
          .equals(a.versions.draft.getString(ScreenSpec.PATH))
          || !a.versions.live.optString(DialogStyle.PATH).equals(a.versions.draft.optString(DialogStyle.PATH));
      if (!DraftExport.matches(pinned,revision,screenEdited,settings,q.opt("expected")))
        return error(settings.length()==0 && !screenEdited
                ? "No delivery. Preview settings did not change. For requested source delivery use expected={\"sourceOnly\":true}."
                : "No delivery. Compare the requested changes with changedPreviewSettings. Retry the requested action with the exact expected object only if they agree.")
            .put("validation",new JSONObject().put("argument","expected")
                .put("received",q.opt("expected")).put("changedPreviewSettings",settings)
                .put("screenEdited",screenEdited));
      task.remove("retryCompiler");
      task.put("deliveryRevision",revision);
    }
    TaskGoals.bind(a,goal,"delivery",resume);
    task.put("distributionTarget",target).put("exportOnly",!install)
        .put("lastDelivery",intent).put("deliveryStarted",true);
    TaskGoals.save(a,"Running");
    a.versions.put("task",task.toString());
    int generation = a.generation;
    a.frame.post(() -> {
      if (a.isDestroyed() || a.generation != generation || task != a.task || !a.running) return;
      try {
        if (install && ExportedBuild.install(a)) return;
        Distribution.begin(a);
      } catch (Exception failure) {
        Distribution.stop(a,a.outcomes.chinese() ? "构建未启动，当前版本未变。" :
            "The build did not start. The installed version is unchanged.");
      }
    });
    return new JSONObject().put("ok",true).put("accepted",true);
  }

  // Only a failed check before installation may return a draft to the live turn.
  // Cancellation and installer callbacks must never trigger a new submission.
  static boolean repairDraft(Main a, String message) {
    JSONObject t=a.task;
    if (!a.running || !a.authorized || t.optBoolean("manual") || !t.optBoolean("deliveryStarted")
        || !t.has("deliveryRevision") || t.optString("deliveryRevision").equals(t.optString("failedBuildRevision")) || t.has("transfer")
        || !a.thread.equals(t.optString("thread"))) return false;
    try {
      Distribution.checkTarget(a);
      String revision=t.getString("deliveryRevision");
      boolean timedOut=t.optBoolean("retryCompiler");
      boolean retry=timedOut && !revision.equals(t.optString("timeoutRevision"));
      t.remove("retryCompiler");
      if(retry)t.put("timeoutRevision",revision);
      else t.put("failedBuildRevision",revision);
      t.put("repairIntent",t.getString("lastDelivery")).put("status","Running");
      for (String key : new String[]{"distribution","distributionPin","distributionTarget","exportOnly",
          "deliveryRevision","deliveryStarted","lastDelivery","distribute"}) t.remove(key);
      a.busy=false;
      a.versions.put("task",t.toString());
      a.agent.event("deliveryFailure",new JSONObject().put("error",message)
          .put("revision",revision).put("compilerTimeout",timedOut).put("retrySameDraft",retry)
          .put("draftFailed",true).put("installerInvoked",false));
      return true;
    } catch (Exception invalid) { return false; }
  }

  static boolean reconsider(Main a, String message) {
    if (!a.task.optBoolean("deliveryStarted") || !a.running ||
        a.steps >= a.task.optInt("limit") || a.versions.changes().length() != 0 ||
        a.task.optBoolean("distribute") || a.task.optBoolean("deliveryReviewed")) return false;
    try {
      a.task.put("deliveryReviewed",true).put("deliveryStarted",false);
      a.task.remove("distribution");
      a.task.remove("distributionPin");
      a.task.remove("distributionTarget");
      a.task.remove("exportOnly");
      a.busy = false;
      a.agent.event("deliveryFailure", new JSONObject().put("error",message)
          .put("delivery",describe(a, a.builder.capabilities(), ExportedBuild.describe(a))));
      return true;
    } catch (Exception invalid) { return false; }
  }

  static void export(Main a) {
    try {
      Distribution.checkTarget(a);
      long build=a.task.getJSONObject("transfer").getLong("build");
      String sha=a.task.getString("apkSha256");
      File file=a.builder.ready;
      int generation=a.generation;
      a.task.put("saveApk",AppIdentity.LABEL+"-"+build+".apk");
      a.busy=true;
      a.io.execute(()->{
        boolean saved=false;
        try {
          BuildArtifacts.promote(a.getNoBackupFilesDir(),AppIdentity.VIVY,build,sha,file);
          saved=a.getSharedPreferences("project.signing",0).edit()
              .putLong("hostBuild",build).putString("hostDigest",sha).commit();
        } catch(Exception failure) { /* Report storage failure below. */ }
        boolean ok=saved;
        a.runOnUiThread(()->{
          if(a.generation==generation && a.running && a.builder.ready==file && !a.isDestroyed())
            finish(a,ok);
        });
      });
    } catch(Exception e) { finish(a,false); }
  }

  // A manual copy has no ownership of a task, candidate or installation callback.
  record Copy(File file,String digest) {}

  static long latestHost(Main a) {
    return a.getSharedPreferences("project.signing",0).getLong("hostBuild",0);
  }

  static void saveHostAs(Main a) throws Exception {
    long build=latestHost(a);
    String sha=a.getSharedPreferences("project.signing",0).getString("hostDigest","");
    saveAs(a,BuildArtifacts.file(a.getNoBackupFilesDir(),AppIdentity.VIVY,build,sha),
        AppIdentity.LABEL+"-"+build+".apk",sha);
  }

  static void saveAs(Main a,File file,String name,String sha) throws Exception {
    if(a.apkCopy!=null || !file.isFile())throw new IOException("No available APK");
    a.apkCopy=new Copy(file,sha);
    try {
      a.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
          .addCategory(Intent.CATEGORY_OPENABLE).setType("application/vnd.android.package-archive")
          .putExtra(Intent.EXTRA_TITLE,name), SAVE);
    } catch(Exception e) { a.apkCopy=null; throw e; }
  }

  static void result(Main a, int code, Intent data) {
    Copy copy=a.apkCopy;
    a.apkCopy=null;
    if(copy==null || code==Activity.RESULT_CANCELED)return;
    Uri uri=data==null?null:data.getData();
    boolean zh=a.outcomes.chinese();
    a.io.execute(()->{
      try {
        File file=copy.file();
        if(code!=Activity.RESULT_OK || uri==null || !"content".equals(uri.getScheme())
            || !Updates.apkDigest(file).equals(copy.digest()))throw new IOException();
        try(OutputStream out=a.getContentResolver().openOutputStream(uri,"wt")){
          if(out==null || Files.copy(file.toPath(),out)!=file.length())throw new IOException();
        }
        a.runOnUiThread(()->{if(!a.isDestroyed())a.message(zh?"已另存 APK":"APK copy saved");});
      } catch(Exception e) {
        a.runOnUiThread(()->{if(!a.isDestroyed())a.message(zh?"未能另存 APK":"Could not copy APK");});
      }
    });
  }

  private static void finish(Main a, boolean saved) {
    boolean zh = a.outcomes.chinese();
    String name = a.task.optString("saveApk");
    String text = saved ? (zh ? "已保存到 Vivy 工程：" + name + "，未安装。" : "Saved " + name + " in the Vivy project without installing.")
        : (zh ? "APK 导出失败，未安装。" : "Could not save APK. No installation.");
    if (saved && a.task.optLong("apkBytes") > 0)
      text += " " + String.format(java.util.Locale.getDefault(),"%.1f MB",a.task.optLong("apkBytes")/1_000_000.0);
    a.task.remove("saveApk");
    a.busy = false;
    a.evidence = text;
    if (saved) ExportedBuild.retain(a);
    a.clearCandidate();
    a.tasks.finishTask(saved ? "Exported" : "Paused");
    a.live.event(saved ? "status" : "failed",text);
  }
}
