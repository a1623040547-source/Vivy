package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Locale;

/** Private, immutable outputs. Rebuilding the same version never replaces different bytes. */
final class BuildArtifacts {
  private BuildArtifacts() {}

  static File file(File root, String id, long version, String digest) throws IOException {
    if (!id.matches("[a-zA-Z0-9_]+(?:[.][a-zA-Z0-9_]+)*") || version <= 0
        || !digest.matches("[0-9a-f]{64}")) throw new IOException("Invalid build reference");
    return new File(new File(new File(root, "artifacts"), id), version + "-" + digest + ".apk");
  }

  // The installer borrows managed exports. Only the compiler's temporary
  // candidate belongs to the attempt and can be removed on cancel or submit.
  static void releaseCandidate(File cache, File candidate) {
    try {
      // Android user 0 exposes both /data/user/0 and /data/data for the same private tree.
      if (!Files.isSymbolicLink(candidate.toPath()) &&
          candidate.getCanonicalFile().toPath().startsWith(cache.getCanonicalFile().toPath()))
        candidate.delete();
    } catch(IOException ignored){ /* The job sweeper handles abandoned inputs. */ }
  }

  static String digest(File file) throws Exception {
    MessageDigest hash = MessageDigest.getInstance("SHA-256");
    try (InputStream in = new FileInputStream(file)) {
      byte[] buffer = new byte[65536];
      for (int n; (n = in.read(buffer)) != -1;) hash.update(buffer, 0, n);
    }
    StringBuilder hex = new StringBuilder();
    for (byte b : hash.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
    return hex.toString();
  }

  static File publish(File root, String id, long version, String digest, File input) throws Exception {
    File output = file(root, id, version, digest);
    if (input.length() <= 0) throw new IOException("Empty APK");
    if (output.isFile() && digest.equals(digest(output))) return output;
    Files.createDirectories(output.getParentFile().toPath());
    Path staging = Files.createTempFile(output.getParentFile().toPath(), ".apk-", ".tmp");
    try {
      try (FileOutputStream stream = new FileOutputStream(staging.toFile())) {
        if (Files.copy(input.toPath(), stream) != input.length()) throw new IOException("Incomplete APK");
        stream.getFD().sync();
      }
      if (!digest.equals(digest(staging.toFile()))) throw new IOException("APK digest mismatch");
      Files.move(staging, output.toPath(), StandardCopyOption.ATOMIC_MOVE);
      return output;
    } finally {
      Files.deleteIfExists(staging);
    }
  }

  // Transfer ownership after verification; callers may only discard their temporary file afterwards.
  static synchronized File promote(File root,String id,long version,String digest,File input) throws Exception {
    File target=file(root,id,version,digest);
    if(input.equals(target))return target;
    if(input.length()<=0 || !digest.equals(digest(input)))throw new IOException("APK digest mismatch");
    Files.createDirectories(target.getParentFile().toPath());
    try {
      Files.move(input.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
      return target;
    } catch(AtomicMoveNotSupportedException crossVolume){
      return publish(root,id,version,digest,input);
    }
  }

  static final class Reclaim {
    private final boolean clean;
    long eligible,removed,count;
    Reclaim(boolean clean){this.clean=clean;}
    private File[] list(File dir)throws IOException {
      if(!dir.getAbsoluteFile().equals(dir.getCanonicalFile()))throw new IOException("Unexpected cache path");
      File[] files=dir.listFiles();
      return files==null?new File[0]:files;
    }
    private void discard(File f,long grace){
      if(!Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)
          || System.currentTimeMillis()-f.lastModified()<grace)return;
      long size=f.length();
      eligible+=size;
      if(clean && f.delete()){removed+=size;count++;}
    }
    void artifacts(File root,java.util.Set<String> keep)throws IOException {
      for(File pkg:list(new File(root,"artifacts"))){
        if(!pkg.getName().matches("[a-zA-Z0-9_.]+") || !Files.isDirectory(pkg.toPath(),LinkOption.NOFOLLOW_LINKS))continue;
        for(File file:list(pkg)){
          String name=file.getName();
          if(name.matches("[0-9]+-[a-f0-9]{64}[.]apk") &&
              !keep.contains(name.substring(name.indexOf('-')+1,name.length()-4)))discard(file,300000);
          if(name.matches("[.]apk-[0-9]+[.]tmp"))discard(file,86400000);
        }
      }
    }
    // Codex startup_sync stores a disposable checkout and companion SHA in this exact
    // location. Never descend into the chat workspace, skill installs, or Git history.
    void catalogs(File root)throws IOException {
      for(File chat:list(new File(root,"codex"))){
        if(!sessionFolder(chat))continue;
        for(File session:list(chat)){
          if(!sessionFolder(session)||new File(session,"plugins").exists())continue;
          File tmp=new File(session,".tmp"), repo=new File(tmp,"plugins"),sha=new File(tmp,"plugins.sha");
          Path lease=new File(session,"lease").toPath();
          if(!Files.isRegularFile(lease,LinkOption.NOFOLLOW_LINKS)
              || !Files.isDirectory(tmp.toPath(),LinkOption.NOFOLLOW_LINKS)
              || !Files.isDirectory(repo.toPath(),LinkOption.NOFOLLOW_LINKS)
              || !Files.isRegularFile(sha.toPath(),LinkOption.NOFOLLOW_LINKS))continue;
          try(java.nio.channels.FileChannel gate=java.nio.channels.FileChannel.open(lease,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
              java.nio.channels.FileLock lock=gate.tryLock()){
            if(lock==null || new File(session,"plugins").exists())continue;
            Files.walkFileTree(repo.toPath(),new SimpleFileVisitor<Path>(){
              public FileVisitResult visitFile(Path p,java.nio.file.attribute.BasicFileAttributes attrs)throws IOException {
                if(attrs.isSymbolicLink()){if(clean)Files.deleteIfExists(p);}
                else discard(p.toFile(),0);
                return FileVisitResult.CONTINUE;
              }
              public FileVisitResult postVisitDirectory(Path p,IOException failure){
                if(clean && failure==null)p.toFile().delete();
                return FileVisitResult.CONTINUE;
              }
            });
            if(!clean || !repo.exists())discard(sha,0);
          }catch(java.nio.channels.OverlappingFileLockException|NoSuchFileException busy){ /* In use or removed. */ }
        }
      }
    }
    private static boolean sessionFolder(File dir){
      return dir.getName().matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}") &&
          Files.isDirectory(dir.toPath(),LinkOption.NOFOLLOW_LINKS);
    }
    void cache(File cache)throws IOException {
      discard(new File(cache,"latest-export.apk"),0); // obsolete slot, no live readers
      for(File f:list(new File(cache,"compile-jobs")))
        if(f.getName().matches("job-[0-9]+[.]bin"))discard(f,86400000);
      for(File f:list(new File(cache,"compiler/dex-reuse")))
        if(f.getName().matches("[a-zA-Z0-9_.]+[.]bin|writing-[0-9]+[.]tmp"))discard(f,0);
      for(File f:list(new File(cache,"compiler/review")))
        if(f.getName().matches("candidate[.]apk|receipt"))discard(f,86400000);
    }
  }
}
