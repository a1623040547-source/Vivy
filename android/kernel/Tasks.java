package app.vivy.android;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;
import org.json.*;

final class Tasks {
  final Main a;
  PromptCache cache;
  ResearchRoute.Evidence researchRoute;
  final TaskQueue queue;

  Tasks(Main a) {
    this.a = a;
    this.queue = new TaskQueue(a);
  }

  void finishTask(String result) {
    a.skills.cancel(a.thread);
    a.requests.stopEngine(a.thread);
    TaskActivity.finish(a, result);
    a.knowledge.cancel();
    a.bridge.authorization.cancel();
    a.bridge.ui.cancel();
    a.images.cancel();
    a.running = false;
    a.gateway.endTurn();
    a.attachments.endTurn();
    try {
      if ("Cancelled".equals(result) && a.task.optBoolean("replying")) a.dialogue.clear();
      if (!a.task.has("projectId")) a.scheduler.finish(result);
      a.task.put("status", result).put("result", a.evidence);
      String review=null;
      a.versions.db.beginTransaction();
      try {
        Schedules.INSTANCE.result(a.versions.db,a.task,result);
        TurnStore.record(a.versions,a.thread,a.task,a.versions.get("draft",""));
        a.versions.put("task", a.task.toString());
        TaskGoals.save(a, result);
        review=RoomReview.settle(a,result);
        a.versions.db.setTransactionSuccessful();
      } finally {
        a.versions.db.endTransaction();
      }
      if(review!=null)try { RoomExecution.INSTANCE.restore(a,review); }
      catch(Exception unavailable){ /* The committed lease is restored on restart. */ }
      if(a.task.has("roomOrigin") && !a.task.optBoolean("roomForeground"))RoomThreads.changed();
      int seq = TurnStore.seq(a.task);
      if (seq>0 && a.live!=null && a.thread.equals(a.task.optString("thread")))
        a.live.loadActivities(seq,seq);
      a.sessions.changed();
      TaskHistory.record(a.versions.db, a.thread, a.task);
      TaskNotifications.afterSave(a,a.thread,a.task,result);
      TaskWidget.refresh(a);
      queue.afterTurn();
      // Bounded process history, independent of prompts and document contents.
      JSONArray journal = new JSONArray(a.versions.get("journal", "[]"));
      JSONArray actions = a.task.optJSONArray("actions");
      if (actions != null && (actions.length() > 0 || a.task.has("callReport"))) {
        JSONObject record =
            new JSONObject()
                .put("status", result)
                .put(
                    "last",
                    actions.length() == 0 ? "request" : actions.optString(actions.length() - 1))
                .put("call", a.task.optJSONObject("callReport"))
                .put("recovered", a.task.optJSONObject("lastRecovery"))
                .put("decisions", a.steps)
                .put("native", a.buildsApk())
                .put(
                    "checked",
                    a.task.has("verification")
                        && a.task.getJSONObject("verification").optBoolean("passed")
                        && !a.task.getJSONObject("verification").optBoolean("requiresInstall")
                        && a.outcomes.notice().isEmpty());
        journal.put(record);
        while (journal.length() > 4) journal.remove(0);
        a.versions.put("journal", journal.toString());
      }
    } catch (Exception failure) {
      a.message("Could not save task progress.");
    }
  }

  void cancel() {
    a.skills.cancel(a.thread);
    if (a.workspaces.busy()) a.workspaces.reset();
    a.executor.cancel();
    a.requests.cancelCurrent();
    if (a.local != null) a.local.cancel();
    a.documents.cancel();
    a.bridge.authorization.cancel();
    a.bridge.ui.cancel();
    a.images.cancel();
    a.knowledge.cancel();
    a.generation++;
    a.projectBuild.stopInstall();
    if (a.running) {
      try { a.task.put("userStopped", true); } catch (JSONException ignored) {}
      finishTask("Cancelled");
    }
    a.busy = false;
    javax.net.ssl.HttpsURLConnection conn = a.gateway.connection;
    if (conn != null) new Thread(conn::disconnect).start();
    if (a.live != null) a.live.event("cancel", true);
    if (a.hasCandidate()) {
      a.clearCandidate();
    }
  }

  // Repairs share the originating task's remaining decision budget.
  void repair() {
    if (!a.authorized
        || !a.gateway.ready()
        || a.task.optBoolean("manual")
        || a.steps >= a.task.optInt("limit")
        || !a.thread.equals(a.task.optString("thread"))) {
      finishTask("Interrupted");
      return;
    }
    launch(a.task.optString("requirement"), true, true);
  }

  private String queued, setupAssignment;

  void beginSetup(String summary,String assignment) {
    if (!a.agent.checked() || !a.live.checked) {
      queued=summary;
      setupAssignment=assignment;
    } else begin(summary,assignment,false);
  }
  String recreation;

  void changeThread() {
    a.attachments.detach();
    a.gateway.endTurn();
    queued = null;
    setupAssignment = null;
    cache = null;
    a.steps = 0;
    a.authorized = false;
  }

