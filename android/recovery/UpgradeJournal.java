package app.vivy.android;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.nio.charset.StandardCharsets;
import java.util.TreeSet;
import java.util.UUID;
import org.json.*;

/** A single, durable installation handoff, separate from the disposable preview and draft. */
final class UpgradeJournal {
  private static final String KEY = "upgrade";

  static JSONObject latest(Main a) {
    return InstallReceipts.read(a, null);
  }

  static JSONObject receipt(Main a, String taskId) {
    return taskId == null || taskId.isEmpty() ? null : InstallReceipts.read(a, taskId);
  }

  static void requested(Main a) throws Exception {
    JSONObject ticket = a.task.getJSONObject("transfer");
    if (!a.thread.equals(a.task.getString("thread"))
        || !Pairing.target(a).equals(ticket.getString("target"))) throw new SecurityException();
    a.task.put("status", "Awaiting install");
    a.versions.db.beginTransaction();
    try {
      InstallReceipts.save(a.versions.db, a.task, ticket.getString("target"), Pairing.label(a),
          ticket.getLong("build"), "requested", "Awaiting install", "");
      a.versions.put("task", a.task.toString());
      a.versions.db.setTransactionSuccessful();
    } finally {
      a.versions.db.endTransaction();
    }
  }

  static void blocked(Main a, String reason) {
    try {
      if (!a.thread.equals(a.task.getString("thread")) || a.task.optBoolean("exportOnly")
          || "inspect".equals(a.task.optString("distribution"))) return;
      JSONObject ticket = a.task.optJSONObject("transfer");
      InstallReceipts.save(a.versions.db, a.task, Pairing.target(a), Pairing.label(a),
          ticket == null ? 0 : ticket.optLong("build"), "blocked", "Paused", reason);
    } catch (Exception unavailable) {
      a.evidence = "Unable to save the installation receipt.";
    }
  }

  // The APK packer and the phone can serialize the same source map in different orders.
  static String digest(JSONObject source) throws Exception {
    TreeSet<String> paths = new TreeSet<>();
    source.keys().forEachRemaining(paths::add);
    JSONArray entries = new JSONArray();
    for (String path : paths) entries.put(path).put(source.getString(path));
    return Gateway.hash(entries.toString().getBytes(StandardCharsets.UTF_8));
  }

  static boolean peerSeed(Context c) {
    try (java.io.InputStream input=c.getAssets().open("initial-checks.json")) {
      java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
      byte[] chunk = new byte[4096];
      int n;
      while ((n = input.read(chunk)) != -1) {
        if (buffer.size() + n > 65536) return false;
        buffer.write(chunk, 0, n);
      }
      return !new JSONObject(buffer.toString("UTF-8")).optBoolean("inPlace");
    } catch (Exception noRecipe) { return false; }
  }

  static void firstLaunch(Main a) throws Exception {
    if (a.versions.get("pair.check", "").equals("" + a.versions.code)) return;
    JSONObject recipe;
    try (java.io.InputStream input = a.getAssets().open("initial-checks.json")) {
      java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      int count;
      while ((count = input.read(buffer)) != -1) {
        bytes.write(buffer, 0, count);
        if (bytes.size() > 65536) throw new java.io.IOException("Checks too large");
      }
      recipe = new JSONObject(bytes.toString("UTF-8"));
    } catch (java.io.FileNotFoundException none) {
      return;
    }
    if (recipe.optBoolean("inPlace")) return; // Never replace the original conversation.
    JSONObject ticket = recipe.optJSONObject("transfer");
    if (ticket!=null && (!a.getPackageName().equals(ticket.getString("target"))
        || ticket.getLong("build")!=a.versions.code
        || !ticket.getString("source").equals(digest(a.versions.live))))
      throw new java.io.IOException("Wrong installation identity");
    String id = UUID.randomUUID().toString();
    a.sessions.upgradeThread();
    JSONObject task =
        new JSONObject()
            .put("thread", a.thread)
            .put("taskId", id)
            .put("plannedCount", recipe.optInt("plannedCount"))
            .put("transfer",ticket)
            .put("reviewOnly",true)
            .put("contracts", recipe.optJSONArray("contracts"))
            .put("checks", recipe.getJSONArray("checks"))
            .put("liveChecks", recipe.optJSONArray("liveChecks"))
            .put("selectors", recipe.optJSONArray("selectors"))
            .put("status", "Installing")
            .put("actions", new JSONArray())
            .put("base", a.versions.id);
    JSONObject journal =
        new JSONObject()
            .put("version", a.versions.code)
            .put("target", a.getPackageName())
            .put("label", a.getPackageManager().getApplicationLabel(a.getApplicationInfo()).toString())
            .put("state", "installed")
            .put("session", -1)
            .put("taskId", id)
            .put("task", task)
            .put("source", digest(a.versions.live));
    a.versions.db.beginTransaction();
    try {
      a.versions.put("pair.check", "" + a.versions.code);
      InstallReceipts.record(a.versions.db, journal, "Installing");
      a.versions.put(KEY, journal.toString());
      a.versions.put("task", task.toString());
      a.versions.db.setTransactionSuccessful();
      a.task = task;
    } finally {
      a.versions.db.endTransaction();
    }
  }

