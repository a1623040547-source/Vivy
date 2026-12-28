package app.vivy.android;

import android.content.*;
import android.os.Bundle;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.os.*;
import static android.app.Activity.*;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CompileService extends android.app.Service {
  private static final String JOB = "job";
  private static final String JOB_NAME = "job-[0-9]{1,20}[.]bin";
  private static final AtomicBoolean working = new AtomicBoolean();
  private Engine compiler;
  private android.os.ResultReceiver progress;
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
    return new Intent(host, CompileService.class).putExtra(JOB, job.getName());
  }

  private File requestedJob(Bundle request) throws Exception {
    String name=request.getString(JOB);
    if (name == null || !name.matches(JOB_NAME)) return null;
    File file = new File(jobs(this), name);
    if (!file.equals(file.getCanonicalFile())) return null;
    StructStat stat = Os.lstat(file.getPath());
    if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_uid != android.os.Process.myUid()
        || stat.st_nlink != 1) return null;
    return file;
  }

  private final Messenger jobs=new Messenger(new Handler(Looper.getMainLooper(), message->{
    if(message.sendingUid!=android.os.Process.myUid())return true;
    Bundle request=message.getData();
    // Messenger bundles default to the platform loader. Both receivers are app subclasses.
    request.setClassLoader(getClassLoader());
    android.os.ResultReceiver done=request.getParcelable("done");
    if(done==null)return true;
    File file;
    try { file=requestedJob(request); }
    catch(Exception denied){ file=null; }
    if(file==null || !working.compareAndSet(false,true)) done.send(RESULT_CANCELED,null);
    else compile(file,request,done);
    return true;
  }));

  @Override public IBinder onBind(Intent intent){return jobs.getBinder();}

  private void compile(File file,Bundle request,android.os.ResultReceiver done){
    chinese="zh".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
    progress=request.getParcelable("progress");
    compiler = new Engine(getApplicationContext(), this::update);
    thread =
        new Thread(
            () -> {
              Intent result = new Intent();
              int code = RESULT_OK;
              try {
                result.putExtra("unsignedBytes", compiler.build(file));
                if(compiler.projectLock!=null && compiler.projectLock.length()<=96000)
                  result.putExtra("dependencyLock",compiler.projectLock);
              } catch (Exception | OutOfMemoryError failure) {
                code = RESULT_FIRST_USER;
                if(failure instanceof java.util.concurrent.TimeoutException)result.putExtra("compilerTimeout",true);
                String message = failure.getMessage();
                if (message == null) message = failure.getClass().getSimpleName();
                result.putExtra(
                    "diagnostic", message.substring(0, Math.min(1800, message.length())));
              } finally {
                working.set(false);
              }
              done.send(code,result.getExtras());
            },
            "Vivy compiler");
    thread.start();
  }

  private void update(int step, String en, String zh) {
    if (progress == null) return;
    Bundle data = new Bundle();
    data.putString("phase", chinese ? zh : en);
    progress.send(step, data);
  }

  @Override
  public void onDestroy() {
    if (compiler != null) compiler.cancel();
    if (thread != null) thread.interrupt();
    super.onDestroy();
  }
}
