package com.termux.terminal;
import android.app.Activity;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import org.json.*;

class JNI {
 static {System.loadLibrary("pty");}
 static native int createSubprocess(String cmd,String dir,String[] args,String[] env,int[] pid,int rows,int cols,int w,int h);
 static native int waitFor(int pid);
}
public class Direct extends Activity {
  void log(String s){Log.i("DirectLab",s);}
  void terminal(Path dir,String script)throws Exception {
    String git=getApplicationInfo().nativeLibraryDir+"/libgit.so";
    String[] env={"PATH=/system/bin","HOME="+dir,"GIT="+git,"GIT_CONFIG_NOSYSTEM=1","GIT_PAGER=cat"};
    int[] pid=new int[1];
    int fd=JNI.createSubprocess("/system/bin/sh",dir.toString(),new String[]{"sh","-ec",script},env,pid,30,120,8,16);
    try(ParcelFileDescriptor master=ParcelFileDescriptor.adoptFd(fd);FileInputStream in=new FileInputStream(master.getFileDescriptor())){
      byte[] buf=new byte[1024];
      try{for(int n;(n=in.read(buf))>0;)log(new String(buf,0,n).trim());}
      catch(IOException e){if(!e.toString().contains("EIO"))throw e;}
    }
    log("pty="+JNI.waitFor(pid[0]));
  }
  void run()throws Exception {
    String token=getIntent().getStringExtra("nonce");
    if(token==null || !token.matches("[0-9a-f]{6}"))return;
    Path home=Files.createTempDirectory(getFilesDir().toPath(),"run");
    Path dir=Files.createTempDirectory(getFilesDir().toPath(),"work");
    Path canonical=dir.toRealPath();
    for(Path ancestor=dir;ancestor!=null;ancestor=ancestor.getParent())
      if(Files.isSymbolicLink(ancestor))log("link="+ancestor);
    if(!Files.isSameFile(canonical,dir))throw new IOException("workspace mismatch");
    log("canonical="+canonical);
    dir=canonical;
    Path note=dir.resolve("note.txt");
    boolean single=getIntent().getBooleanExtra("single",false);
    String prefix=single?"":"Title: ";
    Files.write(note,(prefix+"Blue\n").getBytes());
    try(InputStream in=getAssets().open("config.toml")){Files.copy(in,home.resolve("config.toml"));}
    terminal(dir,"$GIT --version; $GIT init -q --template=; $GIT add note.txt; $GIT status --short; echo Title: Blue >temp; printf '%s\\n' '--- temp' '+++ temp' '@@ -1 +1 @@' '-Title: Blue' '+Title: Green' | patch -p0; grep Green temp; rm temp");
    terminal(dir,"pwd -P; ls -ld /data/user/0 /data/data; readlink -f note.txt");
    String exe=getApplicationInfo().nativeLibraryDir+"/libprobe.so";
    ProcessBuilder pb=new ProcessBuilder(exe,"--listen","stdio://").directory(dir.toFile());
    pb.environment().clear();
    for(String key:new String[]{"HOME","TMPDIR","CODEX_HOME"})pb.environment().put(key,home.toString());
    pb.environment().put("PATH","/system/bin");pb.environment().put("SHELL","/system/bin/sh");
    pb.environment().put("GIT",getApplicationInfo().nativeLibraryDir+"/libgit.so");
    pb.redirectError(home.resolve("stderr").toFile());
    java.lang.Process child=pb.start();
    log("uid="+android.os.Process.myUid()+" sdk="+Build.VERSION.SDK_INT+" target="+getApplicationInfo().targetSdkVersion);
    Thread guard=new Thread(()->{try{Thread.sleep(280000);child.destroyForcibly();}catch(InterruptedException ok){}});
    guard.start();
    try{
      PrintWriter w=new PrintWriter(child.getOutputStream(),true);
      BufferedReader r=new BufferedReader(new InputStreamReader(child.getInputStream()));
      w.println(new JSONObject("{id:1,method:'initialize',params:{clientInfo:{name:'directlab',version:'1'}}}"));
      for(String line;(line=r.readLine())!=null;){
        JSONObject m=new JSONObject(line);
        if(m.has("error")){log(m.getJSONObject("error").optString("message").substring(0,Math.min(140,m.getJSONObject("error").optString("message").length())));break;}
        String method=m.optString("method");
        if(m.optInt("id")==1&&m.has("result")){
          w.println(new JSONObject("{method:'initialized'}"));
          JSONObject start=new JSONObject("{id:2,method:'thread/start',params:{ephemeral:true}}");
          start.getJSONObject("params").put("cwd",dir.toString());
          w.println(start);
        }else if(m.optInt("id")==2&&m.has("result")){
          JSONObject turn=new JSONObject("{id:3,method:'turn/start',params:{input:[{type:'text'}]}}");
          turn.getJSONObject("params").put("threadId",m.getJSONObject("result").getJSONObject("thread").getString("id"))
            .getJSONArray("input").getJSONObject(0).put("text","Change the title in note.txt from Blue to Sky"+token+", preserving the rest of the file. Work in the current directory.");
          w.println(turn);
        }else if(method.equals("item/completed")){
          JSONObject item=m.getJSONObject("params").getJSONObject("item");
          log(item.optString("type")+" "+item.optString("status")+" "+item.optInt("exitCode",-1));
        }else if(method.equals("turn/completed")){
          log("turn "+m.getJSONObject("params").getJSONObject("turn").optString("status"));break;
        }else if(method.equals("item/fileChange/requestApproval")){
          JSONObject params=m.getJSONObject("params");
          if(!params.isNull("grantRoot") || Files.isSymbolicLink(note) ||
              android.system.Os.stat(note.toString()).st_nlink!=1)throw new IOException("scope");
          java.util.concurrent.ArrayBlockingQueue<String> decision=new java.util.concurrent.ArrayBlockingQueue<>(1);
          log("request file approval");
          runOnUiThread(()->new android.app.AlertDialog.Builder(this)
             .setTitle("Codex file approval").setMessage("Allow this file change in the disposable test workspace?")
             .setPositiveButton("Allow once",(d,v)->decision.offer("accept"))
             .setNegativeButton("Decline",(d,v)->decision.offer("decline"))
             .setOnCancelListener(d->decision.offer("cancel")).show());
          String answer=decision.poll(90,TimeUnit.SECONDS);
          w.println(new JSONObject().put("id",m.get("id")).put("result",new JSONObject().put("decision",answer==null?"cancel":answer)));
        }else if(m.has("id")&&!method.isEmpty()){log("approval "+method);break;}
      }
    }finally{
      child.destroyForcibly();guard.interrupt();child.waitFor(3,TimeUnit.SECONDS);
      terminal(dir,"$GIT diff --numstat; $GIT diff --check");
      log("exact="+new String(Files.readAllBytes(note)).equals(prefix+"Sky"+token+"\n"));
    }
  }
  protected void onCreate(Bundle b){super.onCreate(b);
    String clip=getIntent().getStringExtra("clip");
    if(clip!=null){
      String text=new String(android.util.Base64.decode(clip,0));
      getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("lab",text));
      finish();return;
    }
    new Thread(()->{try{run();}catch(Exception e){log(e.getClass().getSimpleName());}}).start();}
}
