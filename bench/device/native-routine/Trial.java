package app.vivy.android;

import android.app.*;
import android.content.*;
import android.os.*;
import android.os.Process;
import dalvik.system.InMemoryDexClassLoader;
import java.io.*;
import java.nio.ByteBuffer;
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
    return "public final class Transform {public static int apply(int n){return n*"+scale+";}}";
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
      int value=execute(null,version);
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

  private void test()throws Exception{
    nativeTrial();
    String prior=null;
    for(int factor:new int[]{3,7}){
      long start=SystemClock.elapsedRealtime();
      String code=source(factor);
      String raw=new JSONObject().put("description","Fixture "+factor)
          .put("prompt","Run reviewed transform "+Gateway.hash(code.getBytes("UTF-8"))).toString();
      RoutineFiles unit=new RoutineFiles("root","isolated-test");
      unit.add("transform.json",()->raw);
      String digest=unit.inspect(new JSONObject().put("name","transform")).getString("digest");
      if(prior!=null){
        try{unit.expect("transform",prior);throw new AssertionError("Stale revision");}
        catch(ConcurrentModificationException expected){android.util.Log.i(TAG,"stale rejected");}
      }
      prior=digest;
      File job=Files.createTempDirectory(getCacheDir().toPath(),"compile").toFile();
      try{
        Engine engine=new Engine(this,(n,en,zh)->android.util.Log.i(TAG,en),job);
        String sdk=engine.tools()+"/android/android.jar";
        Path src=Files.createDirectory(job.toPath().resolve("src"));
        Files.write(src.resolve("Transform.java"),code.getBytes("UTF-8"));
        File dex=engine.compile(src.toFile(),Files.createDirectory(job.toPath().resolve("r")).toFile(),
            sdk,sdk,Collections.emptyList());
        File file=new File(dex,"classes.dex");
        if(file.length()==0 || file.length()>MAX)throw new IOException("Unexpected dex size");
        byte[] bytes=Files.readAllBytes(file.toPath());
        long compiled=SystemClock.elapsedRealtime();
        android.util.Log.i(TAG,"DEX ready, bytes="+bytes.length);
        unit.expect("transform",digest);
        int n=execute(bytes,0);
        if(n!=factor*19)throw new AssertionError("Wrong result");
        android.util.Log.i(TAG,"version="+factor+" dexBytes="+bytes.length+" result="+n+
            " prepareCompileMs="+(compiled-start)+" isolatedMs="+(SystemClock.elapsedRealtime()-compiled));
      }finally{remove(job);}
    }
  }

  private static void remove(File f)throws IOException{
    File[] files=f.listFiles();
    if(files!=null)for(File entry:files)remove(entry);
    Files.deleteIfExists(f.toPath());
  }

  private int execute(byte[] bytes,int version)throws Exception{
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
        if(version==0)in.writeByteArray(bytes);
        else in.writeInt(version);
        if(!target.transact(version==0?IBinder.FIRST_CALL_TRANSACTION:JNI,in,out,0))throw new IOException("Call rejected");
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
          if(code!=FIRST_CALL_TRANSACTION && code!=JNI)return super.onTransact(code,data,reply,flags);
          if(used || !Process.isIsolated() || data.dataSize()>MAX+4)return false;
          used=true;
          if(code==JNI){
            if(data.dataSize()!=4)return false;
            try{
              int result=invoke(data.readInt());
              reply.writeInt(Process.myUid());reply.writeInt(result);
              return true;
            }catch(Exception bad){throw new IllegalStateException(bad);}
          }
          byte[] dex=data.createByteArray();
          if(dex==null || dex.length==0 || data.dataAvail()!=0)return false;
          try{
            ClassLoader loader=new InMemoryDexClassLoader(ByteBuffer.wrap(dex),ClassLoader.getSystemClassLoader().getParent());
            Class<?> type=loader.loadClass("Transform");
            if(type.getClassLoader()!=loader)return false;
            int answer=(Integer)type.getMethod("apply",int.class).invoke(null,19);
            reply.writeInt(Process.myUid());reply.writeInt(answer);
            return true;
          }catch(ReflectiveOperationException bad){throw new IllegalStateException(bad);}
        }
      };
    }
  }
}
