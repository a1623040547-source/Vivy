package app.vivy.android;

import android.content.*;
import android.content.pm.*;
import android.hardware.*;
import android.os.*;
import android.util.DisplayMetrics;
import java.util.*;
import org.json.*;

// Only public device facts and structural summaries cross the model boundary.
// File contents are available to local tools; only selected results enter the prompt.
final class EnvironmentSnapshot {
  private static String shape(Object v) {
    if (v instanceof JSONArray) return "array[" + ((JSONArray) v).length() + "]";
    if (v instanceof JSONObject) return "object(" + ((JSONObject) v).length() + ")";
    if (v instanceof String) return "text";
    if (v instanceof Number) return "number";
    return v instanceof Boolean ? "boolean" : "null";
  }

  private static JSONObject workspace(Main a) throws Exception {
    Versions versions = a.versions;
    String active = versions.store.ref(versions.id);
    String draft = versions.get("draft", "");
    String revision =
        draft.startsWith(EnvironmentStore.PREFIX)
            ? draft.substring(EnvironmentStore.PREFIX.length())
            : active;
    JSONObject merge = a.task.optJSONObject("merge");
    JSONArray conflicts = merge == null ? new JSONArray() : merge.getJSONArray("conflicts");
    return new JSONObject()
        .put("active", active)
        .put("draft", revision)
        .put("baseVersion", a.task.optLong("base", versions.id))
        .put("merging", a.task.has("mergeHead"))
        .put("conflicts", conflicts)
        .put("toolModules", "application/tools/*.json")
        .put("rules", "application/quality/*.json")
        .put("maxFiles", Versions.MAX_FILES)
        .put("maxBytes", Versions.MAX_BYTES);
  }

  private static JSONObject recentTrial(Main a) throws Exception {
    JSONObject last = new JSONObject(a.versions.get("last.activation", "{}"));
    if (last.optLong("version") != a.versions.id || !a.thread.equals(last.optString("thread")))
      return null;
    JSONObject coverage = last.optJSONObject("coverage");
    if (coverage == null) return null;
    return new JSONObject()
        .put("version", a.versions.id)
        .put("id", last.optString("acceptanceId"))
        .put("build", last.optLong("build", a.versions.code))
        .put("criteria", coverage.optJSONArray("criteria"))
        .put("missingBrief", last.optBoolean("missingBrief"))
        .put(
            "criteriaCount",
            coverage.optJSONArray("criteria") == null
                ? 0
                : coverage.getJSONArray("criteria").length())
        .put("stage", last.optString("stage"))
        .put("passed", last.optBoolean("passed"))
        .put("gaps", coverage.optJSONArray("gaps"))
        .put("unobserved", coverage.optJSONArray("unobserved"))
        .put("probes", coverage.optJSONArray("probes"))
        .put("pending", last.optJSONArray("pending"));
  }

  static JSONObject current(Main a) throws Exception {
    JSONObject selected = a.space.projectInfo();
    JSONArray attached = a.running ? a.task.optJSONArray("attachedSkills") : null;
    if (attached == null) attached = a.skills.getLibrary().attached();
    if (selected.length() != 0) {
      return new JSONObject()
          .put("config", a.settings.inspect().getJSONObject("config"))
          .put("fullAccess", a.access.full()).put("target", a.space.target())
          .put("skills", SkillSpace.catalog(a))
          .put("attachedSkills", attached)
          .put("activity", TaskActivity.summary(a.task))
          .put("provider", a.providers.inspect())
          .put("project", selected)
          .put("renderer", "Jetpack Compose")
          .put("localCompilerSupported", LocalBuild.supported())
          .put("messageCount", a.sessions.count())
          .put("secondsLeft",Math.max(0,(a.deadline-SystemClock.elapsedRealtime())/1000))
        .put("decisionLimit", a.task.optInt("limit", 30));
    }
    BuildClient.Capabilities build = a.builder.capabilities();
    return a.settings
        .inspect()
        .put("fullAccess", a.access.full()).put("target", a.space.target())
        .put("skills", SkillSpace.catalog(a))
        .put("attachedSkills", attached)
        .put("activity", TaskActivity.summary(a.task))
        .put("provider", a.providers.inspect())
        .put("build", a.versions.code)
        .put("version", a.versions.id)
        .put("workspace", workspace(a))
        .put("renderer", "Jetpack Compose")
        .put("runtimeUI", ScreenSpec.PATH)
        .put("operations", Operations.catalog())
        .put("uiTools", UiCatalog.catalog())
        .put("outcomes", a.outcomes.report())
        .put("lastTrial", recentTrial(a))
        .put(
            "verification",
            "Preview runs on a copy. Test real JS with fixture or installed code with probe."
                + " Missing evidence permits trial and stays pending. Failures require repair."
                + " External effects require live observation.")
        .put(
            "composerRoots",
            "ComposerStart, ComposerEnd, ComposerAbove. Verify with placed and bound.")
        .put("attachmentPending", a.attachments.awaitingRequest())
        .put("uiModules", "application/presentation/*.compose")
        .put("delivery", Delivery.describe(a, build))
        .put("pendingGoal", TaskGoals.pending(a))
        .put("lastInstall", UpgradeJournal.latest(a))
        .put("buildCapabilities", build.json())
        .put("localApkCompiler", build.localReady())
        .put("localCompilerSupported", LocalBuild.supported())
        .put("localPrograms", a.local.available())
        .put(
            "imageInput",
            "Composer attachments or an in-app screenshot, one request. Vision support depends on"
                + " provider.")
        .put(
            "context",
            "On-device read-only history. Use history list for the current conversation and"
                + " explicitly linked sources. Only the user can change links.")
        .put("messageCount", a.sessions.count())
        .put("recentTasks", new JSONArray(a.versions.get("journal", "[]")))
        .put("secondsLeft",Math.max(0,(a.deadline-SystemClock.elapsedRealtime())/1000))
        .put("decisionLimit", a.task.optInt("limit", 30));
  }