  void ready() {
    String pending = recreation;
    recreation = null;
    if (a.requests.onScreenReady() || UpgradeJournal.resume(a) || a.requests.recoverBuild()) return;
    if (a.live!=null && !a.live.getArriving().isEmpty() && (!a.gateway.ready() || a.task.length()!=0))
      a.live.setArriving("");
    if(queued==null && !a.running && !a.busy && a.task.length()==0 && a.gateway.ready()) {
      try {
        JSONObject link=new JSONObject(a.versions.get("workspace.link","{}"));
        if(link.has("request") && a.thread.equals(a.versions.get("context.id","")) && a.sessions.count()==0) {
          String request=link.getString("request");
          if(a.space.target().optBoolean("unavailable"))throw new IOException();
          begin(request);
          return;
        }
      } catch(Exception invalid){a.live.setArriving("");a.message("Workspace unavailable");return;}
    }
    if(queued==null && !a.running && !a.busy && !a.hasCandidate() && a.gateway.ready()) {
      try {
        if(a.recoveryThread==null && UpgradeJournal.claim(a)) {
          a.authorized=true;
          launch(a.task.getString("requirement"),true,false);
          return;
        }
      }catch(Exception unavailable){a.message("Cannot reopen update receipt");}
    }
    if (queued == null && RoutineProgress.Companion.pending(a.task)) {
      try { RoutineProgress.Companion.recover(a); } catch (Exception ignored) { /* Keep explicit recovery. */ }
    }
    if (queued == null && a.requests.restoring(pending) && a.gateway.ready()) {
      resumeTurn(a.task.optString("taskId"));
      return;
    }
    if (queued != null) {
      String text = queued;
      queued = null;
      String assignment=setupAssignment;
      setupAssignment=null;
      begin(text,assignment,false);
      return;
    }
    queue.ready();

  }

  void tested() {
    if (UpgradeJournal.tested(a)) return;
    try {
      boolean audit = a.task.optBoolean("auditing");
      a.task.remove("auditing");
      a.task.remove("reviewPending");
      JSONObject result =
          new JSONObject()
              .put("passed", a.valid)
              .put(
                  "stage",
                  audit
                      ? "projectAudit"
                      : a.buildsApk() ? "nativeBuild" : "runtimePreview")
              .put("requiresInstall", a.builder.ready != null)
              .put("targetTested", !a.buildsApk() && a.valid)
              .put("foregroundChecked", audit && a.valid)
              .put("externalEffectsTested", false)
              .put("coverage", a.verification.details())
              .put("evidence", a.evidence)
              .put("changes", a.versions.changes());
      if (a.builder.unsignedBytes > 0) {
        long bytes = a.builder.unsignedBytes;
        a.builder.unsignedBytes = 0;
        result.put("stage","compileOnly").put("compilation",a.builder.capabilities().json()
            .put("compiled",true).put("signed",false).put("installable",false).put("unsignedBytes",bytes));
      }
      if (audit) {
        try {
          a.verification.reviewed(result);
        } catch (IllegalArgumentException | IllegalStateException rejected) {
          result.put("passed",false).put("evidence",rejected.getMessage()).put("trialResolved",false);
        }
      }
      a.task.put("verification", result);
      a.versions.put("task", a.task.toString());
      if (Distribution.tested(a) || a.workspaces.tested()) return;
      if (audit) a.clearCandidate();
      a.agent.event(audit ? "audited" : "tested", result);
    } catch (Exception e) {
      cancel();
    }
  }

  boolean busyForMessage() {
    return a.running || a.busy || a.hasCandidate() || a.workspaces.busy() || a.attachments.selecting();
  }

  void begin(String requirement) {
    begin(requirement, null, false);
  }

  void begin(String requirement, String assignment, boolean note) {
    // The room retains its own draft until accepted. Never enqueue its visible text alone.
    if (assignment != null && (!a.agent.checked() || !a.live.checked || !a.gateway.ready())) return;
    if (!a.agent.checked() || !a.live.checked) {
      queued = requirement;
      return;
    }
    if (!a.agent.fault().isEmpty()) {
      a.message("The agent failed to start. Open recovery.");
      return;
    }
    if (busyForMessage()) return;
    if (requirement.trim().isEmpty() || requirement.length() > 4000) return;
    boolean zh = "zh".equals(a.getResources().getConfiguration().getLocales().get(0).getLanguage());
    String project = selectedProject();
    if (project == null) return;
    // Explicit local transactions use the same tools and checks without a model round trip.
    if (assignment == null && project.isEmpty() && !a.attachments.hasPending()
        && (Distribution.requested(requirement) || PlatformExecutor.requested(requirement))) {
      if (a.workspaces.editing() != null || (!Distribution.exportsDraft(requirement)
          && a.versions.changes().length() > 0)) {
        if (AppIdentity.diagnostic(requirement)) {
          a.message(a.builder.capabilities().report(zh));
          return;
        }
        a.message(zh ? "已有草稿。请先处理草稿，或在新会话构建当前版本。" :
            "Draft preserved. Build the active version in a new chat.");
        return;
      }
      launch(requirement, false);
      return;
    }
    if (!note && requirement.startsWith("/local ")) {
      if (!project.isEmpty()) {
        a.message(
            zh
                ? "请用普通消息描述项目修改。此处无法执行 Vivy 本身的本地命令。"
                : "Describe the project change in a message. Vivy commands are unavailable in this"
                    + " chat.");
        return;
      }
      if (a.attachments.hasPending()) {
        a.message("Remove the attachment before a local edit.");
        return;
      }
      launch(requirement, false);
      return;
    }
    if (!a.gateway.ready()) {
      a.connections.show(() -> begin(requirement));
      return;
    }
    a.authorized = true;
    a.attachments.confirmSend(requirement, () -> launch(requirement, false, false, null, null, 0, assignment, note));
  }

