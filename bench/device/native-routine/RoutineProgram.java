package app.vivy.android;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.util.Base64;
import dalvik.system.InMemoryDexClassLoader;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

/** Test-only adapter. No production source authority exists yet. */
public final class RoutineProgram {
  interface Authority {
    boolean permits(String revision,String sourceHash);
  }

  private String revision, sourceHash, dexHash;
  private byte[] cached;

  private static void verify(RoutineFiles files,RoutineFiles.Invocation call,Path source,
                             String hash,Authority authority)throws Exception{
    files.expect(call.name,call.digest);
    if(!hash.equals(Gateway.hash(read(source))))throw new ConcurrentModificationException();
    if(!authority.permits(call.digest,hash))throw new SecurityException("Revoked");
  }

  static byte[] read(Path path)throws IOException{
    if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>RoutineFiles.LIMIT)
      throw new IOException("Invalid source");
    byte[] bytes=Files.readAllBytes(path);
    if(bytes.length>RoutineFiles.LIMIT)throw new IOException("Too large");
    return bytes;
  }

  synchronized JSONObject invoke(Context host,RoutineFiles files,JSONObject request,Path source,
                                 Authority authority)throws Exception{
    RoutineFiles.Invocation call=files.prepare(request,files.owner);
    byte[] snapshot=read(source);
    String hash=Gateway.hash(snapshot);
    if(!authority.permits(call.digest,hash))throw new SecurityException("Not approved");
    boolean hit=call.digest.equals(revision) && hash.equals(sourceHash) &&
        cached!=null && Gateway.hash(cached).equals(dexHash);
    long start=SystemClock.elapsedRealtime();
    if(!hit){
      File job=Files.createTempDirectory(host.getCacheDir().toPath(),"compile").toFile();
      try{
        Engine engine=new Engine(host,(n,en,zh)->android.util.Log.i("RoutineTrial",en),job);
        String sdk=engine.tools()+"/android/android.jar";
        Path src=Files.createDirectory(job.toPath().resolve("src"));
        Files.write(src.resolve("Program.java"),snapshot);
        File dex=engine.compile(src.toFile(),Files.createDirectory(job.toPath().resolve("r")).toFile(),
            sdk,sdk,Collections.emptyList());
        byte[] next=read(new File(dex,"classes.dex").toPath());
        if(next.length==0 || next.length>5120)throw new IOException("Probe payload too large");
        verify(files,call,source,hash,authority);
        dexHash=Gateway.hash(next);
        cached=next;
        revision=call.digest;
        sourceHash=hash;
      }finally{remove(job);}
    }
    String payload=new JSONObject().put("dex",Base64.encodeToString(cached,Base64.NO_WRAP))
        .put("hash",dexHash).put("stdin",call.stdin).toString();
    if(payload.length()>NativeProbe.LIMIT)throw new IllegalArgumentException("Probe payload too large");
    verify(files,call,source,hash,authority);
    long ready=SystemClock.elapsedRealtime();
    JSONObject result=new JSONObject(NativeProbe.run(host,"RoutineProgram",payload));
    verify(files,call,source,hash,authority);
    android.util.Log.i("RoutineTrial","cacheHit="+hit+" revision="+revision+" dex="+dexHash+
        " prepareMs="+(ready-start)+" isolatedMs="+(SystemClock.elapsedRealtime()-ready));
    return call.receipt(result);
  }

  // Only in the fixture APK. Exposing this method in the host would let arbitrary
  // probe requests bypass source approval. Never ship this entry point.
  public static String run(String payload)throws Exception{
    if(!Process.isIsolated())throw new SecurityException();
    JSONObject data=new JSONObject(payload);
    byte[] dex=Base64.decode(data.getString("dex"),Base64.NO_WRAP);
    if(!Gateway.hash(dex).equals(data.getString("hash")))throw new SecurityException();
    ClassLoader loader=new InMemoryDexClassLoader(ByteBuffer.wrap(dex),ClassLoader.getSystemClassLoader().getParent());
    Class<?> type=loader.loadClass("Program");
    if(type.getClassLoader()!=loader)throw new SecurityException();
    String output=(String)type.getMethod("run",String.class).invoke(null,data.getString("stdin"));
    if(output==null)throw new IllegalStateException();
    return new JSONObject().put("status","ok").put("output",output).toString();
  }

  static void remove(File f)throws IOException{
    File[] files=f.listFiles();
    if(files!=null)for(File entry:files)remove(entry);
    Files.deleteIfExists(f.toPath());
  }
}
