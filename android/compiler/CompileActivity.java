package app.vivy.android;

import android.content.*;
import android.os.Bundle;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import androidx.activity.ComponentActivity;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CompileActivity extends ComponentActivity {
  private static final String JOB = "job";
  private static final String JOB_NAME = "job-[0-9]{1,20}[.]bin";
  private static final AtomicBoolean working = new AtomicBoolean();
  private Engine compiler;
  private BuildTip tip;
  private boolean chinese;
  private Thread thread;

  private static File jobs(Context context) throws IOException {
    File folder = new File(context.getCacheDir().getCanonicalFile(), "compile-jobs");
    if (!folder.equals(folder.getCanonicalFile())) throw new IOException("Invalid compiler cache");
    return folder;
  }

  static File createJob(Main host) throws IOException {
    File folder = jobs(host);
    if (!folder.isDirectory() && !folder.mkdir()) throw new IOException("Cannot create compiler cache");
    File[] old = folder.listFiles();
    if (old != null) {
      long cutoff = System.currentTimeMillis() - 86400000L;
      for (File f : old) if (f.getName().matches(JOB_NAME) && f.lastModified() < cutoff) f.delete();
    }
    return File.createTempFile("job-", ".bin", folder);
  }

  static Intent request(Main host, File job) {
    return new Intent(host, CompileActivity.class).putExtra(JOB, job.getName());
  }

  private File requestedJob() throws Exception {
    // Only Main can select a file, and only by name within the private compiler cache.
    if (!AppIdentity.VIVY.equals(getCallingPackage())
        || !AppIdentity.VIVY.equals(getPackageName())
        || !new ComponentName(this, Main.class).equals(getCallingActivity())) return null;
    if ((getIntent().getFlags() & Intent.FLAG_ACTIVITY_FORWARD_RESULT) != 0) return null;
    String name = getIntent().getStringExtra(JOB);
    if (name == null || !name.matches(JOB_NAME)) return null;
    File file = new File(jobs(this), name);
    if (!file.equals(file.getCanonicalFile())) return null;
    StructStat stat = Os.lstat(file.getPath());
    if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_uid != android.os.Process.myUid()
        || stat.st_nlink != 1) return null;
    return file;
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    final File file;
    try {
      file = state == null ? requestedJob() : null;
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
                result.putExtra("unsignedBytes", compiler.build(file));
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
