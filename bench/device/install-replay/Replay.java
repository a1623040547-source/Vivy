package qa.vivy.receipts;

import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.os.Bundle;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** Test APK only. No changes to the host, installer permissions, or saved receipt. */
public final class Replay extends Instrumentation {
  private String target;
  private SharedPreferences records;

  @Override public void onCreate(Bundle args) {
    super.onCreate(args);
    target = args.getString("id", "");
    start();
  }

  private void note(String line) {
    Bundle result = new Bundle();
    result.putString("line", line);
    sendStatus(1, result);
  }

  private JSONObject receipt() throws Exception {
    return new JSONObject(records.getString("install:" + target, ""));
  }

  private static void require(boolean valid, String why) {
    if (!valid) throw new IllegalStateException(why);
  }

  private void replay(int session, int status) throws Exception {
    Context host = getTargetContext();
    Intent result = new Intent().setClassName(host, "app.vivy.android.Updates")
        .putExtra("projectTarget", target).putExtra("vivySession", session)
        .putExtra(PackageInstaller.EXTRA_SESSION_ID, session)
        .putExtra(PackageInstaller.EXTRA_STATUS, status);
    host.getPackageManager().getReceiverInfo(result.getComponent(), 0);
    CountDownLatch finished = new CountDownLatch(1);
    host.sendOrderedBroadcast(result, null, new BroadcastReceiver() {
      @Override public void onReceive(Context context, Intent intent) {
        finished.countDown();
      }
    }, null, 0, null, null);
    require(finished.await(5, TimeUnit.SECONDS), "Broadcast timeout");
  }

  private JSONObject waitForChange(JSONObject old, int seconds) throws Exception {
    for (int n = 0; n < seconds * 5; n++) {
      Thread.sleep(200);
      JSONObject now = receipt();
      if (!old.toString().equals(now.toString())) return now;
    }
    throw new IllegalStateException("No new receipt");
  }

  private void verify() throws Exception {
    require(target.matches("local[.]qa[.][a-z][a-z0-9_]*"), "Use an isolated QA package");
    Context host = getTargetContext();
    records = host.getSharedPreferences("project.signing", Context.MODE_PRIVATE);
    JSONObject a = receipt();
    note("A " + a);
    require(target.equals(a.getString("packageId")) && "cancelled".equals(a.getString("status")),
        "Cancel A in Android first");
    host.startActivity(new Intent().setClassName(host, "app.vivy.android.Main")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    JSONObject b = waitForChange(a, 240);
    note("B " + b);
    for (String key : new String[]{"chat", "sha256", "revision", "packageId", "versionCode"})
      require(a.get(key).equals(b.get(key)), "Changed " + key);
    require(a.getInt("session") != b.getInt("session") && !a.getString("task").equals(b.getString("task"))
        && "pending".equals(b.getString("status")), "Not a distinct pending attempt");

    Thread.sleep(5500); // Give Android time to display the second confirmation.
    PackageInstaller installer = host.getPackageManager().getPackageInstaller();
    for (int status : new int[]{PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED}) {
      replay(a.getInt("session"), status);
      Thread.sleep(400);
      JSONObject after = receipt();
      note("late A status=" + status + " after=" + after);
      require(after.toString().equals(b.toString()) && installer.getSessionInfo(b.getInt("session")) != null,
          "Stale result affected B");
    }
    note("pending verified");
    JSONObject last = waitForChange(b, 120);
    note("terminal " + last);
    require("installed".equals(last.getString("status"))
        && last.toString().equals(b.put("status", "installed").toString()), "Wrong final receipt");
    Thread.sleep(25000); // Let the driver collect the tool reply before Android stops instrumentation.
  }

  @Override public void onStart() {
    try {
      verify();
      finish(0, new Bundle());
    } catch (Exception e) {
      note("FAIL " + e);
      finish(1, new Bundle());
    }
  }
}
