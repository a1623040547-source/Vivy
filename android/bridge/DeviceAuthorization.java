package app.vivy.android;

import android.content.Intent;
import android.content.pm.*;
import android.os.*;
import org.json.JSONObject;

/** Open the bound app's consent UI. Neither launching nor RESULT_OK grants a capability. */
final class DeviceAuthorization {
  final ReturnToChat route = new ReturnToChat(30608);
  private Attempt pending, active;
  private String declinedJob, declinedId;

  void withdraw(String id) {
    if (pending!=null && (id==null || pending.entry.getId().equals(id))) pending.finish("revoked");
    if (active!=null && (id==null || active.entry.getId().equals(id))) active.close(true);
  }

  void cancel() {
    if (pending!=null) pending.close(false);
    if (active!=null) active.close(false);
  }

  boolean owns(Main host,DeviceEntry entry) {
    return active!=null && active.host==host && active.entry.equals(entry) && active.valid();
  }

  void invoke(Main host,DeviceEntry entry,String name,JSONObject args,JSONObject failure) throws Exception {
    if (!owns(host,entry)) {
      if (active!=null && !active.valid()) active.close(false);
      failure.put("ok",false).put("error","authorization_required");
      return;
    }
    if (active.inFlight!=null) {
      failure.put("ok",false).put("error","busy");
      return;
    }
    try { active.call(active.control.request(name,args)); }
    catch (org.json.JSONException | IllegalArgumentException rejected) {
      failure.put("ok",false).put("error","invalid_or_out_of_scope");
    }
  }

  static boolean supported(Main host, DeviceEntry entry) {
    try {
      ActivityInfo info=host.getPackageManager().getActivityInfo(entry.getComponent(),PackageManager.GET_META_DATA);
      return info.exported && info.enabled && info.metaData!=null &&
          info.metaData.getBoolean("app.vivy.localSession") &&
          entry.getId().equals(info.metaData.getString("app.vivy.id"));
    } catch (Exception absent) { return false; }
  }

  boolean begin(Main host, DeviceEntry entry, long binding) throws Exception {
    if (active!=null && !active.valid()) active.close(false);
    if (pending != null || active!=null || !host.visible() || !host.hasWindow()) return false;
    PackageManager pm = host.getPackageManager();
    if (!supported(host,entry) || (entry.getId().equals(declinedId) &&
        host.task.optString("taskId").equals(declinedJob))) return false;
    int uid = pm.getPackageUid(entry.getComponent().getPackageName(), 0);
    Attempt request = new Attempt(host, entry, binding, uid);
    Intent page = new Intent(DeviceEntries.OPEN).setComponent(entry.getComponent())
        .putExtra(entry.getId()+".return", new Messenger(new Handler(Looper.getMainLooper(), request::receive)));
    pending = request;
    if (route.launch(host, page, request::returned)) return true;
    pending = null;
    return false;
  }

  private final class Attempt {
    final Main host;
    final AgentWorker worker;
    final DeviceEntry entry;
    final String owner, job;
    final int uid;
    final long binding;
    final Handler ui = new Handler(Looper.getMainLooper());
    Messenger endpoint;
    boolean returned, checking;
    DeviceControl control;
    JSONObject inFlight;
    final Runnable expired = () -> complete(null,"uncertain");
    final Runnable timeout = () -> finish("unverified");

    Attempt(Main host, DeviceEntry entry, long binding, int uid) {
      this.host=host; this.entry=entry; this.binding=binding; this.uid=uid;
      worker=host.agent; owner=host.task.optString("thread"); job=host.task.optString("taskId");
    }

    boolean current() {
      return !host.isDestroyed() && host.running && host.agent==worker && host.task!=null &&
          job.equals(host.task.optString("taskId")) && owner.equals(host.task.optString("thread")) &&
          owner.equals(host.thread);
    }

    boolean valid() {
      try {
        return current() && host.access.automatic() && !host.task.optBoolean("planMode") &&
            !host.task.optBoolean("readOnly") && !host.task.optBoolean("draftQuestion") &&
            DeviceEntries.INSTANCE.getGeneration()==binding && DeviceStatus.sameInstallation(host,entry) &&
            uid==host.getPackageManager().getPackageUid(entry.getComponent().getPackageName(),0);
      } catch (Exception missing) { return false; }
    }

