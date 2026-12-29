package app.vivy.android;

import android.app.*;
import android.content.*;
import android.os.*;
import android.os.Process;

import java.io.*;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** No external source, path, argument, URI, or class name accepted. Synthetic fixture only. */
public final class Trial extends Activity {
  private static final String TAG="RoutineTrial";
  private static final int MAX=65536;
  // A fresh fixture install is one trial, even if Android recreates its Activity.
  private static final CompletableFuture<Void> done=new CompletableFuture<>();
  private static boolean started;
  @Override public void onCreate(Bundle state){
    super.onCreate(state);
    if(!Build.FINGERPRINT.contains("sdk")){finish();return;}
    done.thenRunAsync(this::finish,getMainExecutor());
    if(started)return;
    started=true;
    new Thread(()->{
      try{test();android.util.Log.i(TAG,"PASS");}
      catch(Throwable error){android.util.Log.e(TAG,"FAIL",error);}
      finally{done.complete(null);}
    }).start();
  }

  static String source(int scale){
    return "public final class Program {public static String run(String s){return Integer.toString(Integer.parseInt(s)*"+scale+");}}";
  }

  private static final int JNI=IBinder.FIRST_CALL_TRANSACTION+1;

  private static String pin(int version) {
    if(version==3)return Pinned.V3;
    if(version==7)return Pinned.V7;
    throw new SecurityException("Unknown fixture");
  }

  private void nativeTrial()throws Exception{
    String previous=null,proof=null;
    for(int version:new int[]{3,7}){
      String raw=new JSONObject().put("description","Native transform")
          .put("prompt","Fixed ARM64 fixture "+pin(version)).toString();
      RoutineFiles files=new RoutineFiles("root","isolated-test");
      files.add("native.json",()->raw);
      String digest=files.inspect(new JSONObject().put("name","native")).getString("digest");
      if(previous!=null){
        try{files.expect("native",previous);throw new AssertionError("Stale JNI version");}
        catch(ConcurrentModificationException ok){android.util.Log.i(TAG,"JNI stale rejected");}
      }
      RoutineFiles other=new RoutineFiles("root","another-project");
      other.add("native.json",()->raw);
      try{other.expect("native",digest);throw new AssertionError("Cross-project");}
      catch(ConcurrentModificationException ok){android.util.Log.i(TAG,"JNI other project rejected");}
      RoutineFiles.Invocation call=files.prepare(new JSONObject().put("owner","root")
          .put("name","native").put("digest",digest)
          .put("input",new JSONObject().put("stdin","19")),"root");
      // Fixture-only dispatch. The production shell route must reject this prompt-only document.
      try{call.command();throw new AssertionError("Unexpected command");}
      catch(IllegalArgumentException expected){}
      long start=SystemClock.elapsedRealtime();
      int value=execute(version);
      if(value!=19*version)throw new AssertionError("Wrong JNI output");
      JSONObject data=new JSONObject().put("digest",digest).put("status","ok").put("output",String.valueOf(value));
      JSONObject receipt=call.receipt(data);
      String current=receipt.getString("proof");
      if(!receipt.getBoolean("verified") || !digest.equals(receipt.getString("revision")) ||
          current.equals(proof) || !current.equals(RoutineFiles.receipt("run_routine",data,"19").getString("proof")) ||
          current.equals(RoutineFiles.receipt("run_routine",data,"20").getString("proof")))
        throw new AssertionError("Incorrect receipt");
      android.util.Log.i(TAG,"JNI revision="+version+" result="+value+" proof="+current+
          " isolatedMs="+(SystemClock.elapsedRealtime()-start));
      proof=current;
      previous=digest;
    }
  }

  private interface Case {void run()throws Exception;}
  private static void reject(String test,Class<?> type,Case step)throws Exception{
    try{step.run();throw new AssertionError(test);}
    catch(Exception expected){
      if(!type.isInstance(expected))throw expected;
      android.util.Log.i(TAG,test+" rejected");
    }
  }

