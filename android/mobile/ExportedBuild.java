package app.vivy.android;

import java.io.File;
import org.json.*;

/**
 * Borrow the immutable private export. Each explicit install gets a new Android session.
 */
final class ExportedBuild {
  private static final String KEY = "build.export";
  private static final String[] FIELDS = {
    "transfer",
    "distributionPin",
    "apkSha256",
    "acceptance",
    "installedCriteria",
    "verification",
    "testedCriteria",
    "checks",
    "selectors",
    "requestLiveChecks"
  };

  private static File file(Main a, JSONObject record) throws Exception {
    return BuildArtifacts.file(a.getNoBackupFilesDir(),AppIdentity.VIVY,
        record.getJSONObject("transfer").getLong("build"),record.getString("apkSha256"));
  }

  static void retain(Main a) {
    new File(a.getCacheDir(), "latest-export.apk").delete();
    try {
      JSONObject record = new JSONObject().put("thread", a.thread).put("base", a.versions.id);
      for (String key : FIELDS) if (a.task.has(key)) record.put(key, a.task.get(key));
      if (!file(a, record).isFile()) throw new java.io.IOException("Missing managed APK");
      a.versions.put(KEY, record.toString());
    } catch (Exception invalid) {
      a.versions.db.delete("kv", "k=?", new String[] {KEY});
    }
  }

  static void forget(Main a, String thread) {
    try {
      if (thread.equals(new JSONObject(a.versions.get(KEY, "{}")).optString("thread"))) {
        a.versions.db.delete("kv", "k=?", new String[] {KEY});
        new File(a.getCacheDir(), "latest-export.apk").delete();
      }
    } catch (JSONException ignored) {
    }
  }

  private static JSONObject matching(Main a) throws Exception {
    JSONObject record = new JSONObject(a.versions.get(KEY, "{}"));
    if (!a.thread.equals(record.optString("thread")) || a.versions.id != record.optLong("base", -1))
      return null;
    JSONObject ticket = record.getJSONObject("transfer");
    String target = AppIdentity.VIVY;
    if (!target.equals(ticket.getString("target"))
        || !Distribution.identity(a)
            .equals(record.getJSONObject("distributionPin").getString("installed"))
        || LocalBuild.nextCode(a) != ticket.getLong("build")) return null;
    return file(a,record).isFile() ? record : null;
  }

  static JSONObject describe(Main a) {
    try {
      JSONObject r = matching(a);
      if (r != null)
        return new JSONObject()
            .put("target", AppIdentity.VIVY)
            .put("build", r.getJSONObject("transfer").getLong("build"))
            .put("status", "exported")
            .put("sha256", r.getString("apkSha256"));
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
    File apk = file(a,record);
    a.busy = true;
    TaskActivity.mark(a, "package");
    a.io.execute(
        () -> {
          boolean valid = false;
          try {
            Updates.verifyFile(a, apk, new JSONObject().put("code", code).put("source", source));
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
                  JSONObject current = matching(a);
                  if (source != a.versions.draft || current == null || !file(a,current).equals(apk))
                    throw new SecurityException("Export changed");
                  if (!verified) {
                    forget(a, a.thread);
                    throw new SecurityException("Saved export did not verify");
                  }
                  for (String key : FIELDS) if (record.has(key)) task.put(key, record.get(key));
                  task.put("distribution", "build")
                      .put("distribute", true)
                      .put("reusedExport", true);
                  Distribution.checkTarget(a);
                  a.builder.ready = apk;
                  a.valid = true;
                  Distribution.submit(a);
                } catch (Exception failure) {
                  a.clearCandidate();
                  Distribution.stop(
                      a,
                      a.outcomes.chinese()
                          ? "未能核验导出的构建，尚未提交安装。"
                          : "Could not verify this export. Installation was not submitted.");
                }
              });
        });
    return true;
  }
}
