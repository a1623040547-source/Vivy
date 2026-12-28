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
        .put("sourceTask",task).put("created",step);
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
