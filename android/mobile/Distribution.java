package app.vivy.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import java.util.Locale;
import org.json.*;

/** User-initiated builds of an existing revision do not require a model or a synthetic source edit. */
final class Distribution {
  private Distribution() {}

  static boolean exportsDraft(String text) {
    return text.trim().replaceAll("\\s+", " ").equalsIgnoreCase("/build export draft");
  }

  static boolean requested(String text) {
    String command = text.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    return exportsDraft(text) || command.equals("/build check") || AppIdentity.diagnostic(command) || command.equals("/build") || command.equals("/build vivy")
        || command.equals("/build export") || command.startsWith("/build add ")
        || command.startsWith("/build export add ");
  }

  static void begin(Main a) throws Exception {
    begin(a, null);
  }

  static void begin(Main a, SkillImport reviewed) throws Exception {
    boolean zh = a.outcomes.chinese();
    boolean export = a.task.optBoolean("exportOnly");
    String command = reviewed != null ? "/build" : a.task.optBoolean("manual")
        ? a.task.optString("requirement").trim().replaceAll("\\s+", " ") : "";
    if (AppIdentity.diagnostic(command)) {
      finish(a, a.builder.capabilities().report(zh), "Answered");
      return;
    }
    boolean fromTurn = !a.task.optBoolean("manual") && a.task.has("deliveryRevision");
    boolean draft = exportsDraft(command) || fromTurn;
    if (exportsDraft(command) || command.matches("(?i)/build export( add .+)?")) {
      export = true;
      a.task.put("exportOnly", true);
    }
    String id = AppIdentity.VIVY;
    if (!id.equals(a.getPackageName()) || !id.equals(a.task.optString("distributionTarget")))
      throw new SecurityException();
    a.task.put("distribution", "build");
    if (a.task.has("projectId") || a.space.projectInfo().length() != 0
        || a.hasCandidate() || draft != (a.versions.changes().length() > 0)
        || draft && (fromTurn == a.task.optBoolean("startedOnDraft") || a.task.has("merge"))) {
      stop(a, zh ? "已保留当前项目或草稿。请在空闲的 Vivy 会话中构建。" :
          "Current project or draft preserved. Build in an idle Vivy chat.");
      return;
    }
    JSONObject pin = new JSONObject().put("target", id).put("installed", identity(a));
    a.task.put("distributionPin", pin).put("distributionTarget", id);
    BuildClient.Capabilities build = a.builder.capabilities();
    if (build.local == LocalBuild.Status.NEEDS_BUILDER && a.task.optBoolean("manual") && reviewed == null) {
      JSONObject task = a.task;
      int generation = a.generation;
      java.util.function.BooleanSupplier current = () -> task == a.task && generation == a.generation && !a.isDestroyed();
      ComponentInstaller.request(a, app.vivy.components.ComponentCache.Role.BUILDER, current, ok -> {
        if (!current.getAsBoolean()) return;
        if (ok && a.builder.capabilities().local != LocalBuild.Status.NEEDS_BUILDER) {
          try { begin(a); return; } catch (Exception changed) { /* Re-check on explicit retry. */ }
        }
        stop(a, zh ? "编译器尚未就绪，未开始构建。" : "Compiler setup incomplete. No build started.");
      });
      return;
    }
    if (build.local == LocalBuild.Status.NEEDS_PLATFORM && a.task.optBoolean("manual") && reviewed == null) {
      JSONObject task = a.task;
      int generation = a.generation;
      java.util.function.BooleanSupplier current = () -> task == a.task && generation == a.generation && !a.isDestroyed();
      PlatformReview.request(a, current, result -> {
        if (!current.getAsBoolean()) return;
        if (result == PlatformReview.Result.CANCELLED) {
          stop(a, zh ? "已取消，未下载 SDK 或启动构建。" : "Cancelled. No SDK download or build started.");
          return;
        }
        if (result == PlatformReview.Result.TERMS) {
          stop(a, zh ? "无法获取或核验 Google 的 SDK 条款，未开始下载。" :
              "Could not load or verify Google’s SDK terms. No SDK download started.");
          return;
        }
        if (result == PlatformReview.Result.READY && a.builder.capabilities().local != LocalBuild.Status.NEEDS_PLATFORM) {
          try { begin(a); return; } catch (Exception changed) { /* Keep the draft. */ }
        }
        if (result == PlatformReview.Result.DOWNLOAD) {
          stop(a, zh ? "无法下载或核验 Android SDK，未开始构建。" :
              "Could not download or verify the Android SDK. No build started.");
        } else {
          stop(a, zh ? "未开始构建。请返回原对话后重试。" :
              "No build started. Retry from the original chat.");
        }
      });
      return;
    }
    boolean check = command.equalsIgnoreCase("/build check");
    // A previous check_build belongs to that probe, never to this delivery.
    a.task.put("compileOnly", check);
    if (check ? !LocalBuild.canCompile(build.local) : !build.localReady()) {
      stop(a, build.detail);
      return;
    }
    try {
      checkTarget(a);
    } catch (Exception stale) {
      stop(a, zh ? "当前版本或签名已变化，未开始构建。" :
          "The installed version or signature changed. No build started.");
      return;
    }
    if (command.matches("(?i)/build (export )?add .+")) {
      String idToAdd = command.replaceFirst("(?i)^/build (export )?add ","");
      MavenGraph.parts(idToAdd);
      String body = a.versions.draft.optString(MavenGraph.PATH);
      JSONObject spec = body.isEmpty() ? new JSONObject().put("roots", new JSONArray()) : new JSONObject(body);
      JSONArray roots = spec.getJSONArray("roots");
      spec.remove("sha256");
      a.versions.apply(new JSONObject().put(MavenGraph.PATH,
          spec.put("roots",roots.put(idToAdd)).toString()));
    }
    if (reviewed != null) {
      if (!a.task.optBoolean("manual") || !a.access.full() || draft || export || check
          || !WorkspacePath.HOST.equals(a.space.target().getString("path"))) throw new SecurityException();
      JSONObject reviewedEdits=reviewed.edits();
      a.versions.apply(reviewedEdits);
      a.task.put("skillImport", reviewed.provenance()
          .put("draftRef", a.versions.get("draft", ""))
          .put("files", reviewedEdits.names()));
    }
    String goal = export ? (zh ? "编译并导出 Vivy" : "Build and export Vivy")
        : (zh ? "编译并更新 Vivy" : "Build and update Vivy");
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

  static String identity(Context c) throws Exception {
    PackageInfo app = Updates.installed(c);
    return app.getLongVersionCode() + ":" + Updates.certificate(app) + ":" + app.lastUpdateTime;
  }

  static String revision(Main a) throws Exception {
    return a.versions.draftDigest();
  }

  static void checkTarget(Main a) throws Exception {
    // The model turn ends before Android takes over, including the source-consent callback.
    boolean installing = a.task != null && a.task.optBoolean("distribute")
        && !a.task.optBoolean("exportOnly") && a.valid && a.builder.ready != null
        && a.task.optString("status").matches("Awaiting install|Installing");
    if (a.task != null && a.task.has("deliveryRevision") &&
        ((!a.running && !installing) || !a.task.optBoolean("deliveryStarted") ||
         !a.thread.equals(a.task.optString("thread")) || a.versions.id != a.task.optLong("base") ||
         !a.task.getString("deliveryRevision").equals(revision(a)))) throw new SecurityException();
    if (a.task == null || !a.task.has("distributionPin")) return;
    JSONObject pin = a.task.getJSONObject("distributionPin");
    String id = AppIdentity.VIVY;
    String installed = pin.getString("installed");
    if (!id.equals(pin.getString("target")) || !id.equals(a.task.getString("distributionTarget"))
        || !installed.equals(identity(a))
        || (!a.task.optBoolean("compileOnly") && !a.builder.capabilities().localReady())
        || a.task.has("transfer") && !id.equals(a.task.getJSONObject("transfer").getString("target")))
      throw new SecurityException();
  }

  static boolean tested(Main a) throws Exception {
    if (!a.task.optBoolean("distribute")) return false;
    if (a.task.optBoolean("compileOnly")) {
      if (!a.task.optBoolean("manual") || !"/build check".equalsIgnoreCase(
          a.task.optString("requirement").trim().replaceAll("\\s+", " "))) {
        stop(a, a.outcomes.chinese() ? "未完成签名，草稿已保留。" : "Unsigned. Draft saved.");
        return true;
      }
      boolean compiled = a.task.getJSONObject("verification").has("compilation");
      finish(a, compiled ? (a.outcomes.chinese() ? "编译通过，未签名，未安装。" : "Compiled, unsigned, not installed.")
          : a.evidence, compiled ? "Answered" : "Failed");
      return true;
    }
    if (!a.valid || a.builder.ready == null || !a.verification.coversPlan()) {
      a.clearCandidate();
      if (!Delivery.repairDraft(a, a.evidence)) stop(a, a.evidence);
      return true;
    }
    boolean zh = a.outcomes.chinese();
    try {
      checkTarget(a);
    } catch (Exception stale) {
      a.clearCandidate();
      stop(a, zh ? "当前版本或签名已变化，未提交安装。" :
          "The installed version or signature changed. No installation submitted.");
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
    String label = AppIdentity.LABEL;
    String version = task.getJSONObject("transfer").getString("build");
    UpgradeJournal.requested(a);
    finish(a, submitting(label + " " + version, zh), "Awaiting install");
    a.frame.post(() -> {
      if (a.task == task && a.generation == generation && !a.isDestroyed()) a.approve();
    });
  }

  static void stop(Main a, String message) {
    if (Delivery.reconsider(a, message)) return;
    if (!a.task.optBoolean("exportOnly")
        && "build".equals(a.task.optString("distribution"))) UpgradeJournal.blocked(a, message);
    finish(a, message, "Paused");
  }

  private static void finish(Main a, String message, String state) {
    a.busy = false;
    a.evidence = message;
    try { a.task.put("summary", message); } catch (JSONException ignored) {}
    a.tasks.finishTask(state);
    // Keep transient submission status on the activity row across retries.
    a.live.event("status", "Awaiting install".equals(state) ? "" : message);
  }
}
