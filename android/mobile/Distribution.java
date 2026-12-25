package app.vivy.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import java.util.Locale;
import org.json.*;

/** User-initiated builds of an existing revision do not require a model or a synthetic source edit. */
final class Distribution {
  private Distribution() {}

  static String action(Main a, String text) {
    String command = text.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    if (command.equals("/build") || command.equals("/build " + Pairing.label(a).toLowerCase(Locale.ROOT)))
      return "build";
    if (command.equals("/sync")) return "sync";
    if (command.equals("/upstream")) return "inspect";
    return "";
  }

  static void begin(Main a, String action) throws Exception {
    boolean zh = a.outcomes.chinese();
    boolean inspect = "inspect".equals(action);
    boolean sync = "sync".equals(action);
    boolean bound = a.task.has("distributionTarget");
    boolean export = a.task.optBoolean("exportOnly");
    String id = Pairing.target(a);
    if (!(inspect || sync || "build".equals(action))
        || !id.equals(a.task.optString("distributionTarget", id))
        || export && (inspect || sync))
      throw new SecurityException();
    a.task.put("distribution", action);
    if (a.task.has("projectId") || a.space.projectInfo().length() != 0
        || a.hasCandidate() || a.versions.changes().length() != 0) {
      stop(a, zh ? "已保留当前项目或草稿。请在空闲的 Vivy 会话中构建。" :
          "Current project or draft preserved. Build in an idle Vivy chat.", false);
      return;
    }
    if (inspect) {
      stop(a, describe(Upstream.inspect(a), zh), true);
      return;
    }
    if (sync && !Upstream.canMerge(a)) {
      stop(a, zh ? "当前没有可合并的 Vivy 发行源。" : "No Vivy release is available to merge here.", false);
      return;
    }
    JSONObject pin = new JSONObject().put("target", id).put("installed", identity(a, id));
    a.task.put("distributionPin", pin).put("distributionTarget", id);
    BuildClient.Capabilities build = a.builder.capabilities();
    if (!build.localReady()) {
      stop(a, build.detail, false);
      return;
    }
    try {
      checkTarget(a);
    } catch (Exception stale) {
      stop(a, zh ? "目标、签名或本体已变化，未开始构建。" :
          "The target, signer or upstream changed. No build started.", false);
      return;
    }
    if (sync) {
      JSONObject result = Upstream.merge(a, new JSONObject());
      boolean current = "current".equals(result.optString("status"));
      if (!"merged".equals(result.optString("status")) && !(current && bound)) {
        stop(a, describe(result, zh), current);
        return;
      }
    }
    String target = Pairing.label(a);
    String goal = export ? (zh ? "编译并导出 " : "Build and export ") + target
        : "build".equals(action)
        ? (zh ? "编译并安装 " : "Build and install ") + target
        : (zh ? "同步本体更新至 " : "Sync upstream into ") + target;
    a.task.put("distribute", true).put("objective", goal)
        .put("installedCriteria", new JSONArray().put(zh ? "在预览中输入文字并回读" :
            "Enter and read back text in the preview composer"));
    JSONArray checks = new JSONArray()
        .put(new JSONObject().put("op","input").put("selector","requirement").put("value","Vivy"))
        .put(new JSONObject().put("op","expect").put("selector","requirement")
            .put("value","Vivy").put("criterion",1));
    a.versions.put("task", a.task.toString());
    a.live.event("progress", zh ? "检查项目…" : "Checking project…");
    a.verification.start(new JSONArray(), checks, new JSONArray());
  }

