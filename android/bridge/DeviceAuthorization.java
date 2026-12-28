package app.vivy.android;

import android.content.Intent;
import android.content.pm.*;
import android.os.*;
import org.json.JSONObject;

/** Open the bound app's consent UI. Neither launching nor RESULT_OK grants a capability. */
final class DeviceAuthorization {
  final ReturnToChat route = new ReturnToChat(30608);
  private Attempt pending;
  private String declinedJob, declinedId;

  static boolean supported(Main host, DeviceEntry entry) {
    try {
      ActivityInfo info=host.getPackageManager().getActivityInfo(entry.getComponent(),PackageManager.GET_META_DATA);
      return info.exported && info.enabled && info.metaData!=null &&
          info.metaData.getBoolean("app.vivy.localSession") &&
          entry.getId().equals(info.metaData.getString("app.vivy.id"));
    } catch (Exception absent) { return false; }
  }

  boolean begin(Main host, DeviceEntry entry, long binding) throws Exception {
    if (pending != null || !host.visible() || !host.hasWindow()) return false;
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
    boolean returned, checking, accepted;
    final Runnable timeout = () -> finish("unverified");

    Attempt(Main host, DeviceEntry entry, long binding, int uid) {
      this.host=host; this.entry=entry; this.binding=binding; this.uid=uid;
      worker=host.agent; owner=host.task.optString("thread"); job=host.task.optString("taskId");
    }

    boolean current() {
      return !host.isDestroyed() && host.running && host.agent==worker &&
          job.equals(host.task.optString("taskId")) && owner.equals(host.task.optString("thread"));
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
      if (pending!=this) {
        // A grant can arrive after cancellation or timeout. Revoke only its original endpoint.
        if (!accepted && msg.what==1 && msg.replyTo!=null) revoke(msg.replyTo);
        return true;
      }
      if (msg.what==2) { finish("revoked"); return true; }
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
        if (msg.sendingUid!=uid) return true;
      if (pending!=this) {
        // A grant can arrive after cancellation or timeout. Revoke only its original endpoint.
        if (!accepted && msg.what==1 && msg.replyTo!=null) revoke(msg.replyTo);
        return true;
      }
        try {
          String json=msg.getData().getString("result","");
          if (json.length()>16384) throw new IllegalArgumentException();
          JSONObject scope=new JSONObject(json);
          boolean active="active".equals(scope.optString("state")) &&
              scope.getJSONArray("packages").length()>0 && scope.optLong("remainingSeconds")>0 &&
              endpoint.getBinder().isBinderAlive() && valid();
          finish(active ? "active" : "inactive");
        } catch (Exception malformed) { finish("unverified"); }
        return true;
      }));
      try { endpoint.send(query); } catch (RemoteException lost) { finish("unavailable"); }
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
      accepted="active".equals(state);
      if (!accepted) {
        declinedId=entry.getId();
        declinedJob=job;
        if (endpoint!=null && !"revoked".equals(state)) revoke(endpoint);
      }
      endpoint=null;
      if (!current()) return;
      try {
        worker.event("invoke",new JSONObject().put("id",entry.getId())
            .put("authorization",state).put("ok","active".equals(state)));
      } catch (org.json.JSONException impossible) { throw new AssertionError(impossible); }
    }
  }
}
