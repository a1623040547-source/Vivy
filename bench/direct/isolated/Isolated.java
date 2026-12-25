package com.termux.terminal;

import android.app.*;
import android.content.*;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.util.concurrent.TimeUnit;

class JNI {
  static { System.loadLibrary("pty"); }
  static native int createSubprocess(String cmd,String dir,String[] args,String[] env,int[] pid,int rows,int cols,int w,int h);
  static native int waitFor(int pid);
}

/** Fixed eligibility probe only. No commands or filesystem paths accepted from callers. */
public class Isolated extends Activity implements ServiceConnection {
  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    bindService(new Intent(this, Probe.class), this, BIND_AUTO_CREATE);
  }
  public void onServiceConnected(ComponentName name, IBinder service) { finish(); }
  public void onServiceDisconnected(ComponentName name) { finish(); }
  @Override protected void onDestroy() { unbindService(this); super.onDestroy(); }

  public static class Probe extends Service {
    static final String TAG="VivyIsolation";
    @Override public IBinder onBind(Intent intent) {
      if (!android.os.Process.isIsolated()) return null;
      String script="printf 'b\\na\\n' | sort; id -u";
      Log.i(TAG,"isolated uid="+android.os.Process.myUid());
      try {
        ProcessBuilder builder=new ProcessBuilder("/system/bin/sh","-ec",script).directory(new File("/"));
        builder.environment().clear();
        builder.environment().put("PATH","/system/bin");
        java.lang.Process child=builder.start();
        if (!child.waitFor(2,TimeUnit.SECONDS)) child.destroyForcibly();
        else Log.i(TAG,"shell="+child.exitValue()+" "+new String(child.getInputStream().readAllBytes()));
      } catch(Exception e) { Log.i(TAG,"shell "+e); }
      try {
        int[] pid=new int[1];
        int fd=JNI.createSubprocess("/system/bin/sh","/",new String[]{"sh","-ec",script},
            new String[]{"PATH=/system/bin"},pid,24,80,8,16);
        try(ParcelFileDescriptor master=ParcelFileDescriptor.adoptFd(fd)) {
          Log.i(TAG,"pty="+JNI.waitFor(pid[0]));
        }
      } catch(Throwable e) { Log.i(TAG,"pty "+e); }
      Log.i(TAG,"done");
      return new Binder();
    }
  }
}