  void executePlan(String job, int seq) {
    boolean zh = a.outcomes.chinese();
    if (busyForMessage() || a.live == null || !a.live.checked || a.agent == null || !a.agent.checked()
        || !a.agent.fault().isEmpty() || !a.live.current() || a.sessions.count()!=seq
        || !PlanHandoff.available(a.task, a.thread, job, seq)) return;
    if (!a.live.getDraft().isEmpty() || a.attachments.hasPending() || a.attachments.awaitingRequest()
        || !queue.entries().isEmpty()) {
      a.message(zh ? "请先处理草稿、附件或排队消息。" : "Finish the draft, attachments or queue first.");
      return;
    }
    if (!a.gateway.ready()) {
      a.connections.show(() -> executePlan(job,seq));
      return;
    }
    String project = selectedProject();
    if (project == null) return;
    try {
      if (!project.equals(a.task.optString("projectId"))
          || !a.space.target().getString("id").equals(a.task.getString("targetId"))
          || a.task.getLong("base") != a.versions.id || a.workspaces.editing()!=null) {
        a.message(zh ? "工作区已变化，请先更新计划。" : "The workspace changed. Revise the plan first.");
        return;
      }
      a.authorized = true;
      launch(zh ? "执行这份计划。" : "Execute this plan.", false, false, null, null, seq);
    } catch (Exception stale) {
      a.message(zh ? "计划已失效，请重新规划。" : "This plan is no longer current.");
    }
  }

  void resumeTurn(String job) {
    resumeTurn(job, null);
  }

  void resumeTurn(String job, String retryEffort) {
    if (a.running || a.busy || a.hasCandidate() || a.workspaces.busy() || job.isEmpty()) return;
    boolean zh = "zh".equals(a.getResources().getConfiguration().getLocales().get(0).getLanguage());
    if (a.attachments.hasPending() || a.attachments.selecting() || a.attachments.awaitingRequest()) {
      a.message(zh ? "请先处理输入框中的附件，继续时不会自动发送。" :
          "Remove pending attachments before resuming. They will not be sent automatically.");
      return;
    }
    if (a.agent==null || !a.agent.checked() || !a.live.checked || !a.agent.fault().isEmpty()) {
      a.message(zh ? "请等助手启动后再继续。" : "Wait for the agent to start before resuming.");
      return;
    }
    if (!a.gateway.ready()) {
      String thread = a.thread;
      a.connections.show(() -> { if (thread.equals(a.thread)) resumeTurn(job, retryEffort); });
      return;
    }
    String project = selectedProject();
    if (project == null) return;
    try {
      if (retryEffort != null && !retryEffort.equals(a.sessions.effort())) return;
      JSONObject saved = TurnStore.restore(a,job,project);
      // An explicit retry can also upgrade an older checkpoint that predates room roles.
      if (a.agentPersona != null && saved.optBoolean("roomForeground") && !saved.has("roomReceipt")
          && saved.getString("roomOwner").equals(a.agentScope) && saved.getString("roomOrigin").equals(a.agentOrigin))
        saved.put("roomPersona", a.agentPersona);
      if (retryEffort != null) {
        JSONArray rows = saved.getJSONArray("activity");
        JSONObject end = rows.optJSONObject(rows.length() - 1);
        JSONObject failure = end == null ? null : end.optJSONObject("failure");
        if (failure == null || !"effort_unavailable".equals(failure.optString("code"))) return;
        saved.put("effort", retryEffort).put("effortProfile", a.gateway.profileKey());
      }
      a.task = saved;
      a.authorized = true;
      launch(saved.getString("requirement"),true,false);
    } catch (Exception stale) {
      a.message(zh ? "这轮任务的工作区已变化，请先回到原来的项目和草稿。" :
          "Return to this turn’s original project and draft before resuming.");
    }
  }

  private String selectedProject() {
    try {
      if (a.space.target().optBoolean("unavailable")) throw new IOException();
      JSONObject info = a.space.projectInfo();
      if (info.length() == 0) return "";
      if (!info.optBoolean("unavailable") && !info.optString("id").isEmpty())
        return info.getString("id");
    } catch (Exception ignored) {
      // Missing workspace access must never redirect a project edit to Vivy.
    }
    boolean zh = "zh".equals(a.getResources().getConfiguration().getLocales().get(0).getLanguage());
    a.message(zh ? "请在工作空间中重新连接此项目。" : "Reconnect this project in Workspace.");
    return null;
  }