  static void prepare(Main a, int session) throws Exception {
    Versions v = a.versions;
    if (a.task.optString("taskId").isEmpty()) a.task.put("taskId", UUID.randomUUID().toString());
    if (!a.thread.equals(a.task.optString("thread"))) throw new SecurityException();
    JSONObject ticket = a.task.getJSONObject("transfer");
    String target = Pairing.target(a);
    long version = ticket.getLong("build");
    if (!target.equals(ticket.getString("target")) || version != LocalBuild.nextCode(a))
      throw new SecurityException("Target changed");
    if (!a.getPackageName().equals(target) || !target.equals(ticket.getString("from"))
        || !ticket.getString("source").equals(digest(v.draft)))
      throw new SecurityException("Workspace changed");
    JSONObject brief = a.task.getJSONObject("acceptance");
    if (!ticket.getString("id").equals(brief.getString("id"))) throw new SecurityException();
    JSONObject saved = new JSONObject(a.task.toString())
        .put("installedCriteria", AcceptanceLedger.labels(brief))
        .put("plannedCount", brief.getJSONArray("items").length())
        .put("acceptanceId", brief.getString("id"))
        .put("liveChecks", a.task.optJSONArray("requestLiveChecks"));
    JSONObject handoff =
        new JSONObject()
            .put("session", session)
            .put("fork", false)
            .put("inPlace", true)
            .put("apkSha256", a.task.getString("apkSha256"))
            .put("base", v.id)
            .put("target", target)
            .put("label", Pairing.label(a))
            .put("state", session < 0 ? "permission" : "submitted")
            .put("taskId", a.task.getString("taskId"))
            .put("task", saved)
            .put("source", digest(v.draft))
            .put("version", version)
            .put("created", System.currentTimeMillis());
    if (session >= 0) {
      android.content.pm.PackageInfo candidate = a.getPackageManager().getPackageArchiveInfo(
          a.builder.ready.toString(), PackageManager.GET_SIGNING_CERTIFICATES);
      if (candidate == null || !target.equals(candidate.packageName)
          || candidate.getLongVersionCode() != version) throw new SecurityException("Wrong APK");
      String signer = Updates.certificate(candidate);
      AppIdentity.requireUpdate(a.getPackageName(), candidate.packageName, v.code,
          candidate.getLongVersionCode(), ticket.getString("signer"), signer);
      handoff.put("signer", signer);
    }
    v.db.beginTransaction();
    try {
      if (session >= 0) AcceptanceLedger.save(v.db, a.thread, brief);
      v.put(KEY, handoff.toString());
      a.task.put("status", "Installing");
      v.put("task", a.task.toString());
      InstallReceipts.record(v.db, handoff, "Installing");
      TaskHistory.record(v.db, a.thread, a.task);
      TurnStore.status(v.db, a.thread, a.task.getString("taskId"), "Installing");
      // Preserve a resumable local draft if Android rejects the installation.
      if (a.task.has("checkpoint"))
        v.put(
            "unfinished",
            new JSONObject()
                .put("base", v.id)
                .put("thread", a.thread)
                .put("checkpoint", a.task.getJSONObject("checkpoint"))
                .put("draft", v.draft)
                .toString());
      v.db.setTransactionSuccessful();
    } finally {
      v.db.endTransaction();
    }
  }

  static void declined(Main a) {
    a.evidence = "Android installation permission was declined.";
    status(a, -1, "cancelled", a.evidence);
    a.tasks.finishTask("Paused");
    Updates.stopped(a);
  }

