package app.vivy.android;

import android.database.Cursor;
import org.json.JSONArray;
import org.json.JSONObject;

/** Native tools share the same durable orders, identities and Android leases as application rooms. */
final class BackgroundWork {
  // A receipt cannot confer authority. Bind any follow-up to the current assignment and its live project.
  static JSONObject planned(Main a,String owner,String job) throws Exception {
    RoomOrders orders=new RoomOrders(a.versions.db);
    RoomOrders.Order before=orders.byJob(job);
    if(before==null || !owner.equals(before.room) || !"accepted".equals(before.state)
        || !"Completed".equals(orders.result(before)) || orders.successor(job)!=null
        || RoomOrders.research(before) || orders.reviewer(job))return null;
    JSONObject plan=new JSONObject(before.source);
    if(plan.has("continuedFrom") || !a.access.automatic())return null;
    try(Cursor c=a.versions.db.rawQuery("SELECT v FROM chat_state WHERE thread=? AND k='task'",new String[]{before.thread})){
      if(!c.moveToFirst())return null;
      JSONObject state=new JSONObject(c.getString(0));
      if(!job.equals(state.optString("taskId")) || state.optBoolean("userStopped")
          || !RoomExecution.INSTANCE.resumable(a,state))return null;
    }
    boolean fixed=plan.has("nextGoal");
    JSONObject base=new JSONObject(before.target);
    if(!fixed){
      if(!base.getString("path").startsWith("/local/") || plan.has("documentReply") || plan.optBoolean("note")
          || !plan.has("slot") || plan.has("assignment"))return null;
      java.util.List<String> saved=RoomReceipts.INSTANCE.evidence(a,before.thread,0,job,owner,true);
      if(saved==null || !base.getString("id").equals(saved.get(1)) || (saved.size()>2 && !base.getString("revision").equals(saved.get(2)))
          || (saved.size()==4 && saved.get(2).equals(saved.get(3))))return null;
      String revision=saved.size()==2?base.getString("revision"):saved.get(saved.size()-1);
      plan.put("probe",saved.size()==2);
      plan.put("inspectionOnly",saved.size()==3);
      JSONObject live=a.space.resolveRoomTarget(base.getString("path"));
      if(live==null || !saved.get(1).equals(live.opt("id")) || !revision.equals(live.opt("revision")))return null;
      plan.put("progressRevision",revision);
    }
    // Bind recent input to the original role and sending mount. Never infer permission from a worker's prose.
    JSONObject mount=plan.optJSONObject("sourceMount");
    if(mount==null)return null;
    JSONArray updates=new JSONArray();
    try(Cursor c=a.versions.db.rawQuery("SELECT b.origin,b.thread,r.status,b.job,u.startMount,substr(u.body,1,801),m.v "+
        "FROM room_turns b LEFT JOIN turn_runs r ON b.thread=r.thread AND b.seq=r.seq AND b.job=r.job "+
        "LEFT JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user' AND u.startJob=b.job "+
        "LEFT JOIN chat_state m ON m.thread=b.thread AND m.k='room.relation.'||b.job||'.'||? "+
        "WHERE b.scope=? ORDER BY b.rowid DESC LIMIT 12",new String[]{job,owner})){
      while(c.moveToNext()){
        if(job.equals(a.task.optString("roomReceipt")) && a.task.optString("taskId").equals(c.getString(3)))continue;
        if(!"Completed".equals(c.getString(2)) && !"Answered".equals(c.getString(2)))return null;
        if(c.isNull(5))return null;
        if(c.isNull(4) && c.getString(5).startsWith("[Background receipt] job "))continue;
        if(!SessionLog.id(mount.getString("id")).equals(c.getString(4)))return null;
        if(plan.getString("sourceUid").equals(c.getString(0)) && plan.getString("thread").equals(c.getString(1))){
          if(!fixed || updates.length()>0){
            JSONObject review=new JSONObject().put("assignment",before.goal).put("updatesNewestFirst",updates)
                .put(plan.optBoolean("probe")?"uninspectedRevision":plan.optBoolean("inspectionOnly")?"inspectedRevision":"savedRevision",plan.opt("progressRevision")).put("remaining",1);
            plan.put("review",review).put("reviewKey",SessionLog.id(job+review.toString()));
          }
          return plan;
        }
        // A later receipt cannot classify its own authority. Only the live user turn
        // may attach a correction or establish that the message was independent.
        if("independent".equals(c.getString(6)))continue;
        if(!"correction".equals(c.getString(6)) || c.getString(5).length()>800)return null;
        if(updates.length()>=3)return null;
        updates.put(new JSONObject().put("id",c.getString(3)).put("text",c.getString(5)));
      }
    }
    return null;
  }