  boolean beginRoom(RoomOrders.Order o,android.app.job.JobParameters lease) throws Exception {
    if (!RoomExecution.INSTANCE.owns(a,o,lease) || busyForMessage() || a.attachments.hasPending()
        || a.tasks.queue.getSaving() || !a.tasks.queue.entries().isEmpty()
        || !a.live.getDraft().isEmpty() || a.sessions.planning() || !a.agent.fault().isEmpty()
        || a.task.length()!=0 || a.sessions.count()!=0) return false;
    JSONObject source=new JSONObject(o.source);
    String correction=source.optString("correction"), assignment=source.optString("assignment");
    String request=o.goal+(correction.isBlank()?"":"\n"+correction)
        +(assignment.isBlank()?"":"\n"+assignment);
    a.authorized=true;
    try {
      launch(o.goal,false,false,null,null,0,request,source.optBoolean("note"),o,lease);
      return a.running && o.job.equals(a.task.optString("taskId"));
    } finally { if (!a.running) a.authorized=false; }
  }

  private void launch(String requirement, boolean resume) {
    launch(requirement, resume, false);
  }

  void launchQueued(TaskQueue.Entry row) {
    a.authorized = true;
    launch(row.getText(), false, false, row);
  }

  private void launch(String requirement, boolean resume, boolean repair) {
    launch(requirement, resume, repair, null);
  }

  // Only a user-reviewed local source import may enter this path. Chat text cannot supply edits.
  void installSkill(SkillImport reviewed) throws Exception {
    if (!a.access.full() || !WorkspacePath.HOST.equals(a.space.target().getString("path")))
      throw new SkillImport.Conflict("root");
    if (busyForMessage() || !queue.entries().isEmpty() || a.attachments.hasPending()
        || a.live == null || !a.live.getDraft().trim().isEmpty() || !a.sessions.available()
        || !a.agent.fault().isEmpty() || a.workspaces.editing() != null
        || a.versions.changes().length() != 0 || a.sessions.planning())
      throw new SkillImport.Conflict("busy");
    a.pages.clear();
    launch("/build", false, false, null, reviewed);
  }

  private void launch(String requirement, boolean resume, boolean repair, TaskQueue.Entry entry) {
    launch(requirement, resume, repair, entry, null);
  }

  private void launch(String requirement, boolean resume, boolean repair, TaskQueue.Entry entry,
                      SkillImport reviewed) {
    launch(requirement, resume, repair, entry, reviewed, 0);
  }

  private void launch(String requirement, boolean resume, boolean repair, TaskQueue.Entry entry,
                      SkillImport reviewed, int executionPlanSeq) {
    launch(requirement, resume, repair, entry, reviewed, executionPlanSeq, null, false);
  }

  private void launch(String requirement, boolean resume, boolean repair, TaskQueue.Entry entry,
                      SkillImport reviewed, int executionPlanSeq, String assignment, boolean note) {
    launch(requirement,resume,repair,entry,reviewed,executionPlanSeq,assignment,note,null,null);
  }