  // A result may arrive after the old activity or process has gone away. Never accept a
  // late callback from another session or demote a task already verified on the successor.
  static boolean status(Context context, int session, String state) {
    return status(context, session, state, "");
  }

  static boolean status(Context context, int session, String state, String detail) {
    try (SQLiteDatabase db = context.openOrCreateDatabase("versions", Context.MODE_PRIVATE, null)) {
      db.beginTransaction();
      try {
        JSONObject handoff = read(db, KEY);
        if (handoff.getInt("session") != session
            || !handoff.getString("state").matches("permission|submitted|approval|confirming")) return false;
        if (handoff.optBoolean("fork") && "installed".equals(state)) {
          if (Updates.personalInstalled(context, handoff)) state = "personalInstalled";
          else {
            state = "failed";
            detail = "Installed package did not match the submitted build.";
          }
        }
        handoff.put("state", state).put("detail", detail);
        db.execSQL("UPDATE kv SET v=? WHERE k=?", new Object[] {handoff.toString(), KEY});
        String status = "personalInstalled".equals(state) ? "Awaiting evidence"
            : state.matches("cancelled|failed|interrupted") ? "Paused" : "Installing";
        InstallReceipts.record(db, handoff, status);
        TurnStore.status(db,handoff.getJSONObject("task").getString("thread"),handoff.getString("taskId"),status);
        if (state.matches("personalInstalled|cancelled|failed|interrupted")) {
          JSONObject task = read(db, "task");
          String thread = handoff.getJSONObject("task").getString("thread");
          if (task.optString("taskId").equals(handoff.getString("taskId"))
              && thread.equals(task.optString("thread"))
              && "Installing".equals(task.optString("status"))) {
            task.put("status", status)
                .put("result", "Android installation " + state);
            db.execSQL("UPDATE kv SET v=? WHERE k='task'", new Object[] {task.toString()});
            TaskHistory.record(db, thread, task);
          }
        }
        db.setTransactionSuccessful();
        return true;
      } finally {
        db.endTransaction();
      }
    } catch (Exception ignored) {
      return false;
    }
  }

  private static JSONObject read(SQLiteDatabase db, String key) throws Exception {
    try (Cursor row = db.rawQuery("SELECT v FROM kv WHERE k=?", new String[] {key})) {
      return new JSONObject(row.moveToFirst() ? row.getString(0) : "{}");
    }
  }

  // The installer can finish before the activity resumes, after it resumes, or after process death.
  // An in-place update checks its own seed. A companion offers entry to the installed build.
  static void refresh(Main a) {
    if (a.task == null || a.pending != null || a.isFinishing() || a.isDestroyed()) return;
    if ("Awaiting install".equals(a.task.optString("status")) && a.builder.ready == null) {
      a.evidence = "Installation was interrupted before submission.";
      blocked(a, a.evidence);
      a.tasks.finishTask("Paused");
      Updates.stopped(a);
      return;
    }
    boolean installing = "Installing".equals(a.task.optString("status"));
    if (!installing && !"Awaiting evidence".equals(a.task.optString("status"))) return;
    Versions v = a.versions;
    boolean zh = a.outcomes.chinese();
    try {
      JSONObject h = read(v.db, KEY);
      if (!a.task.optString("taskId").equals(h.getString("taskId"))
          || !a.thread.equals(h.getJSONObject("task").getString("thread"))) return;
      String state = h.getString("state");
      if (installing && state.matches("submitted|approval|confirming|permission")) {
        if (!h.optBoolean("fork") && v.code >= h.getLong("version")) return;
        int session = h.getInt("session");
        if (Updates.inProgress(a, session, "approval".equals(state))) {
          a.busy = true;
          Updates.progress(a, false);
          return;
        }
        // A fork leaves the original app's version unchanged. Check the approved signer and
        // version before treating a missing installer session as a lost success callback.
        boolean installed = Updates.personalInstalled(a, h);
        if (!status(a, session, installed ? "installed" : "interrupted",
            installed ? "" : "Installer session ended without a matching package."))
          return;
        h = read(v.db, KEY);
        state = h.getString("state");
      }
      if (!state.matches("personalInstalled|cancelled|failed|interrupted")) return;
      if (installing) {
        JSONObject saved = read(v.db, "task");
        if (!a.task.getString("taskId").equals(saved.getString("taskId"))) return;
        a.task = saved;
        a.busy = false;
        a.sessions.changed();
        if (!"personalInstalled".equals(state)) Updates.stopped(a);
      }
      if ("personalInstalled".equals(state) && !h.optBoolean("notified")) {
        Updates.installed(a, h, zh);
        v.put(KEY, h.put("notified", true).toString());
      }
    } catch (Exception unavailable) {
      if (installing) {
        a.busy = false;
        a.evidence = "Unable to recover the installation status.";
        a.tasks.finishTask("Paused");
        Updates.stopped(a);
      }
    }
  }

