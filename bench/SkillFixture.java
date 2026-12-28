package app.vivy.android;

import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Import a trusted, checked out native fixture into a disposable copy of the host. */
public final class SkillFixture {
  public static void main(String[] args) throws Exception {
    Path root=Path.of(args[0]), input=Path.of(args[1]);
    JSONObject live=new JSONObject(Files.readString(Path.of(args[2])));
    if(Files.exists(root.resolve(".git")) || !Files.isDirectory(root.resolve("android")))
      throw new IllegalArgumentException("Use a disposable host copy, never a checkout");
    Map<String,String> files=new TreeMap<>();
    try(var paths=Files.walk(input)){
      for(Path path:paths.filter(Files::isRegularFile).toList()){
        if(Files.isSymbolicLink(path))throw new IllegalArgumentException("Symlink");
        files.put(SkillImport.ROOT+input.getFileName()+"/"+input.relativize(path),Files.readString(path));
      }
    }
    SkillImport item=new SkillImport(live,"fixture",SkillImport.sha(new JSONObject(files).toString()
        .getBytes(java.nio.charset.StandardCharsets.UTF_8)),files);
    if(item.dataOnly || item.hostChanges)throw new AssertionError("Use an independent native skill");
    for(var file:item.files.entrySet()){
      Path out=root.resolve(file.getKey());
      Files.createDirectories(out.getParent());
      Files.writeString(out,file.getValue(),StandardOpenOption.CREATE_NEW);
    }
    System.out.println(item.id+" "+item.version+" "+item.files.size()+" files, sha256 "+item.digest);
  }
}
