package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

// The checkout also contains tests, scratch files and tool output. Only the
// product source set crosses into Versions. Git still sees the entire checkout.
final class SourceTree {
  // Includes the bundled host. Keep headroom for restoring locally installed extensions.
  static final int MAX_FILES = 576, MAX_BYTES = 5 * 1024 * 1024;
  static boolean fits(JSONObject tree) {
    return tree.length() <= MAX_FILES && tree.toString().getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
  }

  static boolean image(String key) {
    return key.startsWith("application/skills/") && key.endsWith(".png") || key.matches("android/app/res/[^/]+/[^/]+[.](png|webp|jpg)");
  }

  static void write(Path path,String key,String value) throws IOException {
    Files.createDirectories(path.getParent());
    if (image(key) && !value.startsWith("base64:")) throw new IOException("Invalid image "+key);
    byte[] bytes=image(key) ? Base64.getDecoder().decode(value.substring(7))
                             : value.getBytes(StandardCharsets.UTF_8);
    // Never truncate an existing inode: the checkout may contain hard links.
    if(!Files.exists(path,LinkOption.NOFOLLOW_LINKS)) {
      Files.write(path,bytes,StandardOpenOption.CREATE_NEW);
      return;
    }
    Path tmp=Files.createTempFile(path.getParent(),".sync-",null);
    try {
      Files.write(tmp,bytes);
      Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    } finally { Files.deleteIfExists(tmp); }
  }

  static JSONObject diff(Path base,JSONObject source,int limit,java.util.function.Consumer<String> note)
      throws Exception {
    return diff(base,source,limit,note,SourceTree::editable);
  }

  static JSONArray projectChanges(JSONObject edits,String directory,JSONArray concurrent) throws Exception {
    if(edits.length()==0 || edits.length()>32)throw new IOException("Invalid project change count");
    if(concurrent!=null)for(int i=0;i<concurrent.length();i++)
      if(edits.has(concurrent.getJSONObject(i).getString("path")))
        throw new IOException("Overlapping project edits");
    JSONArray changes=new JSONArray();
    for(Iterator<String> it=edits.keys();it.hasNext();) {
      String key=it.next();
      if(!key.startsWith(directory) || key.startsWith("/") || key.contains("\\")
          || !Paths.get(key).normalize().toString().equals(key) || key.startsWith("../"))
        throw new IOException("Outside project directory");
      JSONObject change=new JSONObject().put("path",key);
      if(edits.isNull(key))change.put("op","remove");
      else change.put("op","write").put("body",edits.getString(key));
      changes.put(change);
    }
    return changes;
  }

  static JSONObject diff(Path base,JSONObject source,int limit,java.util.function.Consumer<String> note,
                         java.util.function.Predicate<String> allowed) throws Exception {
    JSONObject edits=new JSONObject();
    try (java.util.stream.Stream<Path> walk=Files.walk(base)) {
      Iterator<Path> it=walk.iterator();
      while(it.hasNext()) {
        Path path=it.next();
        if(path.startsWith(base.resolve(".git"))) continue;
        String key=base.relativize(path).toString();
        if(Files.isSymbolicLink(path)) throw new IOException("Symbolic link in checkout: "+key);
        if(Files.isDirectory(path)) continue;
        if(!source.has(key) && !allowed.test(key)) {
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
        || SkillAssembly.assetPath(k)
        || k.matches("application/presentation/[a-zA-Z0-9_-]{1,48}\\.compose")
        || k.matches("application/(?:[A-Za-z0-9_-]{1,48}/){0,5}[A-Za-z0-9_-]{1,48}\\.(js|json)");
  }
}