  static boolean matches(Versions v, JSONObject incoming) {
    try {
      JSONObject h = read(v.db, KEY);
      return !h.optBoolean("fork")
          && AppIdentity.canResume(h.getString("state"), h.getLong("version"), v.code,
              h.getString("source"), digest(incoming));
    } catch (Exception ignored) {
      return false;
    }
  }

  // Called only after both the installed view and worker are healthy. No model requests,
  // system intents or paid operations are replayed here. Only the isolated checks run.
  static boolean resume(Main a) {
    if (a.running || a.busy || a.preview != null) return false;
    Versions v = a.versions;
    try {
      JSONObject h = read(v.db, KEY);
      if (!h.optString("state").matches("submitted|confirming|installed|checking|permission")
          || !h.getString("taskId").equals(a.task.optString("taskId"))) return false;
      if ("Cancelled".equals(a.task.optString("status"))) {
        v.put(KEY, h.put("state", "cancelled").toString());
        return false;
      }
      if (h.optBoolean("fork") || v.code < h.getLong("version")) return false;
      JSONObject task = h.getJSONObject("task");
      if (!h.has("target")) h.put("target", a.getPackageName()).put("label", "Vivy");
      if (h.optBoolean("inPlace") && !Updates.matchesInstalled(a, h)
          || !matches(v, v.live)
          || !matches(v, new JSONObject(v.seed))
          || !task.optString("thread").equals(a.thread)
          || v.changes().length() != 0) {
        v.put(KEY, h.put("state", "conflict").toString());
        a.evidence = "The active source or conversation differs from the approved task.";
        InstallReceipts.record(v.db, h.put("detail", a.evidence), "Paused");
        a.tasks.finishTask("Paused");
        a.message("This version differs from the approved update. Checks were paused.");
        return true;
      }
      if (task.has("transfer") && !task.has("installedCriteria") && !a.task.optBoolean("missingBrief")) {
        retrieve(a,h,task);
        return true;
      }
      a.task = new JSONObject(task.toString()).put("base", v.id).put("status", "Checking update");
      // /build forced a native build on the previous version. Only run checks now.
      a.task.remove("distribute");
      a.steps = task.optInt("steps", 0);
      a.task.remove("verification");
      v.put(KEY, h.put("state", "checking").toString());
      InstallReceipts.record(v.db, h, "Checking update");
      v.put("task", a.task.toString());
      a.running = true;
      int generation = ++a.generation;
      a.live.event("resumed", true);
      a.frame.postDelayed(
          () -> {
            if (generation == a.generation && a.running && checking(a)) {
              a.valid = false;
              a.evidence = "The installed version timed out during verification.";
              tested(a);
            }
          },
          60000);
      JSONArray selectors = a.task.optJSONArray("selectors");
      a.verification.start(
          selectors == null ? new JSONArray() : selectors,
          a.task.optJSONArray("checks"),
          a.task.optJSONArray("liveChecks"));
      return true;
    } catch (Exception problem) {
      if (checking(a)) {
        a.valid = false;
        a.evidence = "The installed checks could not start.";
        tested(a);
        return true;
      }
      return false;
    }
  }

  private static void retrieve(Main a, JSONObject h, JSONObject task) throws Exception {
    final JSONObject ticket=task.getJSONObject("transfer");
    final int generation=a.generation;
    a.busy=true;
    a.io.execute(()->{
      JSONObject response=null;
      try {
        response=AcceptanceHandoff.fetch(a.getApplicationContext(),ticket,task.optInt("plannedCount"));
      } catch (Exception unavailable) {}
      final JSONObject brief=response;
      a.runOnUiThread(()->{
        if (a.isDestroyed() || a.isFinishing() || generation!=a.generation) return;
        a.busy=false;
        try {
          if (brief==null) {
            task.put("missingBrief",true);
          } else {
            task.put("installedCriteria",AcceptanceLedger.labels(brief))
                .put("objective",brief.getString("goal"))
                .put("acceptanceId",brief.getString("id"));
          }
          a.versions.db.beginTransaction();
          try {
            if (brief!=null) AcceptanceLedger.save(a.versions.db,a.thread,brief);
            a.versions.put(KEY,h.put("task",task).toString());
            a.versions.put("task",task.toString());
            a.versions.db.setTransactionSuccessful();
            a.task=task;
          } finally { a.versions.db.endTransaction(); }
          resume(a);
        } catch (Exception e) {
          a.tasks.finishTask("Paused");
          a.message("Could not restore the installation task.");
        }
      });
    });
  }

