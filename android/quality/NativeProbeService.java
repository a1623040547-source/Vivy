package app.vivy.android;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import android.os.Process;
import java.lang.reflect.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs only code shipped in this installed APK. Fixture exceptions never cross the process
 * boundary.
 */
public final class NativeProbeService extends Service {
  private final AtomicBoolean used = new AtomicBoolean();

  @Override
  public IBinder onBind(Intent intent) {
    if (!Process.isIsolated()) return null;
    return new Binder() {
      @Override
      protected boolean onTransact(int code, Parcel in, Parcel out, int flags)
          throws RemoteException {
        if (code != NativeProbe.RUN) return super.onTransact(code, in, out, flags);
        String name = in.readString(), input = in.readString();
        IBinder sink = in.readStrongBinder();
        if (sink == null || !NativeProbe.valid(name, input) || !used.compareAndSet(false, true))
          return false;
        execute(name, input, sink);
        return true;
      }
    };
  }

  private String call(String name, String input) throws Exception {
    Class<?> target = Class.forName("app.vivy.android." + name, false, getClassLoader());
    Method method = target.getDeclaredMethod("run", String.class);
    if (!Modifier.isStatic(method.getModifiers())
        || !Modifier.isPublic(method.getModifiers())
        || method.getReturnType() != String.class) throw new NoSuchMethodException();
    return (String) method.invoke(null, input);
  }

  private void execute(String name, String input, IBinder sink) throws RemoteException {
    FutureTask<String> task = new FutureTask<>(() -> call(name, input));
    new Thread(task, "VivyProbe").start();
    String value = null;
    int status;
    try {
      value = task.get(4, TimeUnit.SECONDS);
      status =
          value != null && value.length() <= NativeProbe.LIMIT
              ? NativeProbe.OK
              : NativeProbe.BAD_RESULT;
    } catch (TimeoutException e) {
      task.cancel(true);
      status = NativeProbe.TIMED_OUT;
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      status =
          cause instanceof NoSuchMethodException || cause instanceof ClassNotFoundException
              ? NativeProbe.BAD_METHOD
              : NativeProbe.FAILED;
    } catch (InterruptedException e) {
      task.cancel(true);
      Thread.currentThread().interrupt();
      status = NativeProbe.FAILED;
    }
    Parcel result = Parcel.obtain();
    try {
      result.writeInt(status);
      if (status == NativeProbe.OK) result.writeString(value);
      sink.transact(NativeProbe.RESULT, result, null, IBinder.FLAG_ONEWAY);
    } finally {
      result.recycle();
    }
  }

  @Override
  public void onDestroy() {
    super.onDestroy();
    // The last caller has unbound. Discard any spawned threads and fixture static state.
    if (Process.isIsolated()) Process.killProcess(Process.myPid());
  }
}
