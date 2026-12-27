package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

public final class BuildArtifactsTest {
  private static void check(boolean ok) { if (!ok) throw new AssertionError(); }

  public static void main(String[] args) throws Exception {
    Path dir=Files.createTempDirectory("managed-build");
    try {
      File root=dir.toFile();
      String id="app.test.sample";
      File cache=Files.createDirectory(dir.resolve("cache")).toFile();
      File input=Files.writeString(cache.toPath().resolve("input"),"one").toFile();
      String first=BuildArtifacts.digest(input);
      File old=BuildArtifacts.publish(root,id,1,first,input);
      check(old.equals(BuildArtifacts.file(root,id,1,first)) && old.isFile());
      check(!old.equals(BuildArtifacts.file(root,"app.test.other",1,first)));
      Files.writeString(input.toPath(),"two");
      String second=BuildArtifacts.digest(input);
      File next=BuildArtifacts.publish(root,id,1,second,input);
      check(!old.equals(next) && Files.readString(old.toPath()).equals("one"));
      check(BuildArtifacts.publish(root,id,1,second,input).equals(next));
      File newer=BuildArtifacts.publish(root,id,2,second,input);
      check(!next.equals(newer) && newer.isFile() && old.isFile() && next.isFile());
      try {
        BuildArtifacts.publish(root,id,3,first,input);
        throw new AssertionError("wrong digest");
      } catch (IOException expected) {}
      check(!BuildArtifacts.file(root,id,3,first).exists());
      try {
        BuildArtifacts.file(root,"../other",1,first);
        throw new AssertionError("path");
      } catch (IOException expected) {}
      BuildArtifacts.releaseCandidate(cache,input);
      check(!input.exists());
      // A cancelled confirmation and a fresh submission reuse the exact file.
      for (int attempt=0;attempt<2;attempt++) {
        File retry=BuildArtifacts.file(root,id,1,first);
        check(retry.equals(old) && BuildArtifacts.digest(retry).equals(first));
        BuildArtifacts.releaseCandidate(cache,retry);
      }
      check(BuildArtifacts.digest(old).equals(first));
      check(BuildArtifacts.digest(newer).equals(second));
      try (Stream<Path> files=Files.list(newer.getParentFile().toPath())) {check(files.count()==3);}
      System.out.println("Managed APK: independent projects, immutable revisions, repeat, stale digest and cleanup passed");
    } finally {
      try (Stream<Path> paths=Files.walk(dir)) {
        for (Path p:(Iterable<Path>)paths.sorted(Comparator.reverseOrder())::iterator) Files.delete(p);
      }
    }
  }
}