    boolean receive(Message msg) {
      if (msg.sendingUid!=uid) return true;
      if (active==this) {
        if (msg.what==2) { endpoint=null; close(true); }
        return true;
      }
      if (pending!=this) {
        if (msg.what==1 && msg.replyTo!=null) revoke(msg.replyTo);
        return true;
      }
      if (msg.what==2) { endpoint=null; finish("revoked"); return true; }
      if (msg.what==1 && msg.replyTo!=null && endpoint==null) {
        endpoint=msg.replyTo;
        verify();
      }
      return true;
    }

    void returned(boolean ok) {
      if (pending!=this) return;
      if (!ok) { finish("declined"); return; }
      returned=true;
      ui.postDelayed(timeout,4000);
      verify();
    }

    void verify() {
      // Binder grant and Activity result may arrive in either order.
      if (!returned || endpoint==null || checking) return;
      if (!valid()) { finish("changed"); return; }
      checking=true;
      Message query=Message.obtain();
      query.what=1;
      query.getData().putString("request","{\"op\":\"session\"}");
      query.replyTo=new Messenger(new Handler(Looper.getMainLooper(), msg -> {
        if (pending!=this || msg.sendingUid!=uid) return true;
        try {
          String json=msg.getData().getString("result","");
          if (json.length()>16384) throw new IllegalArgumentException();
          JSONObject scope=new JSONObject(json);
          control=new DeviceControl(scope);
          finish(endpoint.getBinder().isBinderAlive() && valid() ? "active" : "inactive");
        } catch (Exception malformed) { finish("unverified"); }
        return true;
      }));
      try { endpoint.send(query); } catch (RemoteException lost) { finish("unavailable"); }
    }

    void call(JSONObject request) {
      inFlight=request;
      Message msg=Message.obtain();
      msg.what=1;
      msg.getData().putString("request",request.toString());
      msg.replyTo=new Messenger(new Handler(Looper.getMainLooper(), response -> {
        if (active!=this || inFlight!=request || response.sendingUid!=uid) return true;
        try {
          if (!valid() || !endpoint.getBinder().isBinderAlive()) { close(true); return true; }
          String raw=response.getData().getString("result","");
          if(raw.length()>32768) throw new IllegalArgumentException();
          complete(control.receipt(request,new JSONObject(raw)),null);
        } catch (Exception malformed) { complete(null,"uncertain"); }
        return true;
      }));
      ui.postDelayed(expired,12000);
      try { endpoint.send(msg); } catch (RemoteException lost) { close(true); }
    }

    void complete(JSONObject result,String error) {
      if (inFlight==null) return;
      ui.removeCallbacks(expired);
      inFlight=null;
      if (!current()) return;
      try {
        String state=result==null ? "" : result.optString("state");
        boolean ok=state.equals("observed") || state.equals("requested") || state.equals("active");
        worker.event("invoke",new JSONObject().put("ok",ok).put("data",result).put("error",error));
      } catch (org.json.JSONException impossible) { throw new AssertionError(impossible); }
    }

    void close(boolean notify) {
      if (pending==this) pending=null;
      if (active==this) active=null;
      ui.removeCallbacks(timeout);
      ui.removeCallbacks(expired);
      if (endpoint!=null) revoke(endpoint);
      endpoint=null;
      if (notify) complete(null,"revoked_or_uncertain");
      inFlight=null;
    }

    void revoke(Messenger target) {
      Message stop=Message.obtain();
      stop.what=2;
      try { target.send(stop); } catch (RemoteException ignored) {}
    }

    void finish(String state) {
      if (pending!=this) return;
      pending=null;
      ui.removeCallbacks(timeout);
      if ("active".equals(state)) {
        active=this;
      } else {
        declinedId=entry.getId();
        declinedJob=job;
        if (endpoint!=null) revoke(endpoint);
        endpoint=null;
      }
      if (!current()) return;
      try {
        worker.event("invoke",new JSONObject().put("id",entry.getId())
            .put("authorization",state).put("ok","active".equals(state)));
      } catch (org.json.JSONException impossible) { throw new AssertionError(impossible); }
    }
  }
}