  private void launch(String requirement, boolean resume, boolean repair, TaskQueue.Entry entry,
                      SkillImport reviewed, int executionPlanSeq, String assignment, boolean note,
                      RoomOrders.Order order, android.app.job.JobParameters lease) {
    if (a.busy || a.running || a.hasCandidate()) return;
    try {
      String project = selectedProject();
      if (project == null) return;
      boolean delivery = assignment == null && entry == null && project.isEmpty() && !resume && !a.attachments.hasPending()
          && (Distribution.requested(requirement) || PlatformExecutor.requested(requirement));
      boolean manual = order==null && ((!note && requirement.startsWith("/local ")) || delivery);
      String targetId = a.space.target().getString("id");
      if (resume && a.task.has("roomOrigin") && !RoomExecution.INSTANCE.resumable(a,a.task)) return;
      if ((resume && (!project.equals(a.task.optString("projectId"))
              || !targetId.equals(a.task.optString("targetId",targetId))))
          || (!project.isEmpty() && (manual || a.versions.changes().length() != 0))) {
        a.message("The project changed. Start a new request in the intended chat.");
        return;
      }
      if (!manual && !repair) a.gateway.beginTurn();
      // A switch can commit between the queue check and beginTurn. Never
      // claim the row or its attachments against a different pinned account.
      if (entry != null && !queue.matchesConnection(entry)) {
        a.gateway.endTurn();
        a.authorized = false;
        a.message(a.outcomes.chinese() ? "请恢复原模型连接后继续队列" : "Restore the original connection to run this queue");
        return;
      }
      // Re-selecting the same sealed destination can change its ciphertext.
      if (resume && !manual && !repair && a.task.has("roomOrigin") && a.task.optBoolean("readOnly")
          && !a.task.optString("effort").isEmpty()) {
        if (!RoomExecution.INSTANCE.resumable(a,a.task)) { a.gateway.endTurn(); return; }
        a.task.put("effortProfile",a.gateway.profileKey());
      }
      researchRoute=null;
      cache = manual ? new PromptCache("https://localhost", "offline") : a.gateway.promptCache();
      JSONObject dialogue = null, previous = null;
      boolean continuing = false;
      String inheritedDraft = null;
      boolean sameChat =
          a.thread.equals(a.task.optString("thread"))
              && project.equals(a.task.optString("projectId"));
      JSONObject proposal = !manual && sameChat ? a.task.optJSONObject("nextPlan") : null;
      if (!resume) {
        if (delivery && Distribution.exportsDraft(requirement)) {
          previous = a.scheduler.reference();
          if (!sameChat || !"Draft saved".equals(a.task.optString("status")) ||
              previous == null || previous.optBoolean("planning") || previous.optBoolean("cancelled") ||
              !a.task.optString("originTaskId",a.task.optString("taskId")).equals(previous.optString("taskId")) ||
              previous.has("merge") || a.task.has("merge") || a.task.has("mergeHead")) {
            a.message(a.outcomes.chinese() ? "当前会话没有可导出的同版本草稿。" :
                "No matching draft for this chat and installed revision.");
            return;
          }
          previous = WorkspaceLedger.rebase(a.versions, previous);
        } else if (project.isEmpty()) previous = a.workspaces.selected();
        continuing = previous != null;
        if (!continuing && !manual && project.equals(a.task.optString("projectId")))
          dialogue = a.dialogue.reply(requirement);
        if (project.isEmpty() && !continuing) {
          boolean savedHere = !manual && sameChat && a.task.optLong("base",-1)==a.versions.id
              && targetId.equals(a.task.optString("targetId")) && a.versions.changes().length()>0
              && ("Draft saved".equals(a.task.optString("status")) || "Transferred".equals(a.task.optString("status"))
                  || (a.task.has("inheritedDraft") && Distribution.revision(a).equals(a.task.optString("inheritedDraft"))));
          // A failed question or declined action must not erase an unchanged saved draft.
          // Carry its identity only. Every delivery still requires a new operation snapshot.
          if (savedHere) inheritedDraft = Distribution.revision(a);
          if (!savedHere && (dialogue == null || dialogue.optBoolean("stale")))
            a.versions.resetDraftToLive();
          else a.versions.load();
        }
        JSONObject gitReview=!manual && entry==null && !continuing && sameChat && project.isEmpty()
            && WorkspacePath.HOST.equals(targetId) && !a.attachments.hasPending() && a.task.has("gitDraft")
            ? GitDraft.carry(a.task,a.thread,a.versions.id,Distribution.revision(a)) : null;
        // A note is content, never an instruction to release or set an installation hold.
        boolean held=InstallScope.begin(a.task,sameChat && targetId.equals(a.task.optString("targetId")),
            a.sessions.count()==0 ? new JSONObject(a.versions.get("workspace.link","{}")) : null,manual || note,requirement);
        if(order!=null && new JSONObject(order.source).optBoolean("installExcluded"))held=true;
        a.task =
            new JSONObject()
                .put("installExcluded",held)
                .put("inheritedDraft",inheritedDraft)
                .put("gitReview",gitReview)
                .put("thread", a.thread)
                .put("base", a.versions.id)
                .put("taskId", order!=null ? order.job : entry == null ? java.util.UUID.randomUUID().toString() : entry.getId())
                .put("requirement", requirement)
                .put("modelAssignment", assignment)
                .put("effort",entry == null ? a.sessions.effort() : entry.getEffort())
                .put("effortProfile",a.gateway.profileKey())
                .put("planMode", executionPlanSeq == 0 && !manual && (entry == null ? a.sessions.planning() : entry.getPlan()))
                .put("historyEnd", a.sessions.count())
                .put("targetId",targetId)
                .put("skillBindings", a.skills.getLibrary().bindings())
                .put("deliveryUnattempted", true)
                .put("turnProposal", proposal)
                .put("turnDialogue", dialogue)
                .put("replying", dialogue != null)
                .put("pending", dialogue == null ? "" : dialogue.optString("goal"))
                .put("actions", new JSONArray());
        if (a.agentScope!=null && a.agentOrigin!=null && order==null)
          a.task.put("roomForeground",true).put("roomOwner",a.agentScope)
              .put("roomTarget",a.agentTarget).put("documentReply",a.agentReply)
              .put("roomPersona",a.agentPersona).put("roomOrigin",a.agentOrigin).put("roomEpoch",a.access.epoch())
              .put("roomProfile",Schedules.INSTANCE.foregroundProfile(a.gateway));
        if(a.agentReceipt!=null && a.task.optBoolean("roomForeground"))
          a.task.put("roomReceipt",a.agentReceipt);
        if (order!=null && RoomOrders.research(order)) {
          a.task.put("readOnly",true).put("installExcluded",true).put("planMode",false);
          JSONObject binding=new JSONObject(order.source);
          if(binding.has("reviewOf")) a.task.put("reviewPath",binding.getString("reviewPath"));
          a.task.put("effort",ResearchRoute.workerEffort(new JSONObject(order.source),
              a.task.getString("effort")));
        }
        if (order!=null) a.task.put("roomOwner",order.room)
            .put("roomOrigin",order.origin);
        if(order!=null && !RoomOrders.research(order)){
          JSONObject binding=new JSONObject(order.source);
          JSONObject mount=binding.optJSONObject("sourceMount");
          JSONObject target=new JSONObject(order.target);
          if(mount!=null && mount.getString("id").equals(target.getString("id"))
              && mount.getString("path").equals(target.getString("path")))
            a.task.put("documentReply",binding.optJSONObject("documentReply"));
        }
        if (order!=null) {
          JSONObject origin=new JSONObject(order.source);
          a.task.put("sourcePage",origin.optJSONObject("sourcePage"));
        } else if (a.recoveryThread==null || a.task.optBoolean("roomForeground")) {
          JSONObject mount=a.task.optJSONObject("roomTarget");
          a.task.put("sourcePage",ChatOrigin.page(a.task.optString("roomOwner"),a.thread,
              mount==null?a.task.optString("targetId"):mount.optString("id")));
        }
        if (executionPlanSeq != 0) a.task.put("executionPlanSeq",executionPlanSeq);
        if (note) a.task.put("localReviewJob",a.task.getString("taskId"));
        if(order!=null && RoomOrders.research(order) && !a.task.has("reviewPath") && !project.isEmpty() && !a.attachments.hasPending()
            && a.task.optString("effort").isEmpty())
          researchRoute=ResearchEvaluation.INSTANCE.opted(a,a.gateway.profileKey())
              ? ResearchRoute.enabled(a.gateway.profileKey(),SystemClock.elapsedRealtime()) : null;
        if (!project.isEmpty()) a.task.put("projectId", project);
        else if (!manual) {
          JSONObject prior = TaskGoals.pending(a);
          if (prior != null && "delivery".equals(prior.optString("kind")))
            a.task.put("deliveryOrigin",prior);
        }
        a.task.put("objective", manual && !delivery ? "" : requirement);
        if (continuing) {
          a.task.put("startedOnDraft", previous.has("draft") || previous.has("revision"));
          a.scheduler.mount(previous);
          if (previous.optBoolean("feedback")) {
            if (manual) a.workspaces.unselect();
            else a.task.put("selectedDraft", true);
          }
        }
        if (dialogue != null) WorkspaceLedger.inherit(a.task, dialogue);
        if (dialogue != null)
          a.task
              .put(
                  "objective",
                  dialogue.optString("objective", dialogue.optString("goal")) + "\n" + requirement)
              .put("contracts", dialogue.optJSONArray("contracts"));
        if (dialogue != null && !dialogue.optString("taskId").isEmpty())
          a.task.put("originTaskId", dialogue.getString("taskId"));
      }
      boolean roomRetry=resume && a.task.has("roomOrigin") && !a.task.optBoolean("roomForeground");
      JSONObject original=a.task;
      if(roomRetry)a.task=new JSONObject(original.toString());
      boolean afterInstall=resume && a.task.has("installedReceipt") && a.task.optBoolean("reviewInstalled");
      // The stored claim remains pending until the first model dispatch is ready.
      if(!afterInstall)a.task.remove("reviewInstalled");
      if (resume) SkillScope.resume(a.task, a.skills.getLibrary().bindings());
      boolean interrupted = resume && !repair && !afterInstall;
      // Dispatch-only. Do not copy a correction into the saved requirement or another task.
      if (interrupted && !a.task.has("roomOwner") && !a.task.has("scheduledBy"))
        a.task.put("resumeInput", true);
      else a.task.remove("resumeInput");
      boolean retryUpdate = interrupted && TurnStore.pausedUpdate(a.task);
      boolean chain = interrupted && RoutineProgress.Companion.pending(a.task);
      String interruptedStatus = a.task.optString("status");
      JSONObject previousChecks = interrupted ? a.scheduler.previousChecks() : null;
      if (!repair) {
        a.steps = 0;
        // A user-set ceiling is absolute. Otherwise each new observation or
        // persisted change can renew the inactivity allowance for this run.
        int ceiling = a.settings.limit();
        int window = ceiling == 0 ? 30 : 0;
        a.task.put("idleWindow", window).put("limit", window + ceiling);
        a.task.remove("seconds");
      }
      a.task.remove("cache");
      if (resume && !repair) {
        a.task.put("steps", 0).put("actions", new JSONArray());
        for (String k :
            new String[] {
              "userStopped",
              "verification",
              "checks",
              "selectors",
              "requestLiveChecks",
              "retryContextStep",
              "contextRetryCount",
              "modelRetries",
              "callReport",
              "lastRecovery"
            }) a.task.remove(k);
      }
      a.task.put("status", "Running").put("manual", manual);
      if (manual) a.task.put("checkpoint", new JSONObject().put("goal", "Local edit"));
      if(roomRetry){
        boolean claimed=false;
        try {
          String snapshot=a.task.toString();
          claimed=new RoomOrders(a.versions.db).claimRetry(a.thread,a.task.getString("taskId"),
              () -> a.versions.put("task",snapshot));
        } finally {
          if(!claimed){
            a.task=original;
            a.authorized=false;
            a.gateway.endTurn();
          }
        }
        if(!claimed)return;
      } else if (resume && a.task.optBoolean("roomForeground")) {
        // A retry reuses its original message, so Sessions.append will not
        // publish a new running receipt. Commit both views before dispatch.
        Versions v=a.versions;
        v.db.beginTransactionNonExclusive();
        try {
          v.put("task",a.task.toString());
          TurnStore.status(v.db,a.thread,a.task.getString("taskId"),"Running");
          v.db.setTransactionSuccessful();
        } finally { v.db.endTransaction(); }
      } else if (resume || (manual && !delivery)) a.versions.put("task", a.task.toString());
      a.generation++;
      a.running = true;
      if (resume) TaskWidget.refresh(a);
      a.evidence = "Unchecked";
      if (retryUpdate) {
        a.live.event("resumed", true);
        try {
          if (!a.task.getJSONObject("distributionPin").getString("installed").equals(Distribution.identity(a))
              || !a.task.getString("deliveryRevision").equals(Distribution.revision(a))
              || a.task.getLong("base")!=a.versions.id) throw new SecurityException();
          Distribution.begin(a);
        } catch (Exception stale) {
          a.builder.pause(a.outcomes.chinese() ? "无法继续这次更新，草稿已保留。" :
              "Cannot resume this update. Draft saved.");
        }
        return;
      }
      if (delivery) {
        // Sessions and TurnStore both verify the original user row verbatim.
        if (reviewed != null) a.task.put("requirement",
            reviewed.id.isEmpty() ? (a.outcomes.chinese() ? "恢复 " : "Restore ") + reviewed.name : (a.outcomes.chinese() ? "导入技能 " : "Import Skill ") + reviewed.id + " · " + reviewed.version);
        a.live.event("begin", a.task.getString("requirement"));
        try {
          if (PlatformExecutor.requested(requirement)) {
            a.task.put("checkpoint", new JSONObject().put("goal", "Skill execution"));
            a.versions.put("task",a.task.toString());
            a.executor.manual(requirement);
            return;
          }
          a.task.put("distributionTarget", AppIdentity.VIVY);
          if (!AppIdentity.diagnostic(requirement)) TaskGoals.bind(a, "Build " + AppIdentity.LABEL, "delivery", "");
          Distribution.begin(a, reviewed);
        } catch (Exception error) {
          Distribution.stop(a, a.outcomes.chinese() ? "无法完成本次构建，已保留当前版本。" :
              "The build could not proceed. Current version retained.");
        }
        return;
      }
      JSONObject start =
          new JSONObject()
              .put("requirement", requirement)
              .put("readOnly",a.task.optBoolean("readOnly"))
              .put("researchOnly",a.task.optBoolean("readOnly") && a.task.has("roomOwner"))
              .put("pending", a.task.optString("pending"))
              .put("steps", a.steps)
              .put("historyEnd", a.task.optInt("historyEnd", 0))
              .put("messages", a.sessions.contextWindow(a.task.optInt("historyEnd", 0)))
              .put("proposal", proposal);
      if (a.task.has("merge")) start.put("merge", a.task.getJSONObject("merge"));
      if (continuing && previous.optBoolean("feedback"))
        start.put("feedback", true).put("cardSummary", previous.optString("summary"))
            .put("cardPending", previous.optJSONArray("pendingExternal"))
            .put("cardRoute", previous.optString("previewRoute"));
      if (interrupted) {
        start.put("interrupted",true)
            .put("interruptedStatus",interruptedStatus)
            .put("resumeChain",chain)
            .put("interruptedOp",a.task.optString("inFlightOp"))
            .put("hadMedia",a.task.optBoolean("sentMedia"))
            .put("deliveryUnattempted",a.task.optBoolean("deliveryUnattempted")
                && !a.task.optBoolean("sentMedia") && !a.task.has("distributionTarget"))
            .put("draftQuestion",a.task.optBoolean("draftQuestion"))
            .put("dialogue",a.task.optJSONObject("turnDialogue"))
            .put("proposal",a.task.optJSONObject("turnProposal"))
            .put("previousChecks",previousChecks);
      }
      if (resume && !afterInstall) start.put("checkpoint", a.task.optJSONObject("checkpoint"));
      else if (dialogue != null) start.put("dialogue", dialogue);
      else if (continuing)
        start
            .put("checkpoint", a.task.getJSONObject("checkpoint"))
            .put("continuation", true)
            .put("previousChecks", previous.optJSONObject("previousChecks"));
      else if (!manual && project.isEmpty() && (entry == null ? !a.attachments.hasPending() : entry.getFiles().isEmpty())) {
        JSONObject ref = a.scheduler.reference();
        if (ref != null) {
          a.task.put("offeredDraft",ref.optString("taskId"));
          start.put("unfinished", ref.getJSONObject("checkpoint").optString("goal"));
        }
      }
      if (manual) {
        start.put("manual", requirement.substring(7));
        a.live.event("manual", true);
      } else if (order!=null) {
        boolean accepted=new RoomOrders(a.versions.db).accept(order,a.thread,order.target,
            () -> RoomExecution.INSTANCE.owns(a,order,lease), () -> {
              a.live.event("begin",requirement);
              try {
                RoomExecution.INSTANCE.remember(a,lease,order);
                if(!a.task.optBoolean("readOnly"))RoomReceipts.INSTANCE.arm(a,0,order.job,order.goal,order.room);
                TurnStore.record(a.versions,a.thread,a.task,"");
              }
              catch(Exception failed) { throw new IllegalStateException(failed); }
            });
        if (!accepted) {
          a.running=false;
          a.authorized=false;
          a.gateway.endTurn();
          a.task=new JSONObject();
          a.sessions.restore();
          return;
        }
        RoomThreads.changed();
      } else if (!resume) a.live.event("begin", requirement);
      else a.live.event("resumed", true);
      if (a.task.has("scheduledRoutine"))
        start.put("scheduledRoutine",a.task.getJSONObject("scheduledRoutine"));
      TaskActivity.mark(a, interrupted ? "resume" : repair ? "repair" : "prepare");
      a.agent.event("start", start);
    } catch (Exception e) {
      a.gateway.endTurn();
      cancel();
      a.message("Could not load this request.");
    }
  }

