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

final class Commands {
  final Main a;
  final UiTools ui;
  final DeviceProject projects = new DeviceProject();
  final DeviceAuthorization authorization = new DeviceAuthorization();

  Commands(Main a) {
    this.a = a;
    ui = new UiTools(a);
  }

  // Query the mounted draft without opening files or mutating the worker's read set.
  static JSONArray paths(Versions v, JSONArray requested) throws Exception {
    if (requested.length() < 1 || requested.length() > 8)
      throw new IOException("Supply 1 to 8 workspace paths.");
    JSONArray answer = new JSONArray();
    for (int i = 0; i < requested.length(); i++) {
      Object name = requested.get(i);
      if (!(name instanceof String)) throw new IOException("Expected a path.");
      String path = (String) name;
      if (path.isEmpty() || path.length() > 512) throw new IOException("Invalid path length.");
      String body = v.draft.optString(path, null);
      JSONObject entry =
          new JSONObject()
              .put("path", path)
              .put("exists", body != null)
              .put("editable", Versions.editable(path))
              .put("native", v.nativePath(path));
      if (body != null && !path.matches(".*[.](png|webp|jpg)")) {
        int lines = 1;
        for (int j = 0; j < body.length(); j++) if (body.charAt(j) == '\n') lines++;
        entry.put("lines", lines);
      }
      answer.put(entry);
    }
    return answer;
  }

