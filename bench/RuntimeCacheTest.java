package app.vivy.android;

import java.nio.file.*;
import java.util.zip.*;

public class RuntimeCacheTest {
  private static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }
  public static void main(String[] args) throws Exception {
    Path kit=Files.createTempDirectory("runtime-stamp");
    try {
      Path modules=kit.resolve(RuntimeCache.MODULES), jvm=kit.resolve(RuntimeCache.JVM);
      Files.createDirectories(jvm.getParent());
      byte[] body=new byte[12288];
      new java.util.Random(12).nextBytes(body);
      Files.write(jvm,body); Files.write(modules,body);
      CRC32 crc=new CRC32(); crc.update(body);
      ZipEntry entry=new ZipEntry(RuntimeCache.JVM);
      entry.setSize(body.length); entry.setCrc(crc.getValue());
      Path ready=Files.createFile(kit.resolve("ready"));
      check(!RuntimeCache.current(kit.toFile()));
      check(RuntimeCache.matches(jvm.toFile(),entry));
      Files.write(ready, RuntimeCache.stamp(kit.toFile()));
      check(RuntimeCache.current(kit.toFile()));
      var time=Files.getLastModifiedTime(jvm);
      byte[] broken=body.clone();
      java.util.Arrays.fill(broken,broken.length-96,broken.length,(byte)0);
      Files.write(jvm,broken); Files.setLastModifiedTime(jvm,time);
      check(!RuntimeCache.current(kit.toFile()) && !RuntimeCache.matches(jvm.toFile(),entry));
      Files.write(jvm,body); Files.setLastModifiedTime(jvm,time);
      check(RuntimeCache.current(kit.toFile()));
      Files.write(modules,new byte[8192]);
      check(!RuntimeCache.current(kit.toFile()) && !RuntimeCache.matches(modules.toFile(),entry));
      Files.delete(modules);
      check(!RuntimeCache.current(kit.toFile()));
      System.out.println("Runtime cache: legacy, reuse, same-size damage, truncation, eviction passed");
    } finally {
      try(var paths=Files.walk(kit)) {
        for(Path path:paths.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new)) Files.delete(path);
      }
    }
  }
}
