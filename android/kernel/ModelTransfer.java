package app.vivy.android;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

/** A user-initiated model exchange may outlive the visible Activity. No work is replayed by
 * this service. Only the existing conversation worker owns requests and checkpoints. */
public final class ModelTransfer extends Service {
  static volatile boolean active;
  @Override public void onDestroy() { active=false; super.onDestroy(); }
  private static final String CHANNEL="model-exchange";
  public IBinder onBind(Intent ignored) { return null; }
  public int onStartCommand(Intent unused,int flags,int id) {
    boolean zh="zh".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
    try {
      getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
          CHANNEL,zh?"模型请求":"Model requests",NotificationManager.IMPORTANCE_LOW));
      Intent open=new Intent(this,Main.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
      Notification note=new Notification.Builder(this,CHANNEL)
          .setSmallIcon(android.R.drawable.stat_sys_upload)
          .setContentTitle(zh?"Vivy 正在处理请求":"Vivy is working")
          .setContentText(zh?"返回会话查看进度":"Return to your chats to see progress")
          .setOnlyAlertOnce(true).setOngoing(true).setCategory(Notification.CATEGORY_PROGRESS)
          .setContentIntent(PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE)).build();
      startForeground(103,note);
      active=true;
    } catch (RuntimeException unavailable) {
      android.util.Log.w("VivyCore","Background transfer unavailable: "+unavailable.getClass().getSimpleName());
      stopSelf();
    }
    return START_NOT_STICKY;
  }
  @Override public void onTimeout(int id,int type) { stopSelf(); }
}