  Object call(boolean trial, JSONObject q) throws Exception {
    String op = q.getString("op");
    Versions v = a.versions;
    if (trial || (!a.running && !op.equals("recover"))) throw new IOException();
    boolean project = a.task.has("projectId");
    if (project) {
      boolean environment=op.equals("invoke") && q.optString("name").matches("android[.](catalog|run)");
      if ((!environment && !op.matches("state|info|history|request|progress|project|skill|knowledge|end"))
          || q.optBoolean("propose")
          || !a.thread.equals(a.task.optString("thread"))) throw new IOException();
      if (op.equals("info"))
        return new JSONObject().put("changes", new JSONArray()).put("nativeChange", false);
    } else if ("project".equals(op)) throw new IOException();
    if (!op.matches("end|info|progress")) {
      if (a.task.has("targetId") && !a.task.getString("targetId").equals(a.space.target().optString("id")))
        throw new IOException("Working directory changed");
      JSONObject selected = a.space.projectInfo();
      if (project
          ? selected.optBoolean("unavailable")
              || !a.task.getString("projectId").equals(selected.optString("id"))
          : selected.length() != 0) throw new IOException();
    }
    if (a.task.optBoolean("manual")
        && !op.matches("list|read|info|state|snapshot|observe|apply|execute|end|progress|verify"))
      throw new IOException();
    if ("skill".equals(op) && ("status".equals(q.optString("action"))
        || "assets".equals(q.optString("action")) || "resource".equals(q.optString("action"))
        || "fingerprint".equals(q.optString("action")))) return a.skills.request(q);
    if (a.task.optBoolean("draftQuestion")
        && !op.matches("state|info|history|acceptance|request|progress|end|list|paths|read|verify|observe|outline|snapshot"))
      throw new IOException("Draft questions are read-only");
    switch (op) {
      case "draftQuestion":
        if (!a.task.optBoolean("selectedDraft") || a.steps != 0 || a.busy)
          throw new IOException("No selected draft");
        a.task.put("draftQuestion", true).put("sideQuestion", true);
        return true;
      case "state":
        if (q.optBoolean("accessOnly")) return new JSONObject().put("fullAccess", a.access.full());
        return EnvironmentSnapshot.state(a);
      case "info":
        return new JSONObject()
            .put("id", v.id)
            .put("trial", trial)
            .put("scripts", a.local.available())
            .put("model", a.gateway.ready())
            .put("capability", Capability.describe())
            .put("code", v.code)
            .put("changes", trial ? new JSONArray() : v.changes())
            .put("test", a.evidence)
            .put("nativeChange", v.nativeChange())
            .put("localApkCompiler", a.builder.canCompile());
    }

    switch (op) {
      case "project":
        if (a.busy
            || a.hasCandidate()
            || a.preview != null
            || a.steps < 1
            || a.task.optJSONObject("checkpoint") == null
            || !q.getString("action").matches("list|read|search|edit")) throw new IOException();
        try {
          return a.space.projectCommand(q);
        } catch (IOException rejected) {
          String detail = rejected.getMessage();
          return new JSONObject()
              .put(
                  "error",
                  detail == null
                      ? "Project operation rejected"
                      : detail.substring(0, Math.min(240, detail.length())));
        }
      case "paths":
        return paths(v, q.getJSONArray("paths"));
      case "list":
        return v.draft.names();
      case "read":
        if (q.has("git")) {
          String path=q.getString("path");
          if (!Versions.editable(path) || a.task.optBoolean("manual") || q.has("side")) throw new IOException();
          String body=v.draft.getString(path);
          String original=v.live.optString(path,"");
          return (AgentWorker.Work) () -> {
            String output = switch (q.getString("git")) {
              case "git_diff" -> NativeCodex.diff(a,original,body);
              case "git_grep" -> NativeCodex.grep(a,body,q.getString("pattern"));
              default -> throw new IOException();
            };
            return () -> output;
          };
        }
        if (q.has("side"))
          return a.workspaces.readConflict(q.getString("path"), q.getString("side"));
        return (q.optBoolean("original") ? v.live : v.draft).getString(q.getString("path"));
      case "recover":
        a.frame.post(() -> a.recover());
        return true;
      case "acceptance":
        return AcceptanceLedger.read(a,q);
      case "history":
        return a.sessions.history(q);
      case "verify":
        return a.verification.report();
      case "observe":
        return a.evidence;
      case "request":
        a.tasks.request(q.getInt("step"), q.getJSONObject("checkpoint"), q.optString("observation","{}"),
            q.optJSONArray("extensions"),q.optBoolean("inspect"));
        return true;
      case "progress":
        if ("note".equals(q.optString("phase"))) {
          TaskActivity.note(a, q.optString("text"));
          return true;
        }
        a.live.event("progress", q.getString("text"));
        String phase = q.optString("phase");
        if ("prepare".equals(phase)) TaskActivity.result(a, q.optString("outcome"), q.optJSONObject("metrics"));
        TaskActivity.mark(a, phase.matches("inspect|edit|test|observe|repair|review|compress|prepare")
            ? phase : "progress");
        return true;
      case "end":
        if (!a.running || a.busy) throw new IOException();
        String summary =
            q.optString("summary", "")
                .substring(0, Math.min(160, q.optString("summary", "").length()));
        boolean pending = q.optBoolean("propose") && !a.outcomes.notice().isEmpty();
        a.task.put("summary", summary);
        if (a.valid && !summary.isEmpty()) a.title = summary;
        String state = q.optString("status", "Completed");
        if (!state.matches("Waiting|Completed|Failed|Paused|Cancelled")) throw new IOException();
        if (q.optBoolean("propose")
            && (!a.valid
                || !a.hasCandidate()
                || !a.verification.coversPlan()
                || v.changes().length() == 0
                || (v.nativeChange() && a.builder.ready == null))) throw new IOException();
        if (a.task.optBoolean("draftQuestion") && q.optBoolean("propose")) throw new IOException();
        JSONObject terminal = q.optJSONObject("checkpoint");
        if (terminal != null && terminal.toString().length() <= 22000)
          a.task.put("checkpoint", terminal);
        if ("Paused".equals(state) && !project && !a.task.has("goalId")
            && q.optJSONObject("checkpoint") != null)
          TaskGoals.checkpoint(a, q.getJSONObject("checkpoint"));
        a.dialogue.end(q, state);
        if ("Cancelled".equals(state)) TaskGoals.cancel(a, q.optString("cancelGoal"));
        if (!project && "Completed".equals(state) && !q.optBoolean("propose")
            && !a.task.optBoolean("draftQuestion") && !a.task.has("verification")
            && !q.optBoolean("effect")) state = "Answered";
        boolean proposed = q.optBoolean("propose");
        if (!project && !proposed && state.matches("Completed|Answered") && a.scheduler.hasDraft())
          state = "Draft saved";
        boolean local = proposed && !v.nativeChange();
        boolean activate = local && !pending && "Completed".equals(state) && Boolean.TRUE.equals(q.opt("apply"))
            && !a.task.optBoolean("manual") && a.access.automatic();
        v.db.beginTransaction();
        try {
          a.task.remove("inFlightOp");
          a.tasks.finishTask(proposed ? "Review required" : state);
          if (local) {
            String title = a.task.optString("objective", "");
            if (a.task.optBoolean("manual") || title.isEmpty()) title = summary;
            title = title.replaceAll("\\s+", " ").trim();
            if (title.length() > 90) title = title.substring(0, 90);
            a.workspaces.checkpoint(a.sessions.count() + 1, title, "Ready");
          }
          String reply = q.getString("summary");
          boolean notice = q.optBoolean("notice") || a.task.optBoolean("manual");
          a.live.event(reply.isEmpty() ? "cancel" : notice ? "status" : "answer", reply);
          v.db.setTransactionSuccessful();
        } finally {
          v.db.endTransaction();
        }
        // Keep a recovered proposal with its owner. Activating a global snapshot
        // from a detached workspace would invalidate a different live editor.
        if (proposed && a.recoveryThread!=null) a.clearCandidate();
        else if (activate) a.applyVerified();
        else if (local) a.clearCandidate();
        else if (proposed) a.frame.post(a::approve);
        else if (a.hasCandidate()) a.clearCandidate();

        return true;
    }
    if (a.busy) throw new IOException();
    if (a.hasCandidate()
        && !op.matches("write|apply|program|snapshot|outline|ui_inspect|screenshot|build|execute"))
      throw new IOException();
    if (op.matches(
            "write|apply|program|snapshot|outline|ui_inspect|screenshot|build|execute|document")
        && (a.task.optJSONObject("checkpoint") == null
            || a.task.optJSONObject("checkpoint").optString("goal").isEmpty()))
      throw new IOException();

    switch (op) {
      case "skill":
        return a.skills.request(q);
      case "deliver":
        a.task.remove("deliveryUnattempted");
        v.put("task",a.task.toString());
        return Delivery.request(a,q);
      case "invoke":
        String name = q.getString("name");
        if (PlatformExecutor.NAME.equals(name)) {
          if (a.hasCandidate() || a.task.optBoolean("draftQuestion")) throw new IOException();
          JSONObject args = q.optJSONObject("args");
          if (args != null && "android_shell".equals(args.optString("tool"))) {
            return (AgentWorker.Work) () -> {
              if (a.workspaces.editing() != null) throw new SecurityException();
              return () -> {
                if (a.hasCandidate() || a.task.optBoolean("draftQuestion")) throw new SecurityException();
                a.executor.invoke(args);
                return true;
              };
            };
          }
          a.executor.invoke(args);
          return true;
        }
        if(name.equals("android.catalog") || name.equals("android.run")){
          if(trial || !a.running)throw new IOException();
          String job=a.task.getString("taskId");
          JSONObject params=q.getJSONObject("args");
          boolean discovery=name.equals("android.catalog");
          AndroidEnvironment.Scope scope=new AndroidEnvironment.Scope(a,params);
          AgentWorker.Work work=() -> {
            if(!a.running || !job.equals(a.task.optString("taskId")))throw new IOException();
            JSONObject answer=discovery ? AndroidEnvironment.INSTANCE.catalog(params) :
                AndroidEnvironment.INSTANCE.run(a,params,scope);
            return () -> {
              if(!a.running || !job.equals(a.task.optString("taskId"))) throw new IOException();
              a.agent.event("invoke",discovery ? answer : scope.publish(answer));
              return true;
            };
          };
          if (!discovery && ("location.request".equals(params.optString("operation")) ||
              "location.current".equals(params.optString("operation")) ||
              "notifications.request".equals(params.optString("operation")) ||
              "alarm.draft".equals(params.optString("operation")) ||
              (a.agentScope!=null && "peer.prepare".equals(params.optString("operation"))) ||
              "health.steps".equals(params.optString("operation"))))
            return (AgentWorker.DeviceWait) work::run;
          return work;
        }
        if (name.equals("device.project") || DeviceControl.supports(name) || name.equals("device.list") || name.equals("device.open") || name.equals("device.authorize") || name.equals("device.status")) {
          if(trial || !a.running || !a.access.automatic() || a.task.optBoolean("planMode")
              || a.task.optBoolean("readOnly") || a.task.optBoolean("draftQuestion")) throw new IOException();
          String job=a.task.getString("taskId"), owner=a.task.getString("thread");
          DeviceAuthorization.Window window=name.equals("device.open") || name.equals("device.authorize")
              ? DeviceAuthorization.Window.capture(a) : null;
          JSONObject params=q.getJSONObject("args");
          return (AgentWorker.Work) () -> {
            String id=params.optString("id");
            long binding=DeviceEntries.INSTANCE.getGeneration();
            DeviceEntry entry=name.equals("device.list") ? null : DeviceEntries.trusted(a,id);
            JSONObject answer=new JSONObject();
            Intent projectRequest=null;
            if(entry!=null && name.equals("device.project")){
              var endpoint=DeviceProject.endpoint(a,entry);
              if(endpoint==null)answer.put("error","unsupported");
              else try {projectRequest=DeviceProject.request(endpoint,params);}
              catch(Exception invalid){answer.put("error","invalid_input");}
            }
            final Intent requested=projectRequest;
            if(name.equals("device.list")){
              JSONArray items=new JSONArray();
              for(String key:DeviceEntries.boundIds(a)){
                DeviceEntry item=DeviceEntries.trusted(a,key);
                if(item!=null)items.put(new JSONObject().put("id",key).put("name",item.getLabel())
                    .put("revision",item.getRevision()).put("projects",DeviceProject.endpoint(a,item)!=null).put("jni",RoutineDevice.capabilities(a,item)).put("canAuthorize",DeviceAuthorization.supported(a,item)));
              }
              answer.put("applications",items);
              if(items.length()==0) answer.put("hint","Only bound external apps appear here. Discover host modules with core_info.");
            }else if(entry==null && SkillRepository.internalOnly(id,""))
              answer.put("error","builtin_only").put("hint","Check core_info for availability. No external installation or binding.");
            else if(entry==null) answer.put("error","not_bound_or_unavailable")
                .put("hint","Check the ID in device.list and the binding in Applications > App identity. Installation alone does not grant access.");
            else if(name.equals("device.status"))
              answer.put("availability",DeviceStatus.query(a,entry));
            return () -> {
              if(!a.running || !a.access.automatic() || !job.equals(a.task.optString("taskId")))throw new IOException();
              if(requested!=null){
                if(!a.visible() || !owner.equals(a.thread))answer.put("error","foreground_required");
                else if((binding&1)!=0 || binding!=DeviceEntries.INSTANCE.getGeneration() ||
                    !DeviceStatus.sameInstallation(a,entry))answer.put("error","binding_changed");
                else if(projects.launch(a,entry,binding,requested))return true;
                else answer.put("error","unavailable");
              }
              if (DeviceControl.supports(name)) {
                if (entry==null) answer.put("ok",false);
                else {
                  authorization.invoke(a,entry,name,params,answer);
                  if (!answer.has("error")) return true;
                }
              }
              if (entry!=null && name.equals("device.status") && DeviceAuthorization.supported(a,entry)
                  && "ready".equals(answer.optString("availability")) && !authorization.owns(a,entry))
                answer.put("availability","setup_required");
              if(entry!=null && (name.equals("device.open") || name.equals("device.authorize"))){
                if(window==null || !window.ready() || !owner.equals(a.thread))answer.put("error","foreground_required");
                else try {
                  if((binding&1)!=0 || binding!=DeviceEntries.INSTANCE.getGeneration() ||
                      !DeviceStatus.sameInstallation(a,entry))
                    throw new SecurityException();
                  if(name.equals("device.authorize")){
                    if(authorization.begin(a,entry,binding,window))return true;
                    answer.put("error","authorization_unavailable");
                  } else {
                    window.screen.startActivity(new Intent(DeviceEntries.OPEN).setComponent(entry.getComponent()));
                    answer.put("launchRequested",true);
                  }
                }catch(Exception revoked){answer.put("error","unavailable");}
              }
              a.agent.event("invoke",answer);
              return true;
            };
          };
        }
        if (Operations.isAttachment(name)) throw new IOException("Requires live user tap");
        if (!Operations.supports(name) && !"describe".equals(name)) throw new IOException();
        Object result = a.features.invoke(name, q.optJSONObject("args"), false);
        if (result != null) a.agent.event("invoke", result);
        return true;
      case "provider":
        a.providers.request(q);
        return true;
      case "config":
        if ("provider.model".equals(q.optString("path"))) {
          if ("get".equals(q.optString("action"))) {
            JSONObject profile = a.providers.inspect();
            a.agent.event(
                "config",
                new JSONObject()
                    .put("ok", true)
                    .put("profile", profile)
                    .put("value", profile.opt("model")));
          } else {
            a.providers.request(
                new JSONObject().put("action", q.getString("action")).put("model", q.opt("value")));
          }
          return true;
        }
      case "memory":
        a.settings.request(op, q);
        return true;
      case "knowledge":
        a.knowledge.request(q);
        return true;
      case UiCatalog.INSPECT:
        return ui.inspect(q);
      case UiCatalog.CAPTURE:
        ui.screenshot(q);
        return true;
      case "image":
        a.images.request(q);
        return true;
      case "resume":
        return a.scheduler.resume();
      case "snapshot":
      case "program":
        AgentWorker.Work facts = EnvironmentSnapshot.state(a);
        PromptCache profile = a.tasks.cache;
        return (AgentWorker.Work) () -> {
          AgentWorker.Result loaded = facts.run();
          JSONArray versions = v.history();
          JSONObject cache = profile.totals(v);
          return () -> {
            JSONObject snapshot = EnvironmentSnapshot.capture(a, (JSONObject)loaded.publish(), versions, cache);
            return (AgentWorker.Work) () -> {
              if (op.equals("program")) {
                String text = q.optBoolean("workerReplay")
                    ? AgentReplay.snapshot(snapshot.getJSONObject("source")).toString() : snapshot.toString();
                return () -> {
                  a.local.run(q.getString("program"),text);
                  return true;
                };
              }
              String wire = new JSONObject().put("value",snapshot).toString();
              return () -> new AgentWorker.Encoded(wire);
            };
          };
        };
      case "outline":
        return a.live.outline();
      case "document":
        a.documents.request(q);
        return true;
      case "write":
      case "apply":
        if (a.task.optBoolean("manual")) {
          JSONObject batch = q.getJSONObject("edits");
          for (String path : (Iterable<String>) batch::keys)
            if (!path.startsWith("application/") || v.nativePath(path)) throw new IOException();
        }
        JSONObject edits =
            op.equals("apply")
                ? q.getJSONObject("edits")
                : new JSONObject().put(q.getString("path"), q.getString("value"));
        a.space.checkEdits(edits);
        String first=edits.keys().next();
        String previousBody=v.draft.optString(first,"");
        int epoch = a.generation;
        JSONObject base = v.draft, live = v.live;
        return (AgentWorker.Work) () -> {
          v.apply(edits, () -> a.running && a.generation == epoch && v.draft == base);
          JSONObject next = v.draft;
          JSONObject receipt=new JSONObject().put("path",first).put("files",edits.length());
          try {
            receipt.put("diff",NativeCodex.diff(a,previousBody,next.optString(first,"")));
          } catch(Exception unavailable) { receipt.put("diff","unavailable"); }
          try {
            receipt.put("changedPreviewSettings",new ScreenSpec(next).changedSettings(new ScreenSpec(live)));
          } catch(Exception invalid) { receipt.put("preview","invalid"); }
          return () -> {
            if (v.draft != next) throw new IOException("Draft changed");
            a.task.put("writtenRevision",Distribution.revision(a));
            a.workspaces.resolved(edits);
            if (a.hasCandidate()) a.clearCandidate();
            a.verification.invalidate();
            a.title = "Local edit";
            a.evidence = "Unchecked";
            return receipt;
          };
        };
      case "audit":
        if (v.changes().length() != 0 || a.hasCandidate()) throw new IOException();
        a.task.put("auditing", true).put("reviewPending", q.optBoolean("reviewPending"));
        a.verification.start(
            new JSONArray(), q.optJSONArray("checks"), q.optJSONArray("liveChecks"));
        return true;
      case "build":
      case "execute":
        if (a.task.has("merge")) throw new IOException("Resolve conflicting paths first");
        if (!a.running || v.changes().length() == 0) throw new IOException();
        JSONObject current = q.optJSONObject("checkpoint");
        if (current!=null && !a.task.optBoolean("manual")) {
          if (current.toString().length()>22000) throw new IOException("Checkpoint too large");
          JSONObject before=a.task.optJSONObject("checkpoint");
          JSONObject work=before==null?null:before.optJSONObject("work");
          JSONArray prior=work==null?null:work.optJSONArray("criteria");
          JSONArray criteria=current.getJSONObject("work").getJSONArray("criteria");
          if(criteria.length()==0 || criteria.length()>8) throw new IOException("Missing criteria");
          for(int i=0;i<criteria.length();i++)
            if(criteria.getString(i).trim().isEmpty() || criteria.getString(i).length()>180)
              throw new IOException("Invalid criterion");
          if(prior!=null) for(int i=0;i<prior.length();i++)
            if(!prior.getString(i).equals(criteria.optString(i))) throw new IOException("Keep prior criteria");
          TaskGoals.checkpoint(a,current);
          a.task.put("checkpoint",current);
          a.versions.put("task",a.task.toString());
        }
        JSONArray selectors = q.optJSONArray("selectors");
        if (selectors == null) selectors = new JSONArray();
        if (selectors.length() > 12) throw new IOException();
        for (int i = 0; i < selectors.length(); i++)
          if (!(selectors.get(i) instanceof String) || selectors.getString(i).length() > 160)
            throw new IOException();
        if (a.hasCandidate()) a.clearCandidate();
        JSONArray actions = q.optJSONArray("checks");
        if (actions == null) actions = new JSONArray();
        a.workspaces.reconcile(actions);
        a.task.remove("auditing");
        if (op.equals("build") && !v.nativeChange()) throw new IOException("No native changes");
        a.task.put("compileOnly", v.nativeChange() && q.optBoolean("compileOnly"));
        a.verification.start(selectors, actions, q.optJSONArray("liveChecks"));
        return true;
      default:
        throw new IOException();
    }
  }
}
