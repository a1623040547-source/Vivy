package app.vivy.android;

import java.io.File;
import org.json.*;

/**
 * One disposable, private copy of the last exported build. Never install a file from a shared URI.
 */
final class ExportedBuild {
  private static final String KEY = "build.export";
  private static final String[] FIELDS = {
    "transfer",
    "distributionPin",
    "recipeHash",
    "apkSha256",
    "acceptance",
    "installedCriteria",
    "verification",
    "testedCriteria",
    "checks",
    "selectors",
    "requestLiveChecks"
  };

  private static File file(Main a) {
    return new File(a.getCacheDir(), "latest-export.apk");
  }

  static void retain(Main a) {
    File cache = file(a);
    try {
      JSONObject record = new JSONObject().put("thread", a.thread).put("base", a.versions.id);
      for (String key : FIELDS) if (a.task.has(key)) record.put(key, a.task.get(key));
      if (a.builder.ready != null && a.builder.ready.renameTo(cache)) {
        a.builder.ready = null;
        a.versions.put(KEY, record.toString());
      }
    } catch (Exception invalid) {
      cache.delete();
    }
  }

  static void forget(Main a, String thread) {
    try {
      if (thread.equals(new JSONObject(a.versions.get(KEY, "{}")).optString("thread"))) {
        a.versions.db.delete("kv", "k=?", new String[] {KEY});
        file(a).delete();
      }
    } catch (JSONException ignored) {
    }
  }

  private static JSONObject matching(Main a) throws Exception {
    if (!file(a).isFile()) return null;
    JSONObject record = new JSONObject(a.versions.get(KEY, "{}"));
    if (!a.thread.equals(record.optString("thread")) || a.versions.id != record.optLong("base", -1))
      return null;
    JSONObject ticket = record.getJSONObject("transfer");
    String target = Pairing.target(a);
    if (!target.equals(ticket.getString("target"))
        || !a.getPackageName().equals(ticket.getString("from"))
        || !Distribution.identity(a, target)
            .equals(record.getJSONObject("distributionPin").getString("installed"))
        || LocalBuild.nextCode(a) != ticket.getLong("build")) return null;
    return record;
  }

  static JSONObject describe(Main a) {
    try {
      JSONObject r = matching(a);
      if (r != null)
        return new JSONObject()
            .put("target", Pairing.target(a))
            .put("build", r.getJSONObject("transfer").getLong("build"))
            .put("status", "exported")
            .put("installRequested", false);
    } catch (Exception ignored) {
    }
    return null;
  }

  static boolean install(Main a) throws Exception {
    JSONObject record;
    try {
      record = matching(a);
    } catch (Exception invalid) {
      return false;
    }
    if (record == null || a.task.optBoolean("exportOnly") || a.versions.changes().length() != 0)
      return false;
    int generation = a.generation;
    JSONObject task = a.task, source = a.versions.draft;
    long code = record.getJSONObject("transfer").getLong("build");
    File apk = file(a);
    a.busy = true;
    TaskActivity.mark(a, "package");
    a.io.execute(
        () -> {
          boolean valid = false;
          try {
            Updates.verifyFile(a, apk, new JSONObject().put("code", code).put("source", source));
            AcceptanceHandoff.checkPackage(apk, record.getString("recipeHash"));
            valid = Updates.apkDigest(apk).equals(record.getString("apkSha256"));
          } catch (Exception ignored) {
          }
          boolean verified = valid;
          a.runOnUiThread(
              () -> {
                if (a.isDestroyed() || !a.running || generation != a.generation || task != a.task)
                  return;
                a.busy = false;
                try {
                  if (!verified || source != a.versions.draft || matching(a) == null) {
                    forget(a, a.thread);
                    Distribution.begin(a, "build");
                    return;
                  }
                  for (String key : FIELDS) if (record.has(key)) task.put(key, record.get(key));
                  task.put("distribution", "build")
                      .put("distribute", true)
                      .put("reusedExport", true);
                  Distribution.checkTarget(a);
                  a.versions.db.delete("kv", "k=?", new String[] {KEY});
                  a.builder.ready = apk;
                  a.valid = true;
                  Distribution.submit(a);
                } catch (Exception failure) {
                  a.clearCandidate();
                  Distribution.stop(
                      a,
                      a.outcomes.chinese()
                          ? "未能核验导出的构建，尚未提交安装。"
                          : "Could not verify this export. Installation was not submitted.",
                      false);
                }
              });
        });
    return true;
  }
}
