package app.vivy.android;

import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import androidx.activity.ComponentActivity;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CompileActivity extends ComponentActivity {
  private static final int ACCESS =
      Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
  private static final AtomicBoolean working = new AtomicBoolean();
  private Engine compiler;
  private BuildTip tip;
  private boolean chinese;
  private Thread thread;

  private Uri exchange(String caller) throws Exception {
    // Only the system-supplied result recipient identifies the requesting app.
    if (!AppIdentity.member(caller) || !getPackageName().equals(caller)
        || !new ComponentName(this, Main.class).equals(getCallingActivity())) return null;
    Intent request = getIntent();
    int flags = request.getFlags();
    if ((flags & ACCESS) != ACCESS
        || (flags
                & (Intent.FLAG_ACTIVITY_FORWARD_RESULT
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
            != 0) return null;
    String raw = request.getDataString();
    String authority = caller + ".files";
    String prefix = "content://" + authority + "/shared/compile/";
    if (raw == null || !raw.startsWith(prefix)) return null;
    String name = raw.substring(prefix.length());
    if (!name.matches("job-[0-9]{1,20}[.]bin")) return null;
    Uri file = Uri.parse(raw);
    PackageManager pm = getPackageManager();
    ProviderInfo provider = pm.resolveContentProvider(authority, 0);
    if (provider == null
        || !caller.equals(provider.packageName)
        || provider.exported
        || !provider.grantUriPermissions) return null;
    int uid = android.os.Process.myUid();
    {
      // The stock compiler shares the app UID. URI grants alone cannot confine it.
      if (provider.applicationInfo.uid != uid) return null;
      File job = new File(new File(getCacheDir().getCanonicalFile(), "shared/compile"), name);
      if (!job.equals(job.getCanonicalFile())) return null;
      StructStat stat = Os.lstat(job.getPath());
      if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_uid != uid || stat.st_nlink != 1)
        return null;
    }
    return file;
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    String caller = getCallingPackage();
    final Uri file;
    try {
      file = state == null ? exchange(caller) : null;
      if (file == null || !working.compareAndSet(false, true)) {
        finish();
        return;
      }
    } catch (Exception denied) {
      finish();
      return;
    }
    chinese = "zh".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
    tip = BuildTip.compile(this);
    compiler = new Engine(getApplicationContext(), this::update);
    thread =
        new Thread(
            () -> {
              Intent result = new Intent();
              int code = RESULT_OK;
              try {
                compiler.build(file);
              } catch (Exception | OutOfMemoryError failure) {
                code = RESULT_FIRST_USER;
                String message = failure.getMessage();
                if (message == null) message = failure.getClass().getSimpleName();
                result.putExtra(
                    "diagnostic", message.substring(0, Math.min(1800, message.length())));
              } finally {
                working.set(false);
              }
              int outcome = code;
              runOnUiThread(
                  () -> {
                    if (!isFinishing() && !isDestroyed()) {
                      setResult(outcome, result);
                      finish();
                    }
                  });
            },
            "Vivy compiler");
    thread.start();
  }

  private void update(int step, String en, String zh) {
    runOnUiThread(
        () -> {
          if (!isFinishing() && !isDestroyed()) tip.step(step, chinese ? zh : en);
        });
  }

  @Override
  protected void onDestroy() {
    if (compiler != null) compiler.cancel();
    if (thread != null) thread.interrupt();
    super.onDestroy();
  }
}
