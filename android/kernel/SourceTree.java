package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

// The checkout also contains tests, scratch files and tool output. Only the
// product source set crosses into Versions. Git still sees the entire checkout.
final class SourceTree {
  private static boolean image(String key) {
    return key.matches("android/app/res/[^/]+/[^/]+[.](png|webp|jpg)");
  }

  static void write(Path path,String key,String value) throws IOException {
    Files.createDirectories(path.getParent());
    if (image(key) && !value.startsWith("base64:")) throw new IOException("Invalid image "+key);
    Files.write(path,image(key) ? Base64.getDecoder().decode(value.substring(7))
                               : value.getBytes(StandardCharsets.UTF_8));
  }

  static JSONObject diff(Path base,JSONObject source,int limit,java.util.function.Consumer<String> note)
      throws Exception {
    JSONObject edits=new JSONObject();
    try (java.util.stream.Stream<Path> walk=Files.walk(base)) {
      Iterator<Path> it=walk.iterator();
      while(it.hasNext()) {
        Path path=it.next();
        if(path.startsWith(base.resolve(".git"))) continue;
        String key=base.relativize(path).toString();
        if(Files.isSymbolicLink(path)) throw new IOException("Symbolic link in checkout: "+key);
        if(Files.isDirectory(path)) continue;
        if(!source.has(key) && !editable(key)) {
          if(key.matches(".*[.](kt|java|js|xml|compose)")) note.accept("Workspace only: "+key);
          continue;
        }
        if(!Files.isRegularFile(path) || Files.size(path)>limit)
          throw new IOException("Invalid source or workspace limit: "+key);
        byte[] data=Files.readAllBytes(path);
        limit-=data.length;
        String value=image(key) ? "base64:"+Base64.getEncoder().encodeToString(data)
                                : StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString();
        if(!value.equals(source.opt(key))) edits.put(key,value);
      }
    }
    for(Iterator<String> it=source.keys();it.hasNext();) {
      String key=it.next();
      if(!Files.isRegularFile(base.resolve(key))) edits.put(key,JSONObject.NULL);
    }
    return edits;
  }

  static boolean editable(String k) {
    if ("application/tests/conversation.json".equals(k)) return false;
    return k.matches("(?:(?:android|application)/(?:[A-Za-z0-9_-]{1,48}/){0,6})?[.]skill/skills[.]json") || k.matches("(AGENTS|ARCHITECTURE|CONTRIBUTING|README)[.]md") || k.matches("(android|application)/(?:[A-Za-z0-9_-]{1,48}/){0,6}AGENTS[.]md")
        || SkillAssembly.nativePath(k)
        || k.matches("android/(?:[a-zA-Z0-9_]{1,48}/){1,6}[a-zA-Z_][a-zA-Z0-9_]{0,63}[.](java|kt)")
        || k.equals("android/app/AndroidManifest.xml")
        || k.matches(
            "android/app/res/[a-z][a-zA-Z0-9_-]{0,63}/[a-z][a-z0-9_]{0,63}[.](xml|png|webp|jpg)")
        || k.matches("application/skills/[a-z][a-z0-9_]{0,30}/[a-zA-Z0-9_-]{1,48}[.]svg")
        || k.matches("application/presentation/[a-zA-Z0-9_-]{1,48}\\.compose")
        || k.matches("application/(?:[A-Za-z0-9_-]{1,48}/){0,5}[A-Za-z0-9_-]{1,48}\\.(js|json)");
  }
}
