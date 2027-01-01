package app.vivy.android;

import java.io.IOException;
import java.util.UUID;
import org.json.*;

/** A creation is a logical deliverable within one request. A package chosen by the model
 * is an output, never its idempotency key. A new user task starts with no inherited steps. */
final class WorkspaceTransfer {
  static final class Refused extends IOException {
    Refused(String detail) { super(detail); }
  }

  enum Operation { READ_SOURCE, CREATE_PROJECT }

  static void requireOwner(JSONObject owner,String chat,String task,long base,JSONObject target,
      String path,boolean running,boolean full,Operation operation) throws Refused {
    if(!running || !chat.equals(owner.optString("thread")) || !task.equals(owner.optString("taskId"))
        || !"Running".equals(owner.optString("status")) || owner.optBoolean("userStopped"))
      throw new Refused("Source task stopped or was replaced.");
    if(!full || owner.optBoolean("readOnly") || owner.optBoolean("draftQuestion"))
      throw new Refused("Source task no longer has full workspace access.");
    if(operation!=Operation.READ_SOURCE && owner.optBoolean("planMode"))
      throw new Refused("Planning can inspect existing projects. Create a project only during execution.");
    if(base!=owner.optLong("base",-1) || !chat.equals(target.optString("session"))
        || !path.equals(target.optString("path")) || !owner.optString("targetId").equals(target.optString("id"))
        || target.optBoolean("unavailable"))
      throw new Refused("Source workspace changed. Reopen the original project.");
  }

  static boolean echo(String summary,String request){
    return summary.replaceAll("\\s+","").equals(request.replaceAll("\\s+",""));
  }

  static JSONObject brief(JSONObject args,String request,String thread,int seq,String task,String path) throws Exception {
    if(!(args.opt("summary") instanceof String raw) || raw.isBlank() || raw.length()>2400 ||
        echo(raw,request))
      throw new Refused("Summarize the full goal, corrections, work done and next action in summary. Do not copy the last message.");
    if(seq<=0 || thread.isEmpty() || task.isEmpty() || path.isEmpty())throw new Refused("Missing source turn.");
    return new JSONObject().put("summary",raw.trim()).put("threadId",thread).put("turnId",thread+"/"+seq)
        .put("taskId",task).put("path",path);
  }

  static JSONObject accepted(JSONObject link,String session,String task,String path)throws Exception {
    if(!link.has("brief") || active(link,session,task,path)==null)return null;
    JSONObject brief=link.getJSONObject("brief");
    if(!link.getString("from").equals(brief.getString("threadId")) ||
        !link.getString("task").equals(brief.getString("taskId")) ||
        !link.getString("path").equals(brief.getString("path")))throw new IOException("Source changed");
    return brief;
  }

  static String continuation(String goal,JSONObject workspace)throws JSONException {
    JSONObject progress=workspace.optJSONObject("progress");
    JSONObject brief=workspace.getJSONObject("brief");
    JSONObject receipt=new JSONObject().put("opened",workspace.getString("path"))
        .put("created",progress==null?null:progress.optJSONArray("created"));
    JSONObject state=new JSONObject().put("user_request",goal).put("workspace_receipt",receipt);
    JSONArray inputs=brief.optJSONArray("imports");
    if(inputs!=null && inputs.length()>0)
      state.put("available_inputs",new JSONObject().put("attachment_read",inputs));
    return state+"\nContinue only unfinished work. Attribute file facts to the returned content alone.";
  }

  static void markSource(JSONObject page,JSONObject request)throws JSONException {
    if(page.has("error") || !(page.opt("text") instanceof String))return;
    page.put("source",new JSONObject().put("kind","attachment").put("field","text")
        .put("offset",request.optLong("offset")).put("hasMore",page.has("next")));
  }

  record ImportRead(String thread, JSONObject args, JSONObject problem) {}

