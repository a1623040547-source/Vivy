package app.vivy.android;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import android.os.Process;
import java.lang.reflect.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Single-use isolated UID. Only an explicit shell transaction can start a child.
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
        if (code != NativeProbe.RUN && code != NativeProbe.SHELL && code != NativeProbe.PROGRAM) return super.onTransact(code, in, out, flags);
        String name = in.readString(), input = in.readString();
        String stdin = code == NativeProbe.SHELL ? in.readString() : "";
        if (stdin == null || stdin.length() > 96000) return false;
        IBinder sink = in.readStrongBinder();
        if (in.dataAvail()!=0 || sink == null || !NativeProbe.valid(name, input) || !used.compareAndSet(false, true))
          return false;
        execute(code, name, input, stdin, sink);
        return true;
      }
    };
  }

  private volatile java.lang.Process child;

  private String shell(String command, String stdin) throws Exception {
    if (!Process.isIsolated() || command.length()>1024) throw new SecurityException();
    ProcessBuilder builder=new ProcessBuilder("/system/bin/sh","-c",command)
        .directory(new java.io.File("/")).redirectErrorStream(true);
    builder.environment().clear();
    builder.environment().put("PATH","/system/bin");
    java.lang.Process p=child=builder.start();
    try {
      // Pump independently so a child that fills stdout before reading cannot deadlock.
      Thread writer=new Thread(()->{
        try (java.io.OutputStream stream=p.getOutputStream()) {
          stream.write(stdin.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException closed) { /* e.g. head exited early */ }
      });
      writer.start();
      java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
      Thread reader=new Thread(()->{
        try (java.io.InputStream stream=p.getInputStream()) {
          byte[] buffer=new byte[1024];
          for (int n;(n=stream.read(buffer))!=-1;) {
            if (out.size()+n>4096) { out.write(buffer,0,4097-out.size()); p.destroyForcibly(); break; }
            out.write(buffer,0,n);
          }
        } catch (java.io.IOException ignored) {}
      });
      reader.start();
      boolean done=p.waitFor(3,TimeUnit.SECONDS);
      if (!done) p.destroyForcibly();
      reader.join(200);
      String status=!done || reader.isAlive() ? "timeout" : out.size()>4096 ? "quota"
          : p.exitValue()==0 ? "ok" : "exit_"+p.exitValue();
      String value=out.toString("UTF-8");
      org.json.JSONObject result=new org.json.JSONObject().put("status",status).put("output",value);
      if (result.toString().length()>NativeProbe.LIMIT)
        return result.put("status","quota").put("output","").toString();
      return result.toString();
    } finally {
      if (p.isAlive()) p.destroyForcibly();
      child=null;
    }
  }

  // Not a public run(String) target. Only the dedicated, unexported Binder path
  // can reach the loader. The program has no host class loader as a parent.
  private String program(String payload) throws Exception {
    if (!Process.isIsolated()) throw new SecurityException();
    org.json.JSONObject data=new org.json.JSONObject(payload);
    byte[] dex=android.util.Base64.decode(data.getString("dex"),android.util.Base64.NO_WRAP);
    if (dex.length==0 || dex.length>5120 || !Gateway.hash(dex).equals(data.getString("hash")))
      throw new SecurityException();
    ClassLoader loader=new dalvik.system.InMemoryDexClassLoader(java.nio.ByteBuffer.wrap(dex),
        ClassLoader.getSystemClassLoader().getParent());
    Class<?> type=loader.loadClass("Program");
    if (type.getClassLoader()!=loader) throw new SecurityException();
    Method entry=type.getDeclaredMethod("run",String.class);
    if (!Modifier.isPublic(entry.getModifiers()) || !Modifier.isStatic(entry.getModifiers())
        || entry.getReturnType()!=String.class) throw new NoSuchMethodException();
    return (String)entry.invoke(null,data.getString("stdin"));
  }

  private String call(String name, String input) throws Exception {
    Class<?> target = Class.forName("app.vivy.android." + name, false, getClassLoader());
    Method method = target.getDeclaredMethod("run", String.class);
    if (!Modifier.isStatic(method.getModifiers())
        || !Modifier.isPublic(method.getModifiers())
        || method.getReturnType() != String.class) throw new NoSuchMethodException();
    return (String) method.invoke(null, input);
  }

  private void execute(int operation, String name, String input, String stdin, IBinder sink) throws RemoteException {
    FutureTask<String> task = new FutureTask<>(() -> switch (operation) {
      case NativeProbe.SHELL -> shell(input, stdin);
      case NativeProbe.PROGRAM -> program(input);
      case NativeProbe.RUN -> call(name, input);
      default -> throw new IllegalArgumentException();
    });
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
    java.lang.Process p=child;
    if (p!=null) p.destroyForcibly();
    super.onDestroy();
    // The last caller has unbound. Discard any spawned threads and fixture static state.
    if (Process.isIsolated()) Process.killProcess(Process.myPid());
  }
}
