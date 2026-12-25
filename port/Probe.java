package com.termux.terminal;
import android.app.Activity;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
class JNI {
 static {System.loadLibrary("pty");}
 static native int createSubprocess(String cmd,String dir,String[] args,String[] env,int[] pid,int rows,int cols,int w,int h);
 static native int waitFor(int pid);
}
public class Probe extends Activity {
 void out(String s){Log.i("VivyPort",s);}
 void pty(String cmd,String...argv)throws Exception{
  long t=SystemClock.elapsedRealtime();
  int[] pid=new int[1];
  int fd=JNI.createSubprocess(cmd,getFilesDir().getPath(),argv,new String[]{"PATH=/system/bin","HOME="+getFilesDir()},pid,25,80,8,16);
  try(ParcelFileDescriptor master=ParcelFileDescriptor.adoptFd(fd); FileInputStream f=new FileInputStream(master.getFileDescriptor())){
   byte[] b=new byte[4096]; StringBuilder result=new StringBuilder();
   try{int k;while((k=f.read(b))>0)result.append(new String(b,0,k));}catch(IOException e){if(!e.toString().contains("EIO"))throw e;}
   out("pty "+cmd+" exit="+JNI.waitFor(pid[0])+" ms="+(SystemClock.elapsedRealtime()-t)+" "+result.toString().trim().replace('\n',' '));
  }
 }
 void run()throws Exception{
  out("uid="+android.os.Process.myUid()+" target="+getApplicationInfo().targetSdkVersion+" abi="+Build.SUPPORTED_ABIS[0]+" api="+Build.VERSION.SDK_INT);
  pty("/system/bin/sh","sh","-c","id; echo hello | tr a-z A-Z; test -d /data/data/com.termux/files/usr && echo prefix || echo no-prefix");
  String exe=getApplicationInfo().nativeLibraryDir+"/libprobe.so";
  File copy=new File(getFilesDir(),"probe");
  Files.copy(Paths.get(exe),copy.toPath(),StandardCopyOption.REPLACE_EXISTING);
  out("chmod owner="+copy.setExecutable(true,true));
  pty(copy.getPath(),"probe");
  pty(exe,"probe");
  for(int i=0;i<5;i++){
   long t=SystemClock.elapsedRealtime();
   java.lang.Process p=new ProcessBuilder(exe).directory(getFilesDir()).redirectErrorStream(true).start();
   Thread guard=new Thread(()->{try{Thread.sleep(20000);p.destroyForcibly();}catch(InterruptedException ok){}});guard.start();p.waitFor();guard.interrupt();
   BufferedReader in=new BufferedReader(new InputStreamReader(p.getInputStream()));
   String line;while((line=in.readLine())!=null)out(line);
   out("exec status="+p.exitValue()+" ms="+(SystemClock.elapsedRealtime()-t));
  }
  java.lang.Process sleeper=new ProcessBuilder("/system/bin/sleep","10").start();
  sleeper.destroyForcibly();
  out("reaped="+sleeper.waitFor(2,TimeUnit.SECONDS)+" pssKB="+Debug.getPss()+" DONE");
 }
 protected void onCreate(Bundle b){super.onCreate(b);new Thread(()->{try{run();}catch(Throwable t){Log.e("VivyPort","failed",t);}}).start();}
}