  // The call owner cannot park until this barrier has completed. Cancellation
  // changes generation before its terminal transaction, so a queued snapshot
  // cannot replace the terminal record or another conversation.
  interface Next { void run() throws Exception; }
  void checkpoint(Next next) { checkpoint(next,null); }
  private void checkpoint(Next next, JSONObject delivery) {
    Versions versions = a.versions;
    int generation = a.generation;
    JSONObject task = a.task;
    String snapshot = task.toString();
    a.busy = true;
    a.workspace.execute(() -> {
      boolean saved = false;
      try {
        // The task row owns the outbox until the model-wait slot has it. A crash
        // between these commits leaves two copies of the same immutable receipt.
        if(delivery!=null) {
          if(a.generation!=generation || !a.running)return;
          String key=delivery.getString("token"), marker=SkillDelivery.PREFIX+delivery;
          var waits=a.getSharedPreferences("native_wait",0);
          String old=waits.getString(key,"");
          if(!old.isEmpty() && !old.equals(marker))throw new IOException("Model wait changed");
          if(old.isEmpty() && !waits.edit().putString(key,marker).commit())throw new IOException();
        }
        versions.db.beginTransactionNonExclusive();
        try {
          if (a.generation != generation || !a.running) return;
          versions.put("task", snapshot);
          versions.db.setTransactionSuccessful();
        } finally { versions.db.endTransaction(); }
        saved = true;
      } catch (Exception failure) { /* Never dispatch without a durable checkpoint. */ }
      boolean committed = saved;
      a.runOnUiThread(() -> {
        if (a.generation != generation || !a.running || a.task != task || a.isDestroyed()) return;
        try {
          if (!committed) throw new IOException();
          if (task.optBoolean("roomForeground") && a.steps==1)
            SessionLog.of(a).event("dispatch","ok","","room_snapshot",0,0,0,0);
          next.run();
        } catch (Exception failure) {
          a.busy = false;
          finishTask("Interrupted");
          a.live.event("failed", "Could not commit the task checkpoint or start the next step.");
        }
      });
    });
  }

