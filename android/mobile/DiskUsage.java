package app.vivy.android;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import org.json.JSONObject;

/** Scoped inventory. No caller-supplied paths and no traversal into links or provider storage. */
final class DiskUsage {
  static long bytes(File dir) throws IOException {
    if(!dir.exists())return 0;
    long[] sum={0};
    Files.walkFileTree(dir.toPath(),new SimpleFileVisitor<Path>(){
      public FileVisitResult visitFile(Path f,BasicFileAttributes attrs){
        if(attrs.isRegularFile())sum[0]+=attrs.size();
        return FileVisitResult.CONTINUE;
      }
      public FileVisitResult visitFileFailed(Path f,IOException error)throws IOException{
        if(error instanceof NoSuchFileException)return FileVisitResult.CONTINUE;
        throw error;
      }
    });
    return sum[0];
  }

  static JSONObject run(Main host,boolean clean) throws Exception {
    File root=host.getNoBackupFilesDir().getCanonicalFile(),cache=host.getCacheDir().getCanonicalFile();
    JSONObject out=new JSONObject().put("unit","bytes").put("operation",clean?"cleanup":"usage")
        .put("projects",bytes(new File(root,"local-history")))
        .put("sessionWorkspaces",bytes(new File(root,"codex")))
        .put("databases",bytes(host.getDatabasePath("index").getParentFile()))
        .put("diagnostics",bytes(new File(root,"diagnostics")))
        .put("savedBuilds",bytes(new File(root,"artifacts")))
        .put("compilerWork",bytes(new File(root,"compiler/current")))
        .put("dependencyCache",bytes(new File(root,"maven-v1")))
        .put("cache",bytes(cache)).put("freeBefore",root.getUsableSpace());
    BuildArtifacts.Reclaim sweep=new BuildArtifacts.Reclaim(clean);
    sweep.catalogs(root);
    out.put("sessionMarketplaceCache",sweep.eligible);
    synchronized(BuildArtifacts.class){
      Set<String> keep=new HashSet<>();
      for(Map.Entry<String,?> item:host.getSharedPreferences("project.signing",0).getAll().entrySet()){
        String key=item.getKey();
        if(key.startsWith("export:") || key.equals("hostDigest"))keep.add((String)item.getValue());
        if(key.startsWith("install:")){
          JSONObject install=new JSONObject((String)item.getValue());
          if("pending".equals(install.optString("status")))keep.add(install.optString("sha256"));
        }
      }
      keep.add(new JSONObject(host.versions.get("build.export","{}")).optString("apkSha256"));
      sweep.artifacts(root,keep);
    }
    // Do not queue behind an active compiler, including one in a separate process.
    try(RandomAccessFile gate=new RandomAccessFile(new File(root,"compile.lock"),"rw");
        FileLock lock=gate.getChannel().tryLock()){
      if(lock==null)out.put("compilerBusy",true);
      else sweep.cache(cache);
    }catch(OverlappingFileLockException busy){out.put("compilerBusy",true);}
    return out.put("reclaimable",sweep.eligible).put("removed",sweep.removed)
        .put("filesRemoved",sweep.count).put("freeAfter",root.getUsableSpace());
  }
}