  private static String remaining(JSONObject step,JSONObject args) throws Exception {
    if(!step.has("review"))return args.length()==1?step.getString("nextGoal"):"";
    if(!step.getString("reviewKey").equals(args.opt("reviewed")))return "";
    String decision=args.optString("decision");
    JSONObject review=step.getJSONObject("review");
    JSONArray updates=review.getJSONArray("updatesNewestFirst");
    String correction="";
    if(updates.length()>0){
      JSONObject row=updates.getJSONObject(0);
      if(!row.getString("id").equals(decision))return "";
      JSONArray ordered=new JSONArray();
      for(int i=updates.length()-1;i>=0;i--){
        String text=updates.getJSONObject(i).getString("text");
        if(text.isBlank())return "";
        ordered.put(text);
      }
      correction=ordered.toString();
    }else if(!(step.optBoolean("probe")?"inspect":"continue").equals(decision))return "";
    if(step.has("nextGoal") && correction.isEmpty())return step.getString("nextGoal");
    String goal=(step.optBoolean("probe")?"Read only. Locate the remaining work and report a verified next step or blocker.\n":
        "Inspect the saved project first. Finish and verify only missing work within this assignment. Do not repeat completed actions.\n")
        +review.getString("assignment")+(correction.isEmpty()?"":"\nUser corrections within scope, oldest first: "+correction);
    return goal.length()<=4000?goal:"";
  }

