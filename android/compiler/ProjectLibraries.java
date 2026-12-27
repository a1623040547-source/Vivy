package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** Export must not mutate a versioned project or invalidate the revision being signed. */
final class ProjectLibraries {
  static String lock(File home,String packageId,String body) throws Exception {
    JSONObject spec=new JSONObject(body);
    for(Iterator<String> keys=spec.keys();keys.hasNext();) {
      String key=keys.next();
      if(!key.matches("roots|sha256|budget"))throw new IOException("Unknown property: "+key);
    }
    JSONArray roots=spec.getJSONArray("roots");
    if(roots.length()>512)throw new IOException("Too many root entries");
    Set<String> unique=new LinkedHashSet<>();
    for(int i=0;i<roots.length();i++) {
      if(!(roots.get(i) instanceof String))throw new IOException("roots must contain Maven coordinates");
      String id=roots.getString(i);
      MavenGraph.parts(id);
      unique.add(id);
    }
    spec.put("roots",new JSONArray(unique));
    // A checked-in lock always takes precedence and is verified by MavenGraph.load.
    if(spec.has("sha256") || unique.isEmpty()) {
      if(!spec.has("sha256"))spec.put("sha256",new JSONObject());
      return spec.toString();
    }
    // The signing store already binds the package to one workspace. Formatting and
    // changes to download limits must not invalidate known digests.
    String identity=packageId+"\n"+String.join("\n",new TreeSet<>(unique));
    byte[] digest=MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
    String name=Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    Path dir=Files.createDirectories(new File(home,"project-locks-v1").toPath());
    Path path=dir.resolve(name+".json");
    if(!Files.exists(path)) {
      String resolved=MavenGraph.resolve(home,"",spec);
      Path temp=Files.createTempFile(dir,"lock-",".tmp");
      try {
        Files.write(temp,resolved.getBytes(StandardCharsets.UTF_8));
        // Android app data may forbid hard links. Serialize publication across
        // threads and processes, leaving resolution and download outside the lock.
        synchronized(ProjectLibraries.class) {
          try (RandomAccessFile gate=new RandomAccessFile(dir.resolve("publish.lock").toFile(),"rw");
               java.nio.channels.FileLock held=gate.getChannel().lock()) {
            if(!Files.exists(path))Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE);
          }
        }
      } finally { Files.deleteIfExists(temp); }
    }
    JSONObject lock=new JSONObject(new String(Files.readAllBytes(path),StandardCharsets.UTF_8));
    return spec.put("sha256",lock.getJSONObject("sha256")).toString();
  }
}