  // Only the active transfer grants access. A digest must never trigger a
  // digest-wide lookup in the source chat, even when it has just one grant.
  static ImportRead resolveImport(JSONObject brief,JSONObject args,String fallback) throws Exception {
    ImportRead local=new ImportRead(fallback,args,null);
    JSONArray grants=brief==null?null:brief.optJSONArray("imports");
    if(grants==null || !(args.opt("sha256") instanceof String sha) || !sha.matches("[0-9a-f]{64}"))return local;
    JSONArray choices=new JSONArray();
    for(int i=0;i<grants.length();i++){
      JSONObject grant=grants.getJSONObject(i);
      if(!sha.equals(grant.opt("sha256")))continue;
      String ref=grant.getString("ref");
      if(args.has("ref")){
        if(ref.equals(args.opt("ref")))return new ImportRead(brief.getString("threadId"),args,null);
      }else choices.put(new JSONObject().put("ref",ref).put("name",grant.optString("name")));
    }
    if(choices.length()==0)return local;
    if(choices.length()>1)return new ImportRead(fallback,args,new JSONObject()
        .put("error","ambiguous_attachment").put("choices",choices));
    JSONObject bound=new JSONObject(args.toString()).put("ref",choices.getJSONObject(0).getString("ref"));
    return new ImportRead(brief.getString("threadId"),bound,null);
  }

  static JSONObject active(JSONObject link,String session,String task,String path) throws Exception {
    if(task.isEmpty() || !task.equals(link.optString("recipient")))return null;
    JSONObject progress=link.getJSONObject("progress");
    if(!session.equals(progress.getString("session")) || !path.equals(progress.getString("path")))
      throw new IOException("Workspace changed");
    return progress;
  }

  static JSONObject completed(JSONObject progress,String additional) throws Exception {
    if(progress==null)return null;
    JSONArray steps=progress.getJSONArray("created");
    for(int i=0;i<steps.length();i++) {
      JSONObject step=steps.getJSONObject(i);
      if(additional.equals(step.getString("additional")))return step;
    }
    return null;
  }

  // A different purpose label cannot turn an existing package into a second app.
  static JSONObject createdPackage(JSONObject progress,String pkg)throws Exception{
    if(progress==null || pkg.isEmpty())return null;
    JSONArray steps=progress.getJSONArray("created");
    for(int i=0;i<steps.length();i++){
      JSONObject step=steps.getJSONObject(i);
      if(pkg.equals(step.optString("packageId")))return step;
    }
    return null;
  }

  static boolean opened(JSONObject progress,String path) throws Exception {
    if(progress==null)return false;
    JSONArray paths=progress.getJSONArray("opened");
    for(int i=0;i<paths.length();i++)if(path.equals(paths.getString(i)))return true;
    return false;
  }

  static JSONObject creation(String chat,String task,JSONObject args,JSONObject progress) throws Exception {
    String extra=args.optString("additional").trim();
    if(extra.length()>160 || completed(progress,extra)!=null ||
        (!extra.isEmpty() && completed(progress,"")==null))throw new IOException("Invalid creation step");
    String pkg=args.getString("packageId"),path="/local/"+pkg;
    if(opened(progress,path))throw new IOException("Already visited");
    JSONObject step=new JSONObject().put("name",args.getString("name").trim())
        .put("packageId",pkg).put("path",path).put("additional",extra).put("sourceTask",task);
    return new JSONObject().put("op","workspace_open").put("mode","create")
        .put("session",UUID.randomUUID().toString()).put("from",chat).put("path",path)
        .put("sourceTask",task).put("created",step).put("brief",args.optJSONObject("brief"));
  }

  static JSONObject advance(JSONObject prior,String task,String source,JSONObject move) throws Exception {
    if(!task.equals(move.getString("sourceTask")))throw new IOException("Stale task");
    JSONObject progress=prior==null ? new JSONObject().put("rootTask",task)
        .put("created",new JSONArray()).put("opened",new JSONArray().put(source))
        : new JSONObject(prior.toString());
    String path=move.getString("path");
    if(opened(prior,path))throw new IOException("Already visited");
    JSONObject step=move.optJSONObject("created");
    if(step!=null) {
      if(!path.equals(step.getString("path")) || completed(progress,step.getString("additional"))!=null)
        throw new IOException("Stale creation");
      progress.getJSONArray("created").put(step);
    }
    if(!opened(progress,path))progress.getJSONArray("opened").put(path);
    return progress.put("session",move.getString("session")).put("path",path);
  }
}