  void request(int step, JSONObject checkpoint, String observation, JSONArray extensions, boolean inspect) throws Exception {
    // A worker retry must not submit a second billable request for the same step.
    if(step==a.steps && step>0 && a.running)return;
    if(step!=a.steps+1)throw new IOException();
    int window = a.task.optInt("idleWindow");
    int limit = a.task.optInt("limit", 30);
    JSONObject budget = checkpoint.optJSONObject("budget");
    // Only the worker's receipt for this completed decision may advance the
    // window. A transport retry does not enter this method.
    if (window > 0 && a.steps > 0 && budget != null
        && budget.optInt("progressStep") == a.steps)
      limit = a.steps + window;
    if (!a.running || a.busy || a.steps >= limit) throw new IOException();
    int g = a.generation;
    if (checkpoint.toString().length() > 22000) throw new IOException();
    Images.Attachment attachment = a.bridge.ui.take(g);
    if (attachment != null && !attachment.rendered) a.task.put("sentMedia", true);
    a.steps++;
    if (a.task.optBoolean("selectedDraft") && !a.task.optBoolean("draftQuestion")) {
      a.workspaces.unselect();
      a.task.remove("selectedDraft");
    }
    a.task.remove("inFlightOp");
    a.task.put("steps", a.steps).put("limit", limit).put("checkpoint", checkpoint);
    TaskGoals.checkpoint(a, checkpoint);
    if (!a.task.has("projectId") && step==1 && !checkpoint.optString("acceptanceParent").isEmpty()) {
      JSONObject prior=AcceptanceLedger.current(a);
      if (prior!=null && prior.optString("id").equals(checkpoint.optString("acceptanceParent")))
        a.task.put("acceptanceParent",prior.getString("id"));
    }
    JSONObject skill=a.task.optJSONObject("skillCall");
    JSONObject delivery=skill==null ? null : skill.optJSONObject("outbox");
    if(delivery!=null)skill.remove("outbox");
    checkpoint(() -> a.requests.start(attachment, observation, extensions, inspect),delivery);
  }
}