  static boolean checking(Main a) {
    return "Checking update".equals(a.task.optString("status"));
  }

  static boolean tested(Main a) {
    if (!checking(a)) return false;
    boolean missing=a.task.optBoolean("missingBrief");
    boolean pending = a.valid && (missing || !a.outcomes.notice().isEmpty());
    boolean verified = a.valid && !pending;
    String state = !a.valid ? "failedChecks" : pending ? "awaitingEvidence" : "verified";
    boolean zh = a.outcomes.chinese();
    if (pending) a.evidence = "Installed. " + a.outcomes.notice();
    boolean foreground = a.valid;
    a.clearCandidate();
    a.busy = false;
    try {
      JSONObject h = read(a.versions.db, KEY);
      if (!h.getString("taskId").equals(a.task.getString("taskId"))
          || !a.thread.equals(h.getJSONObject("task").getString("thread"))
          || h.getLong("version") != a.versions.code || !"checking".equals(h.optString("state")))
        throw new SecurityException();
      JSONObject result =
          new JSONObject()
              .put("passed", verified)
              .put("thread", a.thread)
              .put("version", a.versions.id)
              .put("pending", a.task.optJSONArray("pendingExternal"))
              .put("targets", a.task.optJSONObject("externalTargets"))
              .put("externalEffectsTested", false)
              .put("stage", pending ? "awaitingEvidence" : "installedTarget")
              .put("acceptanceId",a.task.optString("acceptanceId",null))
              .put("missingBrief",missing)
              .put("coverage", a.verification.details(foreground))
              .put("foregroundChecked", foreground)
              .put("targetTested", foreground)
              .put("evidence", a.evidence)
              .put("build", a.versions.code);
      a.task.put("verification", result);
      JSONObject checkpoint = a.task.optJSONObject("checkpoint");
      if (checkpoint != null) checkpoint.put("results", new JSONArray().put(result));
      a.versions.db.beginTransaction();
      try {
        a.versions.put(KEY, h.put("state", state).put("verification", result).toString());
        a.versions.put("last.activation", result.toString());
        a.task.put("candidate", a.versions.id);
        String status = pending ? "Awaiting evidence" : verified ? "Activated" : "Interrupted";
        InstallReceipts.record(a.versions.db, h.put("detail", verified ? "" : a.evidence), status);
        a.tasks.finishTask(status);
        a.versions.db.setTransactionSuccessful();
      } finally {
        a.versions.db.endTransaction();
      }
      AcceptanceLedger.update(a,result);
    } catch (Exception problem) {
      a.tasks.finishTask("Interrupted");
      a.live.event("failed", "The update is installed. I couldn't save the check results.");
      return true;
    }
    String notice = verified
            ? (zh ? "已安装，保存的检查均已通过。" : "Installed. Saved checks passed.")
            : pending
                ? (zh ? "已安装并启动。" : "Installed and running. ") + a.outcomes.notice()
                : (zh
                        ? "已安装，但实测未通过。可从历史源码修复后重新构建。"
                        : "Installed, but a check failed. Rebuild from source history to recover. ")
                    + a.evidence;
    try {
      JSONObject brief=AcceptanceLedger.current(a);
      if (brief!=null) {
        notice=(zh ? "本次更新 · " : "Update · ")+brief.getString("goal")+"\n"+notice
            +AcceptanceLedger.describe(brief,zh);
      } else if (a.task.optInt("plannedCount")>0) {
        notice+=zh ? "\n未取得验收原文，无法从编号推断要求。" :
            "\nThe original criteria are unavailable. Numbers alone cannot identify the requirements.";
      }
    } catch (Exception ignored) {}
    a.live.event(foreground ? "answer" : "failed", notice);
    if (!foreground)
      a.frame.post(
          () -> {
            if (!a.isFinishing() && !a.isDestroyed()) a.tasks.ready();
          });
    return true;
  }
}
