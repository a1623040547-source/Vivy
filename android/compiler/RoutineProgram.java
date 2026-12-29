package app.vivy.android;

import android.content.Context;
import android.os.Looper;
import android.util.Base64;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

/** Internal compiler boundary. The request cannot grant trust or supply a path.
 * The host must supply an independent source approval and a live turn check.
 * Reopen the workspace at each checkpoint, including cache hits.
 */
final class RoutineProgram {
  interface Authority {
    boolean permits(String revision,String sourceHash);
  }

  static final RoutineProgram shared=new RoutineProgram();
  interface Source {
    RoutineFiles current() throws Exception;
  }

  static final class Dispatch {
    private final String payload;
    private final Check check;
    private Dispatch(String payload,Check check){this.payload=payload;this.check=check;}
    String checkedPayload()throws Exception{
      check.verify();
      return payload;
    }
  }

  private interface Check { void verify()throws Exception; }
  private String revision, sourceHash, dexHash;
  private byte[] cached;

  private static void verify(RoutineFiles.Invocation call,Source source,Authority authority)throws Exception{
    source.current().requireCurrent(call);
    if(!authority.permits(call.digest,call.sourceDigest))throw new SecurityException("Revoked");
  }

  static byte[] read(Path path)throws IOException{
    if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>RoutineFiles.LIMIT)
      throw new IOException("Invalid source");
    byte[] bytes=Files.readAllBytes(path);
    if(bytes.length>RoutineFiles.LIMIT)throw new IOException("Too large");
    return bytes;
  }

  synchronized JSONObject invoke(Context host,RoutineFiles.Invocation call,Source source,
                                 Authority authority)throws Exception{
    if(Looper.myLooper()==Looper.getMainLooper())throw new IllegalStateException("Worker only");
    if(!call.program())throw new IllegalArgumentException("No program");
    verify(call,source,authority);
    byte[] snapshot=call.javaSource.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    String hash=call.sourceDigest;
    boolean hit=call.digest.equals(revision) && hash.equals(sourceHash) &&
        cached!=null && Gateway.hash(cached).equals(dexHash);

    if(!hit){
      File job=Files.createTempDirectory(host.getCacheDir().toPath(),"compile").toFile();
      try{
        Engine engine=new Engine(host,(n,en,zh)->{},job);
        String sdk=engine.tools()+"/android/android.jar";
        Path src=Files.createDirectory(job.toPath().resolve("src"));
        Files.write(src.resolve("Program.java"),snapshot);
        File dex=engine.compile(src.toFile(),Files.createDirectory(job.toPath().resolve("r")).toFile(),
            sdk,sdk,Collections.emptyList());
        byte[] next=read(new File(dex,"classes.dex").toPath());
        if(next.length==0 || next.length>5120)throw new IOException("Probe payload too large");
        verify(call,source,authority);
        dexHash=Gateway.hash(next);
        cached=next;
        revision=call.digest;
        sourceHash=hash;
      }finally{remove(job);}
    }
    String payload=new JSONObject().put("dex",Base64.encodeToString(cached,Base64.NO_WRAP))
        .put("hash",dexHash).put("stdin",call.stdin).toString();
    if(payload.length()>NativeProbe.LIMIT)throw new IllegalArgumentException("Probe payload too large");
    Dispatch dispatch=new Dispatch(payload,()->verify(call,source,authority));
    String output=NativeProbe.program(host,dispatch);
    verify(call,source,authority);
    JSONObject result=call.receipt(new JSONObject().put("status","ok").put("output",output)
        .put("sourceDigest",hash).put("dexDigest",dexHash).put("cacheHit",hit));
    return result.put("proof",Gateway.hash(("java-v1\n"+hash+"\n"+result.getString("proof"))
        .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }

  static void remove(File f)throws IOException{
    File[] files=f.listFiles();
    if(files!=null && !Files.isSymbolicLink(f.toPath()))for(File entry:files)remove(entry);
    Files.deleteIfExists(f.toPath());
  }
}
