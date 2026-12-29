package app.vivy.android;

import android.content.Context;
import android.content.SharedPreferences;

// A local preference, independent of project snapshots, model-writable settings and turn checkpoints.
final class AgentAccess {
  private final Main host;

  AgentAccess(Main host) {
    this.host = host;
  }

  private SharedPreferences preferences() {
    return host.getSharedPreferences("agent_access", Context.MODE_PRIVATE);
  }

  boolean full() {
    return preferences().getBoolean("full", true);
  }

  long epoch() { return preferences().getLong("accessEpoch", 0); }

  void setFull(boolean enabled) {
    if(enabled!=full()){
      preferences().edit().putLong("accessEpoch",epoch()+1).putBoolean("full", enabled).apply();
      if(enabled)RoomThreads.changed();
    }
    if (!enabled) host.bridge.authorization.withdraw(null);
  }

  boolean automatic() {
    return host.running && host.authorized && !host.isFinishing() && !host.isDestroyed()
        && host.task != null && host.thread.equals(host.task.optString("thread")) && full();
  }

  void review(String title, String detail, Runnable execute, Runnable decline) {
    if (automatic()) execute.run();
    else host.dialog(title, detail, execute, decline);
  }
}
