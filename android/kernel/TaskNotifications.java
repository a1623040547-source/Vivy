package app.vivy.android;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.os.Build;
import java.util.UUID;
import org.json.JSONObject;

/** Quiet receipts, distinct from the transfer service's mandatory progress indicator. */
final class TaskNotifications {
  private static final String CHANNEL = "task-outcomes";
  private static final String ACTION = "app.vivy.android.SHOW_OUTCOME";
  private static final String ROOM = ACTION + ".ROOM";
  private static final int ID = 104;

  static JSONObject status(Context c) throws Exception {
    NotificationManager manager = c.getSystemService(NotificationManager.class);
    NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
    boolean granted = Build.VERSION.SDK_INT < 33 ||
        c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    boolean enabled = manager.areNotificationsEnabled();
    boolean allowed = channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    String state = TaskNotice.access(Build.VERSION.SDK_INT, granted, enabled, allowed);
    return new JSONObject().put("status", state).put("appEnabled", enabled)
        .put("channelBlocked", !allowed).put("scope", "background_task_outcomes");
  }

  static String receipt(Context context, String thread, String job, int rule) {
    SharedPreferences routes=context.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE);
    String saved=routes.getString("posted:"+thread+":"+rule,routes.getString("last:"+thread,""));
    return saved.startsWith(job+"/") ? "posted" : "unconfirmed";
  }

  static void afterSave(Main owner, String thread, JSONObject task, String result) {
    boolean scheduled = task.has("scheduledBy");
    String kind = TaskNotice.kind(task, thread, result, !scheduled && Main.reading(thread));
    if (kind.isEmpty() || owner.isDestroyed()) return;
    String job = task.optString("taskId");
    boolean delegated = TaskNotice.roomOrder(task);
    SessionLog trace=SessionLog.forTask(owner,thread,task);
    int rule=task.optInt("scheduledBy");
    // finishTask may run inside a larger transaction. Read back the committed task
    // on the workspace executor, so rollback and superseded outcomes remain silent.
    try {
      owner.workspace.execute(() -> {
        try {
          Context c = owner.getApplicationContext();
          if (!"available".equals(status(c).getString("status"))) {
            trace.scheduled("waiting","notification_blocked",rule);
            return;
          }
          try (Cursor row = owner.versions.db.rawQuery(
              "SELECT CASE WHEN (SELECT v FROM kv WHERE k='context.id')=? THEN " +
              "(SELECT v FROM kv WHERE k='task') ELSE (SELECT v FROM chat_state WHERE thread=? AND k='task') END",
              new String[]{thread, thread})) {
            if (!row.moveToFirst() || row.isNull(0)) return;
            JSONObject saved = new JSONObject(row.getString(0));
            if (!TaskNotice.current(saved,job,result) || !kind.equals(TaskNotice.kind(saved,thread,result,false))
                || delegated!=TaskNotice.roomOrder(saved) || scheduled!=saved.has("scheduledBy") || rule!=saved.optInt("scheduledBy")) return;
          }
          if (delegated) {
            String source=source(owner,thread,job,result);
            if (source==null || Main.readingSource(task.optString("roomOwner"))) return;
          }
          if (scheduled || !Main.reading(thread)) post(c, thread, job, kind, rule, trace,delegated,result);
        } catch (Exception unavailable) {
          trace.scheduled("error","notification_failed",rule);
          // Notification delivery cannot change the persisted task result.
        }
      });
    } catch (java.util.concurrent.RejectedExecutionException closed) {
      // The owning worker has already shut down.
    }
  }

  private static String source(Main host,String thread,String job,String result) throws Exception {
    var db=host.versions.db;
    try(Cursor row=db.rawQuery(TaskNotice.ROOM_ROUTE,new String[]{job,thread})) {
      if(!row.moveToFirst() || !result.equals(row.getString(3)))return null;
      String room=row.getString(0);
      JSONObject binding=new JSONObject(row.getString(2));
      String uid=binding.getString("sourceUid"), parent=binding.getString("thread");
      if(!row.getString(1).equals(uid+"/"+binding.getString("slot")))return null;
      try(Cursor match=db.rawQuery(TaskNotice.SOURCE,new String[]{room,uid,parent})){
        return match.moveToFirst()?parent:null;
      }
    }
  }

  static boolean delegated(Intent intent){return ROOM.equals(intent.getAction());}

  static synchronized boolean openSource(Main host,Intent intent) {
    try {
      String worker=destination(host,intent);
      if(worker==null || !delegated(intent))return false;
      SharedPreferences routes=host.getSharedPreferences(CHANNEL,Context.MODE_PRIVATE);
      String job=routes.getString("last:"+worker,"").split("/",2)[0];
      String source=source(host,worker,job,routes.getString("state:"+worker,""));
      return source!=null && Boolean.TRUE.equals(RoomOutcome.open(host,source));
    } catch(Exception unavailable){return false;}
  }

  private static synchronized void post(Context c, String thread, String job, String kind, int rule, SessionLog trace, boolean delegated, String result) {
    SharedPreferences routes = c.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE);
    String receipt = job + "/" + kind;
    String key="posted:"+thread+":"+rule;
    if (!TaskNotice.newReceipt(job, kind, routes.getString(key, routes.getString("last:" + thread, "")))) return;
    boolean zh = "zh".equals(c.getResources().getConfiguration().getLocales().get(0).getLanguage());
    String title = switch (kind) {
      case "reply" -> zh ? "有新回复" : "New reply";
      case "done" -> zh ? "任务已完成" : "Task completed";
      case "draft" -> zh ? "草稿已保存" : "Draft saved";
      case "attention" -> zh ? "任务需要你确认" : "Your input is needed";
      default -> zh ? "任务未完成" : "Task failed";
    };
    NotificationManager manager = c.getSystemService(NotificationManager.class);
    manager.createNotificationChannel(new NotificationChannel(CHANNEL, zh ? "任务结果" : "Task outcomes",
        NotificationManager.IMPORTANCE_LOW));
    String token = UUID.randomUUID().toString();
    Intent open = new Intent(c, ShellActivity.class).setAction(delegated?ROOM:ACTION)
        .setData(new android.net.Uri.Builder().scheme("vivy-outcome").authority("chat").appendPath(thread).build())
        .putExtra("ticket", token).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    PendingIntent tap = PendingIntent.getActivity(c, ID, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    // A restricted lock screen gets no identifiers, conversation text or actions.
    Notification redacted = new Notification.Builder(c, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle(title).build();
    Notification notice = new Notification.Builder(c, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle(title)
        .setContentText(zh ? "查看原会话" : "Open conversation")
        .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(redacted).setOnlyAlertOnce(true)
        .setAutoCancel(true).setContentIntent(tap).build();
    manager.notify(thread, ID, notice);
    // Tapping the newest notification should not erase another rule's delivery evidence.
    SharedPreferences.Editor saved=routes.edit().putString("last:" + thread, receipt)
        .putString("ticket:" + thread, token).putInt("rule:"+thread,rule);
    if(delegated)saved.putString("state:"+thread,result); else saved.remove("state:"+thread);
    if (rule>0) saved.putString(key,receipt);
    saved.apply();
    trace.scheduled("ok","notification_posted",rule);
  }

  static synchronized String destination(Context c, Intent intent) {
    if (intent == null || (!ACTION.equals(intent.getAction()) && !delegated(intent)) || intent.getData() == null) return null;
    String thread = intent.getData().getLastPathSegment();
    if (thread == null || thread.isEmpty()) return null;
    SharedPreferences routes = c.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE);
    if (delegated(intent)!=routes.contains("state:"+thread))return null;
    String token = routes.getString("ticket:" + thread, null);
    if (!TaskNotice.matches(token, intent.getStringExtra("ticket"))) return null;
    return thread;
  }

  static synchronized void finish(Context c, Intent intent, boolean opened) {
    String thread=destination(c,intent);
    if(thread==null)return; // A newer receipt may already own the slot.
    SharedPreferences routes=c.getSharedPreferences(CHANNEL,Context.MODE_PRIVATE);
    String job=routes.getString("last:"+thread,"").split("/",2)[0];
    if(opened)new SessionLog("",thread,job).scheduled("ok","notification_navigation_requested",routes.getInt("rule:"+thread,0));
    routes.edit().remove("ticket:" + thread).remove("state:"+thread).remove("rule:"+thread).apply();
  }

  static synchronized void forget(Context c, String thread) {
    try {
      c.getSystemService(NotificationManager.class).cancel(thread, ID);
    } catch (RuntimeException ignored) {
      // A failed system dismissal must not keep a deleted chat's ticket valid.
    }
    try {
      SharedPreferences routes=c.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE);
      SharedPreferences.Editor editor=routes.edit();
      for(String key:routes.getAll().keySet()) if(key.startsWith("posted:"+thread+":")) editor.remove(key);
      editor.remove("ticket:" + thread).remove("state:"+thread).remove("rule:"+thread).remove("last:" + thread).apply();
    } catch (RuntimeException ignored) {}
  }
}
