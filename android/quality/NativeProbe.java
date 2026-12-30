package app.vivy.android;

import android.content.*;
import android.os.*;
import android.os.Process;
import java.util.UUID;
import java.util.concurrent.*;

/** One isolated service instance per fixture. Only the caller compares the expected value. */
final class NativeProbe extends Binder implements ServiceConnection {
  static final int LIMIT = 8192;
  static final int RUN = FIRST_CALL_TRANSACTION;
  static final int RESULT = RUN + 1, SHELL = RUN + 2, PROGRAM = RUN + 3;
  static final int OK = 0, BAD_METHOD = 1, FAILED = 2, TIMED_OUT = 3, BAD_RESULT = 4;

  static final class Unavailable extends Exception {
    Unavailable() {
      super("Isolated Android probe service unavailable.");
    }
  }

  static final class Failure extends IllegalStateException {
    private Failure(String reason) {
      super(reason);
    }
  }

  private final CompletableFuture<IBinder> service = new CompletableFuture<>();
  private final CompletableFuture<String> result = new CompletableFuture<>();

  static boolean valid(String name, String input) {
    return name != null
        && name.matches("[A-Za-z_][A-Za-z0-9_]{0,63}")
        && input != null
        && input.length() <= LIMIT;
  }

  static String run(Context context, String name, String input) throws Exception {
    return isolated(context, RUN, name, input, "", null,null);
  }

  static String shell(Context context, String cmd, String stdin) throws Exception {
    return shell(context,cmd,stdin,null);
  }

  interface Gate { void verify() throws Exception; }
  static String shell(Context context, String cmd, String stdin, Gate gate) throws Exception {
    return isolated(context, SHELL, "shell", cmd, stdin, null,gate);
  }

  static String program(Context context, RoutineProgram.Dispatch dispatch) throws Exception {
    return isolated(context, PROGRAM, "Program", "", "", dispatch,null);
  }

  private static String isolated(Context context, int operation, String name, String input, String stdin,
                                 RoutineProgram.Dispatch dispatch, Gate gate) throws Exception {
    if (Looper.myLooper() == Looper.getMainLooper())
      throw new IllegalStateException("Run probes off the main thread.");
    if (!valid(name, input)) throw new IllegalArgumentException("Invalid native probe fixture.");
    Context app = context.getApplicationContext();
    NativeProbe call = new NativeProbe();
    Intent intent = new Intent(app, NativeProbeService.class);
    try {
      boolean bound;
      try {
        if (Build.VERSION.SDK_INT >= 29) {
          String id = "probe" + UUID.randomUUID().toString().replace("-", "");
          bound =
              app.bindIsolatedService(
                  intent, Context.BIND_AUTO_CREATE, id, app.getMainExecutor(), call);
        } else {
          bound = app.bindService(intent, call, Context.BIND_AUTO_CREATE);
        }
      } catch (RuntimeException unavailable) {
        throw new Unavailable();
      }
      if (!bound) throw new Unavailable();
      return call.invoke(operation, name, input, stdin, dispatch,gate);
    } finally {
      try {
        app.unbindService(call);
      } catch (IllegalArgumentException alreadyUnbound) {
        // The system may reject the binding before registering a connection.
      }
    }
  }

  private String invoke(int operation, String name, String input, String stdin, RoutineProgram.Dispatch dispatch, Gate gate) throws Exception {
    IBinder endpoint;
    try {
      endpoint = service.get(3, TimeUnit.SECONDS);
    } catch (TimeoutException e) {
      throw new Unavailable();
    }
    if (endpoint == null || endpoint instanceof Binder) throw new Unavailable();
    Parcel request = Parcel.obtain();
    try {
      request.writeString(name);
      request.writeString(operation == PROGRAM ? dispatch.checkedPayload() : input);
      if (operation == SHELL) request.writeString(stdin);
      request.writeStrongBinder(this);
      if (gate!=null) gate.verify();
      if (!endpoint.transact(operation, request, null, FLAG_ONEWAY)) throw new Unavailable();
    } catch (RemoteException e) {
      throw new Unavailable();
    } finally {
      request.recycle();
    }
    try {
      return result.get(5, TimeUnit.SECONDS);
    } catch (TimeoutException e) {
      throw new Failure("Native probe did not respond.");
    } catch (ExecutionException e) {
      if (e.getCause() instanceof Failure) throw (Failure) e.getCause();
      throw new Failure("Native probe execution failed.");
    }
  }

  @Override
  public void onServiceConnected(ComponentName component, IBinder binder) {
    service.complete(binder);
  }

  @Override
  public void onNullBinding(ComponentName component) {
    service.complete(null);
  }

  @Override
  public void onBindingDied(ComponentName component) {
    onServiceDisconnected(component);
  }

  @Override
  public void onServiceDisconnected(ComponentName component) {
    service.complete(null);
    result.completeExceptionally(new Failure("Native probe process exited."));
  }

  @Override
  protected boolean onTransact(int code, Parcel in, Parcel out, int flags) throws RemoteException {
    if (code != RESULT) return super.onTransact(code, in, out, flags);
    if (getCallingUid() == Process.myUid()
        || (Build.VERSION.SDK_INT >= 34 && !Process.isIsolatedUid(getCallingUid()))) return false;
    int status = in.readInt();
    if (status == OK) {
      String value = in.readString();
      if (value != null && value.length() <= LIMIT) {
        result.complete(value);
        return true;
      }
      status = BAD_RESULT;
    }
    String reason =
        switch (status) {
          case BAD_METHOD -> "Native probe needs public static String run(String input).";
          case TIMED_OUT -> "Native probe exceeded four seconds.";
          case BAD_RESULT -> "Native probe must return a string of at most 8192 characters.";
          default -> "Native probe execution failed.";
        };
    result.completeExceptionally(new Failure(reason));
    return true;
  }
}