  private void test()throws Exception{
    nativeTrial();
    reject("generic probe loader",NativeProbe.Failure.class,
        ()->NativeProbe.run(this,"RoutineProgram","{}"));
    reject("generic probe service",NativeProbe.Failure.class,
        ()->NativeProbe.run(this,"NativeProbeService","{}"));
    Path dir=Files.createTempDirectory(getFilesDir().toPath(),"workspace");
    try{
      Path doc=Files.createDirectory(dir.resolve(".routine")).resolve("transform.json");
      Path java=dir.resolve("Program.java");
      RoutineProgram adapter=new RoutineProgram();
      RoutineFiles files=new RoutineFiles("root","isolated-test");
      files.add("transform.json",()->new String(RoutineProgram.read(doc),"UTF-8"));
      JSONObject request=new JSONObject().put("owner","current").put("name","transform");
      JSONObject input=new JSONObject().put("stdin","19");
      request.put("input",input);
      String proof=null;
      for(int factor:new int[]{3,7}){
        byte[] code=source(factor).getBytes("UTF-8");
        String hash=Gateway.hash(code);
        String raw=RoutineFiles.candidate(new JSONObject().put("name","transform").put("document",
            new JSONObject().put("description","Transform").put("prompt","Reviewed source "+hash)));
        Files.write(java,code);
        Files.write(doc,raw.getBytes("UTF-8"));
        RoutineFiles trusted=new RoutineFiles("root","isolated-test");
        trusted.add("transform.json",()->raw);
        String revision=trusted.inspect(new JSONObject().put("name","transform")).getString("digest");
        RoutineProgram.Authority grant=(r,h)->revision.equals(r) && hash.equals(h);
        if(proof!=null)reject("stale revision",ConcurrentModificationException.class,
            ()->adapter.invoke(this,files,request,"root",()->RoutineProgram.read(java),grant));
        request.put("digest",revision);
        long t=SystemClock.elapsedRealtime();
        JSONObject result=adapter.invoke(this,files,request,"root",()->RoutineProgram.read(java),grant);
        android.util.Log.i(TAG,"compileAndRunMs="+(SystemClock.elapsedRealtime()-t));
        if(result.getJSONObject("data").getBoolean("cacheHit") ||
            !hash.equals(result.getJSONObject("data").getString("sourceDigest")))throw new AssertionError();
        String answer=result.getJSONObject("data").getString("output");
        String next=result.getString("proof");
        if(!result.getBoolean("verified") || !revision.equals(result.getString("revision")) ||
            next.equals(proof) || !answer.equals(String.valueOf(19*factor)))throw new AssertionError();
        android.util.Log.i(TAG,"version="+factor+" result="+answer+" proof="+next);
        proof=next;
        reject("revoked cache",SecurityException.class,()->adapter.invoke(this,files,request,"root",()->RoutineProgram.read(java),(r,h)->false));
        Files.write(java,source(11).getBytes("UTF-8"));
        reject("changed source",SecurityException.class,()->adapter.invoke(this,files,request,"root",()->RoutineProgram.read(java),grant));
        Files.write(java,code);
        input.put("stdin","20");
        t=SystemClock.elapsedRealtime();
        JSONObject warm=adapter.invoke(this,files,request,"root",()->RoutineProgram.read(java),grant);
        android.util.Log.i(TAG,"cachedRunMs="+(SystemClock.elapsedRealtime()-t));
        if(!warm.getJSONObject("data").getBoolean("cacheHit"))throw new AssertionError();
        if(next.equals(warm.getString("proof")) ||
           !warm.getJSONObject("data").getString("output").equals(String.valueOf(20*factor)))throw new AssertionError();
        input.put("stdin","invalid");
        reject("program exception",NativeProbe.Failure.class,()->adapter.invoke(this,files,request,"root",()->RoutineProgram.read(java),grant));
        input.put("stdin","19");
        if(factor==7){
          int[] checks={0};
          reject("revoked before receipt",SecurityException.class,
              ()->adapter.invoke(this,files,request,"root",()->RoutineProgram.read(java),(r,h)->grant.permits(r,h) && ++checks[0]<3));
          java.lang.reflect.Field field=RoutineProgram.class.getDeclaredField("cached");
          field.setAccessible(true);
          ((byte[])field.get(adapter))[0]^=1;
          if(!next.equals(adapter.invoke(this,files,request,"root",()->RoutineProgram.read(java),grant).getString("proof")))throw new AssertionError();
          android.util.Log.i(TAG,"corrupt cache rebuilt");
        }
      }
    }finally{RoutineProgram.remove(dir.toFile());}
  }

  private int execute(int version)throws Exception{
    CompletableFuture<IBinder> ready=new CompletableFuture<>();
    ServiceConnection conn=new ServiceConnection(){
      public void onServiceConnected(ComponentName n,IBinder b){ready.complete(b);}
      public void onServiceDisconnected(ComponentName n){ready.completeExceptionally(new IOException("Disconnected"));}
      public void onBindingDied(ComponentName n){ready.completeExceptionally(new IOException("Binding died"));}
      public void onNullBinding(ComponentName n){ready.completeExceptionally(new IOException("Empty binding"));}
    };
    Context app=getApplicationContext();
    if(!app.bindIsolatedService(new Intent(app,Isolate.class),BIND_AUTO_CREATE,
        "unit"+UUID.randomUUID().toString().replace("-",""),getMainExecutor(),conn))throw new IOException("Bind failed");
    try{
      IBinder target=ready.get(30,TimeUnit.SECONDS);
      Parcel in=Parcel.obtain(),out=Parcel.obtain();
      try{
        in.writeInt(version);
        if(!target.transact(JNI,in,out,0))throw new IOException("Call rejected");
        int uid=out.readInt(),answer=out.readInt();
        if(uid==Process.myUid() || out.dataAvail()!=0)throw new SecurityException("Isolation failed");
        android.util.Log.i(TAG,"isolatedUid="+uid);
        return answer;
      }finally{in.recycle();out.recycle();}
    }finally{app.unbindService(conn);}
  }

  public static final class Isolate extends Service {
    private static native int apply(int n);

    private int invoke(int version)throws Exception{
      String expected=pin(version);
      File file=new File(getApplicationInfo().nativeLibraryDir,"libtrial"+version+".so");
      if(!file.isFile() || file.length()>MAX ||
          !expected.equals(Gateway.hash(Files.readAllBytes(file.toPath()))))
        throw new SecurityException("Unexpected library");
      System.load(file.getAbsolutePath());
      return apply(19);
    }

    @Override public IBinder onBind(Intent intent){
      if(!Process.isIsolated())return null;
      return new Binder(){
        private boolean used;
        @Override protected synchronized boolean onTransact(int code,Parcel data,Parcel reply,int flags)throws RemoteException{
          if(code!=JNI)return super.onTransact(code,data,reply,flags);
          if(used || !Process.isIsolated() || data.dataSize()>MAX+4)return false;
          used=true;
          if(data.dataSize()!=4)return false;
          try{
            int result=invoke(data.readInt());
            reply.writeInt(Process.myUid());reply.writeInt(result);
            return true;
          }catch(Exception bad){throw new IllegalStateException(bad);}
        }
      };
    }
  }
}