  static JSONObject call(Main a,String thread,String job,String tool,JSONObject args,JSONObject workspace) throws Exception {
    JSONObject t=a.task;
    long epoch=a.access.epoch();
    boolean room=t.optBoolean("roomForeground");
    if(!a.access.automatic() || !thread.equals(a.thread) || !job.equals(t.getString("taskId"))
        || t.optBoolean("readOnly") || t.optBoolean("draftQuestion") || t.optBoolean("userStopped")
        || (!room && t.has("roomOwner")) || t.optBoolean("planMode"))return error("inactive_source");
    String owner=room?t.getString("roomOwner"):"chat/"+thread;
    String source=room?t.getString("roomOrigin"):job;
    if(source.isBlank() || owner.isBlank())return error("missing_source");
    RoomOrders orders=new RoomOrders(a.versions.db);
    if(tool.equals("task_cancel")){
      String id=args.optString("job");
      if(id.isBlank() || id.length()>128 || args.length()!=1)return error("exact_job_required");
      RoomOrders.Order order=orders.byJob(id);
      if(order==null || !owner.equals(order.room) || orders.reviewer(id) || "forgotten".equals(order.state))
        return error("unknown_job");
      // A stale request must not cancel the next owner of the execution slot.
      java.util.concurrent.FutureTask<String> stop=new java.util.concurrent.FutureTask<>(()->{
        Main main=a.deviceWindow();
        if(main==null || a.isDestroyed() || !a.running || t!=a.task || !thread.equals(a.thread)
            || !a.access.automatic() || a.access.epoch()!=epoch || t.optBoolean("userStopped")
            || !t.optString("roomReceipt").isEmpty())return "inactive_source";
        if("pending".equals(order.state) && orders.cancel(owner,order.origin,id)){
          RoomThreads.changed();
          return "removed_from_queue";
        }
        Main worker=main.roomWorker(order.thread,id);
        if(worker==null || !worker.running)return "no_active_lease";
        if(!order.thread.equals(worker.thread) || !id.equals(worker.task.optString("taskId"))
            || !owner.equals(worker.task.optString("roomOwner"))
            || !order.origin.equals(worker.task.optString("roomOrigin")))return "lease_changed";
        worker.tasks.cancel();
        return "stop_requested";
      });
      a.runOnUiThread(stop);
      String disposition;
      try { disposition=stop.get(5,java.util.concurrent.TimeUnit.SECONDS); }
      catch(java.util.concurrent.TimeoutException timeout){
        stop.cancel(false);
        return error("stop_unconfirmed").put("job",id).put("verifyWith","task_status");
      }
      RoomOrders.Order current=orders.byJob(id);
      if(current==null || !owner.equals(current.room) || "forgotten".equals(current.state))return error("unknown_job");
      JSONObject result=receipt(orders,current).put("operation",disposition);
      if(!"cancelled".equalsIgnoreCase(result.optString("status")))
        result.put("error","stop_unconfirmed").put("verifyWith","task_status");
      return result;
    }
    if(tool.equals("task_status")){
      String id=args.optString("job");
      if(!id.isBlank()){
        JSONObject report=status(a,orders,owner,id);
        if(!args.has("relation") || report.has("error"))return report;
        String relation=args.optString("relation");
        if(!room || t.has("roomReceipt") || t.has("scheduledBy") || !relation.matches("independent|correction|hold"))
          return error("invalid_relation");
        RoomOrders.Order original=orders.byJob(id);
        if(original==null || !owner.equals(original.room) || orders.successor(id)!=null
            || !original.state.matches("pending|accepted") || RoomOrders.research(original))return error("stale_task_version");
        JSONObject binding=new JSONObject(original.source);
        if(!binding.has("sourceMount") || source.equals(binding.optString("sourceUid")) ||
            !binding.getJSONObject("sourceMount").getString("id").equals(t.getJSONObject("roomTarget").getString("id")))
          return error("different_source");
        String key="room.relation."+job+"."+id;
        String sql="hold".equals(relation)?"INSERT OR REPLACE":"INSERT OR IGNORE";
        a.versions.db.execSQL(sql+" INTO chat_state SELECT thread,?,? FROM room_turns WHERE scope=? AND origin=? AND thread=? AND job=?",
            new Object[]{key,relation,owner,source,thread,job});
        try(Cursor c=a.versions.db.rawQuery("SELECT v FROM chat_state WHERE thread=? AND k=?",new String[]{thread,key})){
          if(!c.moveToFirst())return error("inactive_source");
          return report.put("relation",c.getString(0));
        }
      }
      JSONArray rows=new JSONArray();
      try(Cursor c=orders.recent(owner)){
        while(c.moveToNext()){
          RoomOrders.Order order=orders.byJob(c.getString(0));
          if(order==null || !owner.equals(order.room) || "forgotten".equals(order.state))continue;
          JSONObject item=receipt(orders,order);
          // Full lineage and execution references stay available by job.
          for(String key:new String[]{"thread","origin","taskRoot","revises"})item.remove(key);
          rows.put(item);
        }
      }
      return new JSONObject().put("jobs",rows);
    }
    String trigger=t.optString("roomReceipt");
    JSONObject step=null;
    if(!trigger.isEmpty()){
      if(!room || !tool.equals("task_delegate") || !trigger.equals(args.opt("revises")))return error("receipt_scope");
      step=planned(a,owner,trigger);
      if(step==null)return error("follow_up_unavailable");
      String remaining=remaining(step,args);
      if(remaining.isEmpty())return error("review_changed");
      source=step.getString("sourceUid");
      args=new JSONObject().put("slot","next-"+trigger).put("revises",trigger)
          .put("path",new JSONObject(orders.byJob(trigger).target).getString("path")).put("goal",remaining);
      if(step.optBoolean("probe"))args.put("mode","research");
    }
    boolean research="research".equals(args.opt("mode"));
    boolean editReply="edit_reply".equals(args.opt("mode"));
    if(args.has("mode") && !research && !editReply)return error("invalid_mode");
    if(editReply){
      if(!room)return error("missing_room");
      JSONObject boundTarget=t.optJSONObject("roomTarget");
      String bound=NativeTools.replyPath(args,boundTarget,t.optJSONObject("documentReply"),
          boundTarget==null?"":SessionLog.id(boundTarget.optString("id")));
      if(bound.isBlank())return error("invalid_document_target");
      args=new JSONObject(args.toString()).put("path",bound);
    }
    String slot=args.getString("slot").trim(), path=NativeTools.assignmentPath(args), goal=args.optString("goal").trim();
    if("@chat".equals(path)){
      if(research || editReply)return error("invalid_surface_mode");
      path=ChatSource.resolve(t,thread,a.versions.live);
      if(path.isBlank())return error("chat_source_unavailable");
    }
    if(slot.isEmpty() || slot.length()>128)return error("invalid_assignment");
    if(!a.gateway.ready() || !a.gateway.canSchedule())return error("background_unavailable");
    if(!a.gateway.profileKey().equals(t.optString("effortProfile")))return error("connection_changed");
    String profile=Schedules.INSTANCE.sealedDestination(a.gateway);
    String origin=source+"/"+slot;
    JSONObject identity=new JSONObject().put("sourceUid",source).put("thread",thread).put("slot",slot).put("installExcluded",research || InstallScope.held(t));
    if(args.has("nextGoal")){
      if(!room || research || editReply || !(args.opt("nextGoal") instanceof String next) || next.isBlank() || next.length()>4000)
        return error("invalid_follow_up");
      identity.put("nextGoal",next);
    }
    if(step!=null){
      identity.put("continuedFrom",trigger).put("installExcluded",true).put("thread",step.getString("thread"))
          .put("sourceMount",step.optJSONObject("sourceMount")).put("sourcePage",step.optJSONObject("sourcePage"));
    }
    if(research)identity.put("mode","research");
    if(room && args.has("preference"))identity.put("preference",args.getString("preference"));
    if(args.has("revises"))identity.put("revises",args.getString("revises"));
    RoomOrders.Order old=orders.find(owner,origin);
    if(old!=null && old.state.matches("cancelled|forgotten"))return error(old.state);
    if(step==null)identity.put("sourcePage",(old==null?t:new JSONObject(old.source)).optJSONObject("sourcePage"));
    if(editReply){
      // Replay an accepted order unchanged. A new revision takes its instruction
      // from the user turn, never from a model summary of an older attachment.
      if(old==null){
        goal=t.optString("requirement").trim();
        identity.put("assignment","Read the cited version with attachment_read (ref=reply, mode=text). Return the edited file via media.deliver. Report a blocker if no file was attached.");
      }else{
        goal=old.goal;
        String prior=new JSONObject(old.source).optString("assignment");
        if(!prior.isEmpty())identity.put("assignment",prior);
      }
    }else if(!(args.opt("goal") instanceof String))return error("invalid_assignment");
    if(goal.isEmpty() || goal.length()>4000)return error("invalid_assignment");
    if(old==null && step==null && !editReply && t.optInt("historyEnd")>0 &&
        WorkspaceTransfer.echo(goal,t.optString("requirement")))
      return error("handoff_summary_required").put("next","Resolve references and include the current goal, corrections, evidence and remaining action.");
    if(old!=null && research!=RoomOrders.research(old))return error("slot_mode_changed");
    // The foreground room can be mounted elsewhere than its private agent.
    // Retry an accepted slot exactly. A new revision retains the original
    // project identity, but must resolve its live revision like an explicit path.
    boolean implicitRoom=room && research && path.isEmpty();
    JSONObject expected=null;
    if(implicitRoom){
      if(old!=null)path=new JSONObject(old.target).getString("path");
      else {
        if(args.has("revises")){
          RoomOrders.Order previous=orders.byJob(args.getString("revises"));
          if(previous==null || !owner.equals(previous.room) || "forgotten".equals(previous.state))
            return error("unknown_job");
          if(!RoomOrders.research(previous))return error("task_target_changed");
          expected=new JSONObject(previous.target);
        }else expected=t.optJSONObject("roomTarget");
        if(expected==null || expected.optBoolean("unavailable"))return error("inactive_workspace");
        path=expected.getString("path");
      }
    }
    // Naming the submitting project explicitly must not bypass its snapshot fence.
    JSONObject submitted=t.optJSONObject("roomTarget");
    // A private agent's working tree is not necessarily the workspace that issued the request.
    // Preserve the representation of already accepted slots across upgrades.
    if(room && submitted!=null && (old==null || new JSONObject(old.source).has("sourceMount"))) {
      identity.put("sourceMount",new JSONObject().put("id",submitted.getString("id"))
          .put("path",submitted.getString("path")));
    }
    if(room && !research && submitted!=null && submitted.getString("path").equals(path))
      identity.put("documentReply",t.optJSONObject("documentReply"));
    if(research)ResearchRoute.bindEffort(identity,t,old==null?null:old.source);

    if(room && !implicitRoom && old==null && submitted!=null && path.equals(submitted.optString("path")))
      expected=submitted;
    boolean current=(!room && research && path.isEmpty()) ||
        (room && !implicitRoom && old==null && workspace!=null && !path.isEmpty() && path.equals(workspace.optString("path")));
    if(current){
      if(workspace==null || workspace.optBoolean("unavailable") || !thread.equals(workspace.optString("session"))
          || !t.getString("targetId").equals(workspace.getString("id")))return error("inactive_workspace");
      path=workspace.getString("path");
      JSONObject mounted=a.space.target();
      for(String key:new String[]{"id","path","revision"})
        if(mounted.optBoolean("unavailable") || !workspace.getString(key).equals(mounted.getString(key)))
          return error("workspace_changed");
    }
    JSONObject target=old==null?a.space.resolveRoomTarget(path):new JSONObject(old.target);
    if(target==null || !path.equals(target.getString("path")))return error("invalid_or_rebound_target");
    if(expected!=null && (!expected.getString("id").equals(target.getString("id"))
        || (!args.has("revises") && !expected.getString("revision").equals(target.getString("revision")))))
      return error("workspace_changed");
    if(current && (!target.getString("id").equals(workspace.getString("id"))
        || !target.getString("revision").equals(workspace.getString("revision"))))return error("workspace_changed");
    // An accepted tool call is itself consent to dispatch. Persist identity and lease together.
    RoomOrders.Order o;
    a.versions.db.beginTransactionNonExclusive();
    try {
      if(step!=null){
        JSONObject fresh=planned(a,owner,trigger);
        if(fresh==null || !fresh.optString("reviewKey").equals(step.optString("reviewKey"))
            || !fresh.optString("progressRevision",target.getString("revision")).equals(target.getString("revision"))
            || t.optBoolean("userStopped") || old!=null)return error("follow_up_unavailable");
      }
      // Allocate once inside the reservation transaction. An old slot must
      // retain its exact original JSON, including the absence of a clock.
      if(room){
        RoomOrders.Order prior=orders.find(owner,origin);
        if(prior==null)identity.put("queuedAtMs",System.currentTimeMillis()/1000*1000);
        else if(prior.source!=null && !prior.source.isEmpty())
          identity.put("queuedAtMs",new JSONObject(prior.source).opt("queuedAtMs"));
      }
      o=orders.reserve(owner,origin,identity.toString(),target.toString(),goal,
          () -> a.access.automatic() && epoch==a.access.epoch() && t==a.task && thread.equals(a.thread));
      if("cancelled".equals(o.state))return error("cancelled");
      if(args.has("revises")){
        String conflict=orders.link(o,args.getString("revises"));
        if(conflict!=null)return error(conflict);
      }
      if("pending".equals(o.state)){
        RoomExecution.INSTANCE.seal(a,o,epoch,profile);
        try(Cursor c=a.versions.db.rawQuery("SELECT epoch,profile FROM room_leases WHERE job=?",new String[]{o.job})){
          if(!c.moveToFirst() || c.getLong(0)!=epoch || !Schedules.INSTANCE.matchesDestination(a.gateway,c.getString(1)))
            return error("authorization_changed");
        }
      }
      a.versions.db.setTransactionSuccessful();
    } finally { a.versions.db.endTransaction(); }
    if("pending".equals(o.state)){
      try { RoomExecution.INSTANCE.restore(a,o.job); }
      catch(Exception failure){return receipt(orders,o).put("error","schedule_unconfirmed");}
    }
    return receipt(orders,orders.byJob(o.job));
  }

