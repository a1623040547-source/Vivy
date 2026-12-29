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
 * No production grant source exists yet. Never derive approval from a request.
 */
final class RoutineProgram {
  interface Authority {
    boolean permits(String revision,String sourceHash);
  }

  interface Source {
    byte[] snapshot() throws Exception;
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

  private static void verify(RoutineFiles files,RoutineFiles.Invocation call,Source source,
                             String hash,Authority authority)throws Exception{
    files.expect(call.name,call.digest);
    if(!hash.equals(Gateway.hash(source.snapshot())))throw new ConcurrentModificationException();
    if(!authority.permits(call.digest,hash))throw new SecurityException("Revoked");
  }

  static byte[] read(Path path)throws IOException{
    if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>RoutineFiles.LIMIT)
      throw new IOException("Invalid source");
    byte[] bytes=Files.readAllBytes(path);
    if(bytes.length>RoutineFiles.LIMIT)throw new IOException("Too large");
    return bytes;
  }

  synchronized JSONObject invoke(Context host,RoutineFiles files,JSONObject request,String currentOwner,Source source,
                                 Authority authority)throws Exception{
    if(Looper.myLooper()==Looper.getMainLooper())throw new IllegalStateException("Worker only");
    RoutineFiles.Invocation call=files.prepare(request,currentOwner);
    if (call.hasCommand()) throw new IllegalArgumentException("Ambiguous entry");
    byte[] snapshot=source.snapshot().clone();
    if(snapshot.length==0 || snapshot.length>RoutineFiles.LIMIT)
      throw new IllegalArgumentException("Invalid source size");
    String hash=Gateway.hash(snapshot);
    if(!authority.permits(call.digest,hash))throw new SecurityException("Not approved");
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
    Dispatch dispatch=new Dispatch(payload,()->verify(files,call,source,hash,authority));
    String output=NativeProbe.program(host,dispatch);
    verify(files,call,source,hash,authority);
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
