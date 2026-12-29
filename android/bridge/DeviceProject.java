package app.vivy.android;

import android.content.*;
import android.content.pm.PackageManager;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

/** A bound editor reviews one operation in its own foreground Activity. */
final class DeviceProject {
  private static final String ACTION="app.vivy.action.PROJECT_V1";
  final ReturnToChat route=new ReturnToChat(30609);

  static ComponentName endpoint(Main host,DeviceEntry app) {
    String pkg=app.getComponent().getPackageName();
    var list=host.getPackageManager().queryIntentActivities(
        new Intent(ACTION).setPackage(pkg),PackageManager.MATCH_DEFAULT_ONLY);
    if(list.size()!=1)return null;
    var info=list.get(0).activityInfo;
    return info!=null && info.enabled && info.exported && pkg.equals(info.packageName)
        ? new ComponentName(pkg,info.name) : null;
  }

  static boolean project(String s) {
    return s!=null && s.equals(s.trim()) && s.matches("[\\p{L}\\p{N}_-][\\p{L}\\p{N}_ -]{0,39}");
  }
  static String digest(String text)throws Exception {
    if(text==null || text.length()>32000 || text.isBlank() || text.indexOf(0)>=0 ||
        !StandardCharsets.UTF_8.newEncoder().canEncode(text))throw new IllegalArgumentException();
    return Gateway.hash(text.getBytes(StandardCharsets.UTF_8));
  }

  static Intent request(ComponentName target,JSONObject args)throws Exception {
    if(!(args.get("op") instanceof String op) || !op.matches("status|read|save|play"))
      throw new IllegalArgumentException();
    var intent=new Intent(ACTION).setComponent(target).putExtra("requestId",UUID.randomUUID().toString()).putExtra("op",op);
    if(!op.equals("status")){
      if(!(args.get("project") instanceof String name) || !project(name))throw new IllegalArgumentException();
      intent.putExtra("project",name);
    }
    if(op.equals("save")){
      if(!(args.get("text") instanceof String text) || !(args.get("expectedSha256") instanceof String prior)
          || !prior.matches("|[0-9a-f]{64}"))throw new IllegalArgumentException();
      digest(text);
      intent.putExtra("text",text).putExtra("expectedSha256",prior);
    }
    if(args.length()!=(op.equals("status")?2:op.equals("save")?5:3))throw new IllegalArgumentException();
    return intent;
  }

  static JSONObject receipt(Intent request,Intent data)throws Exception {
    String op=request.getStringExtra("op"), name=request.getStringExtra("project");
    if(data==null || !op.equals(data.getStringExtra("op")) ||
        !request.getStringExtra("requestId").equals(data.getStringExtra("requestId")))throw new IllegalArgumentException();
    var out=new JSONObject().put("op",op).put("requestId",request.getStringExtra("requestId"));
    if(data.hasExtra("error")){
      String error=data.getStringExtra("error");
      if(error==null || !error.matches("[a-z_]{1,48}"))throw new IllegalArgumentException();
      return out.put("ok",false).put("error",error);
    }
    if(op.equals("status")){
      var names=data.getStringArrayListExtra("projects");
      if(names==null || names.size()>256)throw new IllegalArgumentException();
      for(String n:names)if(!project(n))throw new IllegalArgumentException();
      out.put("projects",new JSONArray(names));
    }else{
      if(!name.equals(data.getStringExtra("project")))throw new IllegalArgumentException();
      out.put("project",name);
      if(op.equals("read")){
        String text=data.getStringExtra("text");
        out.put("sha256",digest(text)).put("text",text).put("untrusted",true);
      }else if(op.equals("save"))out.put("submittedSha256",digest(request.getStringExtra("text")));
      else if(data.getBooleanExtra("launchRequested",false))out.put("launchRequested",true);
      else throw new IllegalArgumentException();
    }
    return out.put("ok",true);
  }

  boolean launch(Main h,DeviceEntry app,long binding,Intent request) {
    var worker=h.agent;
    String owner=h.thread,job=h.task.optString("taskId");
    return route.launchData(h,request,(ok,data)->{
      if(h.isDestroyed() || !h.running || h.agent!=worker || h.task==null ||
          !job.equals(h.task.optString("taskId")) || !owner.equals(h.task.optString("thread")))return;
      JSONObject answer;
      try {
        if(!owner.equals(h.thread) || !h.access.automatic() || h.task.optBoolean("planMode") ||
            h.task.optBoolean("readOnly") || h.task.optBoolean("draftQuestion") ||
            binding!=DeviceEntries.INSTANCE.getGeneration() || !DeviceStatus.sameInstallation(h,app))
          answer=failure("binding_or_task_changed");
        else answer=ok?receipt(request,data):failure("cancelled");
      }catch(Exception invalid){answer=failure("receipt_unverified");}
      worker.event("invoke",answer);
    });
  }
  private static JSONObject failure(String code){
    try{return new JSONObject().put("ok",false).put("error",code);}
    catch(JSONException unexpected){throw new IllegalStateException(unexpected);}
  }
}