  static JSONObject capture(Main a) throws Exception {
    Versions v = a.versions;
    JSONObject schema = new JSONObject();
    for (String k : (Iterable<String>) v.data::keys)
      if (schema.length() < 64 && k.matches("[a-zA-Z_][a-zA-Z0-9_-]{0,47}"))
        schema.put(k, shape(v.data.opt(k)));
    DisplayMetrics screen = a.getResources().getDisplayMetrics();
    SensorManager manager = (SensorManager) a.getSystemService(Context.SENSOR_SERVICE);
    Set<String> sensors = new TreeSet<>();
    if (manager != null)
      for (Sensor s : manager.getSensorList(Sensor.TYPE_ALL))
        if (s.getStringType().startsWith("android.sensor."))
          sensors.add(s.getStringType().substring(15));
    PackageManager pm = a.getPackageManager();
    JSONArray hardware = new JSONArray();
    for (FeatureInfo f : pm.getSystemAvailableFeatures())
      if (f.name != null && f.name.startsWith("android.hardware."))
        hardware.put(f.name.substring(17));
    JSONObject device =
        new JSONObject()
            .put("android", Build.VERSION.RELEASE)
            .put("api", Build.VERSION.SDK_INT)
            .put("locale", Locale.getDefault().toLanguageTag())
            .put("widthDp", Math.round(screen.widthPixels / screen.density))
            .put("heightDp", Math.round(screen.heightPixels / screen.density))
            .put("fontScale", a.getResources().getConfiguration().fontScale)
            .put("sensors", new JSONArray(sensors))
            .put("hardware", hardware);
    BatteryManager battery = (BatteryManager) a.getSystemService(Context.BATTERY_SERVICE);
    if (battery != null)
      device
          .put("charging", battery.isCharging())
          .put("batteryPercent", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
    JSONObject state = current(a);
    JSONObject application =
        new JSONObject()
            .put("renderer", "Jetpack Compose")
            .put("build", v.code)
            .put("version", v.id)
            .put("native", Capability.describe())
            .put("localApkCompiler", a.builder.localReady())
            .put("modelConnected", a.gateway.ready())
            .put("scripts", a.local.available())
            .put("state", schema)
            .put("stateChars", v.data.toString().length())
            .put("messages", a.conversation.length());
    JSONArray changed = v.changes();
    JSONObject original = new JSONObject();
    for (int i = 0; i < changed.length(); i++) {
      String path = changed.getString(i);
      original.put(path, v.live.has(path) ? v.live.getString(path) : JSONObject.NULL);
    }
    JSONObject runtime =
        new JSONObject()
            .put("agent", a.agent.checked && a.agent.fault.isEmpty())
            .put("screen", a.live.checked && a.live.fault.isEmpty())
            .put("checks", a.evidence)
            .put("changes", changed)
            .put("stepsLeft", a.task.optInt("limit", 30) - a.steps)
            .put("secondsLeft", Math.max(0, (a.deadline - SystemClock.elapsedRealtime()) / 1000));
    JSONArray versions = new JSONArray();
    JSONArray rows = v.history();
    for (int i = 0; i < rows.length(); i++) {
      JSONObject item = rows.getJSONObject(i);
      versions.put(
          new JSONObject()
              .put("id", item.getLong("id"))
              .put("parent", item.getLong("parent"))
              .put("time", item.getLong("time")));
    }
    return new JSONObject()
        .put("source", v.draft)
        .put("original", original)
        .put(
            "facts",
            new JSONObject()
                .put("app", application)
                .put("state", state)
                .put("device", device)
                .put("runtime", runtime)
                .put("cache", a.tasks.cache.inspect(a))
                .put("versions", versions));
  }
}