  // The caller must revalidate the active lease before attaching a result.
  static JSONObject status(Main a,RoomOrders orders,String owner,String id) throws Exception {
    RoomOrders.Order o=orders.byJob(id);
    if(o==null || !owner.equals(o.room) || orders.reviewer(id) || "forgotten".equals(o.state))return error("unknown_job");
    JSONObject result=receipt(orders,o).put("goal",o.goal);
    if(o.source!=null && !result.has("supersededBy") && "Completed".equals(result.opt("status")))
      result.put("nextGoal",new JSONObject(o.source).opt("nextGoal"));
    if(id.equals(a.task.optString("roomReceipt")) && "Completed".equals(result.opt("status")) && !RoomOrders.research(o)){
      JSONObject step=planned(a,owner,id);
      if(step==null){
        result.remove("nextGoal");
        result.put("followUp",new JSONObject(o.source).has("continuedFrom")?"Automatic step used. Report verified progress or the remaining gap."
            :"No eligible step. Check saved progress, current instructions and authorization.");
      }else if(step.has("review")){
        result.put("reviewed",step.getString("reviewKey")).put("updatesNewestFirst",step.getJSONObject("review").getJSONArray("updatesNewestFirst"))
            .put(step.optBoolean("probe")?"uninspectedRevision":step.optBoolean("inspectionOnly")?"inspectedRevision":"savedRevision",step.opt("progressRevision"));
      }
    }
    result.remove("goalTruncated");
    if(o.source!=null)result.put("sourcePage",new JSONObject(o.source).optJSONObject("sourcePage"));
    if(o.source!=null)result.put("requestedAt",RoomWindow.requestedAt(a.versions.db,owner,o.origin,new JSONObject(o.source)));
    if(RoomOrders.research(o))orders.attachReads(o,result);
    RoomReview.attach(a,orders,o,result);
    if(result.getString("status").matches("Completed|Answered|Draft saved|Activated|Exported")){
      JSONObject binding=new JSONObject(o.source);
      if(binding.has("documentReply"))
        result.put("documentDelivery",DocumentSnapshotKt.documentReceipt(a,owner,binding.getString("sourceUid"),o.job));
      try(Cursor c=a.versions.db.rawQuery("SELECT substr(body,1,4000),length(body)>4000,recordedAt FROM turns "
          +"WHERE thread=? AND seq=2 AND role='assistant'",new String[]{o.thread})){
        if(c.moveToFirst())result.put("replyAt",c.isNull(2)?null:c.getString(2)).put("reply",c.getString(0)).put("truncated",c.getInt(1)!=0);
      }
    }
    return result;
  }

  private static JSONObject receipt(RoomOrders orders, RoomOrders.Order o) throws Exception {
    int end=Math.min(160,o.goal.length());
    if(end>0 && Character.isHighSurrogate(o.goal.charAt(end-1)))end--;
    return RoomEvidence.execution(orders.version(o.job,new JSONObject()),orders.result(o))
        .put("job",o.job).put("thread",o.thread).put("origin",o.origin)
        .put("mode",RoomOrders.research(o)?"research":null).put("target",new JSONObject(o.target)).put("goal",o.goal.substring(0,end))
        .put("goalTruncated",end<o.goal.length()?Boolean.TRUE:null);
  }

  private static JSONObject error(String code) throws Exception {return new JSONObject().put("error",code);}
}
