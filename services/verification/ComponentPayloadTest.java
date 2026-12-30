package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

public final class ComponentPayloadTest {
  private static Path payload(Path folder, String pins, boolean runtime, boolean signer) throws IOException {
    Path path = Files.createTempFile(folder,"host",".zip");
    try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
      for (String entry : new String[]{"assets/public-dev.p12","assets/CODEX-NOTICES.txt",
          "lib/arm64-v8a/libgit.so","assets/GIT-COPYING.txt","assets/source.json",
          "assets/apksig.jar","assets/xz.jar","assets/compiler.bin","lib/arm64-v8a/libvivycore.so",
          "assets/kit.xz","assets/kit.id","lib/arm64-v8a/libaapt2.so","lib/arm64-v8a/libjrun.so"}) {
        if (entry.endsWith("libvivycore.so") ? !runtime : pins!=null && ProductContract.external(entry)) continue;
        if (!signer && entry.endsWith("compiler.bin")) continue;
        out.putNextEntry(new ZipEntry(entry));
        out.write(1);
      }
      if (pins!=null) {
        out.putNextEntry(new ZipEntry("assets/components.properties"));
        out.write(pins.getBytes("UTF-8"));
      }
    }
    return path;
  }

  private static void check(Path base, Path candidate, boolean expected) throws IOException {
    try (ZipFile current = new ZipFile(base.toFile()); ZipFile apk = new ZipFile(candidate.toFile())) {
      try { ProductContract.verifyPayload(apk,current); }
      catch (IOException e) { if (!expected) return; throw e; }
      if (!expected) throw new AssertionError("Accepted " + candidate);
    }
  }

  public static void main(String[] args) throws IOException {
    Path dir = Files.createTempDirectory("components");
    try {
      Path full = payload(dir,null,true,true), lite = payload(dir,"pin1",false,true);
      check(full,full,true);
      check(lite,payload(dir,"pin1",false,true),true);
      check(full,lite,false);
      check(lite,full,false);
      check(lite,payload(dir,"pin2",false,true),false);
      check(lite,payload(dir,"pin1",true,true),false);
      check(lite,payload(dir,"pin1",false,false),false);
      check(full,payload(dir,null,false,true),false);
      System.out.println("8 payload checks passed");
    } finally {
      try (DirectoryStream<Path> items = Files.newDirectoryStream(dir)) {
        for (Path path : items) Files.delete(path);
      }
      Files.delete(dir);
    }
  }
}
