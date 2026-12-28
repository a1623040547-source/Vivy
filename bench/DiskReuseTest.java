package app.vivy.android;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

public final class DiskReuseTest {
  private static void check(boolean ok){if(!ok)throw new AssertionError();}
  public static void main(String[] args)throws Exception{
    File root=Files.createTempDirectory("disk-check").toFile().getCanonicalFile();
    try{exercise(root);}
    finally{
      try(Stream<Path> all=Files.walk(root.toPath())){
        for(Path p:(Iterable<Path>)all.sorted(Comparator.reverseOrder())::iterator)Files.deleteIfExists(p);
      }
    }
  }
  private static void exercise(File root)throws Exception{
    Path base=root.toPath();
    File cache=new File(root,"cache");
    File compiler=new File(cache,"compiler");
    File job=new File(root,"job");
    check(job.mkdir());
    Path source=Files.writeString(job.toPath().resolve("Main.kt"),"input");
    Path dep=Files.writeString(job.toPath().resolve("lib.jar"),"dep");
    File kit=new File(root,"kit-v1");
    String app="example.demo";
    File dex=new File(job,"dex");
    check(dex.mkdir());
    Files.writeString(dex.toPath().resolve("classes.dex"),"one");
    Files.writeString(dex.toPath().resolve("classes2.dex"),"two");
    List<String> inputs=List.of(source.toString());
    DexReuse first=new DexReuse(compiler,app,job,kit,inputs,dep.toString(),List.of());
    first.remember(dex);
    File out=new File(job,"result");
    Files.writeString(dep,"changed");
    check(!new DexReuse(compiler,app,job,kit,inputs,dep.toString(),List.of()).restore(out));
    Files.writeString(dep,"dep");
    Files.writeString(source,"changed");
    check(!new DexReuse(compiler,app,job,kit,inputs,dep.toString(),List.of()).restore(out));
    Files.writeString(source,"input");
    check(!new DexReuse(compiler,app,job,new File(root,"kit-v2"),inputs,dep.toString(),List.of()).restore(out));
    Path slot=compiler.toPath().resolve("dex-reuse/"+app+".bin");
    try(RandomAccessFile broken=new RandomAccessFile(slot.toFile(),"rw")){broken.setLength(broken.length()-3);}
    check(!first.restore(out) && !out.exists());
    first.remember(dex);
    check(first.restore(out) && Files.readString(out.toPath().resolve("classes2.dex")).equals("two"));
    File candidate=Files.writeString(job.toPath().resolve("checked"),"verified").toFile();
    CheckedBuild review=new CheckedBuild(compiler,"base/source");
    review.save(candidate);
    check(!new CheckedBuild(compiler,"another/source").take(candidate));
    review.save(Files.writeString(candidate.toPath(),"verified").toFile());
    Files.writeString(review.apk.toPath(),"corrupt");
    check(!review.take(candidate));
    review.save(Files.writeString(candidate.toPath(),"verified").toFile());
    check(review.take(candidate) && !review.take(new File(job,"replay")));
    Path alias=Files.createSymbolicLink(base.resolve("alias"),cache.toPath());
    File exchange=Files.writeString(cache.toPath().resolve("exchange"),"signed").toFile();
    BuildArtifacts.releaseCandidate(alias.toFile(),exchange);
    check(!exchange.exists());
    Path linked=Files.createSymbolicLink(cache.toPath().resolve("borrowed"),candidate.toPath());
    BuildArtifacts.releaseCandidate(cache,linked.toFile());
    check(Files.isSymbolicLink(linked) && candidate.exists());
    String pin=BuildArtifacts.digest(candidate);
    File signed=BuildArtifacts.promote(root,app,1,pin,candidate);
    check(!candidate.exists() && signed.isFile());
    File previous=Files.writeString(job.toPath().resolve("other"),"old").toFile();
    File stale=BuildArtifacts.promote(root,app,2,BuildArtifacts.digest(previous),previous);
    check(stale.setLastModified(1) && signed.setLastModified(1));
    Path link=Files.createSymbolicLink(stale.toPath().resolveSibling("3-"+"0".repeat(64)+".apk"),source);
    Path session=base.resolve("codex/"+UUID.randomUUID()+"/"+UUID.randomUUID());
    Path repo=Files.createDirectories(session.resolve(".tmp/plugins"));
    Path user=Files.writeString(session.resolve("thread-id"),"preserve");
    Path contents=Files.writeString(repo.resolve("catalog"),"catalog");
    Files.createSymbolicLink(repo.resolve("link"),source);
    Files.writeString(session.resolve(".tmp/plugins.sha"),"a".repeat(40));
    BuildArtifacts.Reclaim sweep=new BuildArtifacts.Reclaim(true);
    try(FileChannel lease=FileChannel.open(session.resolve("lease"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
        FileLock held=lease.lock()){
      sweep.catalogs(root);
      check(Files.exists(contents));
    }
    sweep.catalogs(root);
    check(Files.exists(user) && !Files.exists(repo) && Files.exists(source));
    sweep.artifacts(root,Set.of(pin));
    check(signed.exists() && !stale.exists() && Files.isSymbolicLink(link) && Files.exists(source));
    sweep.cache(cache);
    File rebuilt=new File(job,"rebuilt");
    check(!first.restore(rebuilt));
    first.remember(dex);
    check(first.restore(rebuilt));
    System.out.println("Checked package, immutable promotion, pinned APK, lease, symlink, DEX invalidation, interruption and rebuild passed");
  }
}