  private static String describe(JSONObject result, boolean zh) {
    String version = result.optString("upstreamBuild", "");
    switch (result.optString("status")) {
      case "current":
        return zh ? "已包含本体 " + version + " 的更新。" : "Already includes upstream build " + version + ".";
      case "available":
        int count = result.optJSONArray("changed").length();
        return zh ? "本体 " + version + " 有 " + count + " 个文件可合并。发送 /sync 同步。"
            : "Build " + version + " has " + count + " changes. Send /sync to merge.";
      case "conflict":
        JSONArray conflicts = result.optJSONArray("conflicts");
        StringBuilder message = new StringBuilder(zh ? "以下文件存在冲突，未覆盖。请指定要保留的改动。" :
            "Conflicts need a choice. No files were replaced.");
        for (int i = 0; i < Math.min(10, conflicts.length()); i++)
          message.append("\n").append(conflicts.optJSONObject(i).optString("path"));
        return message.toString();
      case "stale":
        return zh ? "本体已变化，未合并。请重新发起构建。" : "Upstream changed. Request a fresh build.";
      case "older":
        return zh ? "本体版本早于当前基线，未降级。" : "Upstream is older than this base.";
      case "unknownBase":
        return zh ? "无法确认共同来源，已保留当前版本。" : "No verified common source. Current version retained.";
      case "staged":
      case "pendingDraft":
        return zh ? "当前有未完成的草稿，已保留。" : "An existing draft was preserved.";
      default:
        return zh ? "未检测到可验证签名的 Vivy 本体。" : "No verified Vivy release is installed.";
    }
  }

  static String identity(Context c, String id) throws Exception {
    try {
      PackageInfo app = c.getPackageManager().getPackageInfo(id, PackageManager.GET_SIGNING_CERTIFICATES);
      return app.getLongVersionCode() + ":" + Updates.certificate(app) + ":" + app.lastUpdateTime;
    } catch (PackageManager.NameNotFoundException absent) {
      return "";
    }
  }

  static void checkTarget(Main a) throws Exception {
    if (a.task == null || !a.task.has("distributionPin")) return;
    JSONObject pin = a.task.getJSONObject("distributionPin");
    String id = Pairing.target(a);
    String installed = pin.getString("installed");
    if (!id.equals(pin.getString("target")) || !id.equals(a.task.getString("distributionTarget"))
        || !installed.equals(identity(a, id))
        || !installed.isEmpty() && !DeviceSigner.ownsInstall(a)
        || a.task.has("transfer") && !id.equals(a.task.getJSONObject("transfer").getString("target")))
      throw new SecurityException();
  }

  static boolean tested(Main a) throws Exception {
    if (!a.task.optBoolean("distribute")) return false;
    if (!a.valid || a.builder.ready == null || !a.verification.coversPlan()) {
      a.clearCandidate();
      stop(a, a.evidence, false);
      return true;
    }
    boolean zh = a.outcomes.chinese();
    try {
      checkTarget(a);
    } catch (Exception stale) {
      a.clearCandidate();
      stop(a, zh ? "目标应用、签名或本体已变化，未提交安装。" :
          "Target, signer or upstream changed. No installation submitted.", false);
      return true;
    }
    if (a.task.optBoolean("exportOnly")) {
      Delivery.export(a);
      return true;
    }
    submit(a);
    return true;
  }

  static String submitting(String target, boolean zh) {
    return target + (zh ? " 编译和签名校验通过，正在提交安装。"
        : " built and verified. Submitting for installation.");
  }

  static void submit(Main a) throws Exception {
    boolean zh = a.outcomes.chinese();
    TaskActivity.mark(a,"install");
    JSONObject task = a.task;
    int generation = a.generation;
    String label = Pairing.label(a);
    String version = task.getJSONObject("transfer").getString("build");
    UpgradeJournal.requested(a);
    finish(a, submitting(label + " " + version, zh), "Awaiting install");
    a.frame.post(() -> {
      if (a.task == task && a.generation == generation && !a.isDestroyed()) a.approve();
    });
  }

  static void stop(Main a, String message, boolean ok) {
    if (!ok && Delivery.reconsider(a, message)) return;
    if (!ok && !a.task.optBoolean("exportOnly")
        && a.task.optString("distribution").matches("build|sync")) UpgradeJournal.blocked(a, message);
    finish(a, message, ok ? "Completed" : "Paused");
  }

  private static void finish(Main a, String message, String state) {
    a.busy = false;
    a.evidence = message;
    try { a.task.put("summary", message); } catch (JSONException ignored) {}
    a.tasks.finishTask(state);
    a.live.event("Paused".equals(state) ? "failed" : "answer", message);
  }
}
