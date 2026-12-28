package app.vivy.android;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** A reviewable source transaction. Nothing here loads or executes package code. */
public final class SkillImport {
  static final String ROOT="application/skills/";
  static final int LIMIT=4*1024*1024;
  static final String ID="[a-z][a-z0-9_]{0,30}";
  final String id, version, name, source, digest;
  final boolean hostChanges, dataOnly;
  final Map<String,String> files;

  static void check(boolean ok) throws IOException {
    if(!ok)throw new IOException("Invalid or conflicting Skill source");
  }

  static byte[] read(InputStream in,int max) throws IOException {
    ByteArrayOutputStream out=new ByteArrayOutputStream();
    byte[] buffer=new byte[8192];
    int n;
    while((n=in.read(buffer))!=-1){
      check(out.size()+n<=max);
      out.write(buffer,0,n);
    }
    return out.toByteArray();
  }

  static String text(byte[] data) throws IOException {
    String value=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
    check(value.indexOf(0)<0);
    return value;
  }

  static String sha(byte[] data)throws Exception{
    StringBuilder s=new StringBuilder();
    for(byte b:MessageDigest.getInstance("SHA-256").digest(data))
      s.append(String.format(Locale.ROOT,"%02x",b&255));
    return s.toString();
  }

  static final class Conflict extends IOException {
    final String related;
    Conflict(String message){this(message,"");}
    Conflict(String message,String related){super(message);this.related=related;}
  }

  SkillImport(JSONObject live, String origin, String hash, Map<String,String> incoming) throws Exception {
    source=origin;
    digest=hash;
    check(!incoming.isEmpty() && incoming.size()<=64);
    String manifest=null;
    for(String path:incoming.keySet()) if(SkillAssembly.appId(path)!=null){
      check(manifest==null);
      manifest=path;
    }
    check(manifest!=null);
    id=SkillAssembly.appId(manifest);
    String dir=ROOT+id+"/";
    JSONObject spec=new JSONObject(incoming.get(manifest));
    name=spec.getString("name");
    version=spec.getString("version");
    check(id.equals(spec.getString("id")) && spec.getInt("schema")==2 && spec.getInt("hostApi")==1
        && version.matches("[0-9]+[.][0-9]+[.][0-9]+") && !name.trim().isEmpty() && name.length()<=100
        && !spec.getString("description").trim().isEmpty()
        && spec.optString("scope","project").equals("project"));
    if("compiled".equals(spec.getString("runtime"))){
      String entry=dir+"native/"+spec.getString("nativeEntry");
      check(incoming.containsKey(entry+".kt") || incoming.containsKey(entry+".java"));
    } else check("runtime".equals(spec.getString("runtime")) && !spec.has("nativeEntry"));
    for(Iterator<String> keys=live.keys();keys.hasNext();){
      if(keys.next().startsWith(dir))throw new Conflict("existing");
    }
    Map<String,String> changes=new TreeMap<>();
    boolean overlay=false;
    for(Map.Entry<String,String> file:incoming.entrySet()){
      String path=file.getKey(), value=file.getValue();
      check(SourceTree.editable(path) && !value.trim().isEmpty() && value.length()<=96000);
      if(SkillScope.FILE.equals(path)){
        JSONObject declared=new JSONObject(value);
        check(declared.length()==1 && version.equals(declared.get(id)));
        continue;
      }
      if(!path.startsWith(dir)){
        check(visual(path));
        overlay=true;
      }
      changes.put(path,value);
    }
    hostChanges=overlay;
    String reason=new SkillScope(live,"").reason(id,version,false);
    dataOnly=!overlay && spec.getString("runtime").equals("runtime") &&
        !spec.has("sources") && !spec.has("modules") && !spec.has("rules");
    if(dataOnly){
      check(!spec.has("members") && !spec.has("hostTools") && !spec.has("nativeEntry"));
      check(reason.isEmpty() || reason.equals("outside_project"));
      files=Collections.unmodifiableMap(changes);
      return;
    }
    if(!reason.isEmpty()){
      if(!"outside_project".equals(reason))throw new Conflict("binding");
      JSONObject refs=new JSONObject(live.optString(SkillScope.FILE,"{}"));
      check(refs.length()<128 && !refs.has(id));
      changes.put(SkillScope.FILE,refs.put(id,version).toString()+"\n");
    }
    check(changes.size()<=64 && live.length()+changes.keySet().stream().filter(k->!live.has(k)).count()<=512);
    JSONObject next=new JSONObject(live.toString());
    for(Map.Entry<String,String> f:changes.entrySet())next.put(f.getKey(),f.getValue());
    check(next.toString().getBytes(StandardCharsets.UTF_8).length<=LIMIT);
    files=Collections.unmodifiableMap(changes);
  }

  private static boolean image(String path){
    return path.matches("android/app/res/[^/]+/[^/]+[.](webp|jpg|png)");
  }

  private static boolean visual(String path){
    return path.matches("android/(app|features|skills/ui)/[A-Za-z0-9_]+[.]kt")
        || image(path)
        || path.matches("android/app/res/[^/]+/[^/]+[.]xml")
        || path.matches("application/presentation/(screen|dialogs)[.]json");
  }

  // Accept regular text patches and bounded literal Android image assets. Never unpack an entire repository or run its scripts.
  static SkillImport patch(JSONObject live,String origin,byte[] bytes,Path cache,String git) throws Exception {
    check(bytes.length<=LIMIT);
    String patch=text(bytes);
    Set<String> paths=new LinkedHashSet<>();
    String current=null;
    boolean binary=false;
    for(String line:patch.split("\n")){
      if(line.startsWith("diff --git ")){
        binary=false;
        String[] parts=line.split(" ",-1);
        check(parts.length==4 && parts[2].startsWith("a/"));
        current=parts[2].substring(2);
        check(parts[3].equals("b/"+current) && SourceTree.editable(current)
            && (current.startsWith(ROOT)||current.equals(SkillScope.FILE)||visual(current))
            && paths.add(current) && paths.size()<=64);
      } else {
        check(current!=null);
        if(line.equals("GIT binary patch")){
          check(image(current));
          if(live.has(current))throw new Conflict("existing");
          binary=true;
        } else if(binary){
          if(line.startsWith("literal ")){
            check(line.matches("literal [0-9]{1,5}") && Integer.parseInt(line.substring(8))<=71994);
          } else check(line.isEmpty() || line.matches("[A-Za-z][!-~]{5,65}"));
        } else if(line.startsWith("--- "))check(line.equals("--- a/"+current)||line.equals("--- /dev/null"));
        else if(line.startsWith("+++ "))check(line.equals("+++ b/"+current));
        else check(line.startsWith(" ")||line.startsWith("+")||line.startsWith("-")
            ||line.startsWith("@@ ")||line.startsWith("\\ No newline")||line.equals("new file mode 100644")
            ||line.matches("index [a-f0-9]+[.][.][a-f0-9]+( 100644)?"));
      }
    }
    check(!paths.isEmpty());
    Path temp=Files.createTempDirectory(cache,"skill-review-");
    try{
      Path tree=Files.createDirectory(temp.resolve("tree"));
      for(String path:paths)if(!path.equals(SkillScope.FILE)&&live.has(path)){
        if(path.startsWith(ROOT))throw new Conflict("existing");
        SourceTree.write(tree.resolve(path),path,live.getString(path));
      }
      Path input=Files.write(temp.resolve("input"),bytes);
      for(boolean dry:new boolean[]{true,false}){
        ProcessBuilder builder=new ProcessBuilder(git,"apply","--no-index","--whitespace=nowarn");
        if(dry)builder.command().add("--check");
        builder.directory(tree.toFile()).redirectInput(input.toFile())
            .redirectErrorStream(true).redirectOutput(temp.resolve("result").toFile());
        builder.environment().clear();
        builder.environment().put("HOME",temp.toString());
        builder.environment().put("GIT_CEILING_DIRECTORIES",temp.toString());
        builder.environment().put("GIT_CONFIG_NOSYSTEM","1");
        Process job=builder.start();
        try{
          if(!job.waitFor(8,TimeUnit.SECONDS))throw new Conflict("patch");
          if(job.exitValue()!=0){
            // Only validated paths, never raw Git diagnostics, go back to the requesting task.
            String report=new String(Files.readAllBytes(temp.resolve("result")),StandardCharsets.UTF_8);
            StringJoiner affected=new StringJoiner("\n");
            for(String path:paths)if(report.contains(path+":"))affected.add(path);
            throw new Conflict("patch",affected.toString());
          }
        } finally {if(job.isAlive())job.destroyForcibly();}
      }
      Map<String,String> edits=new TreeMap<>();
      for(String path:paths){
        Path file=tree.resolve(path);
        check(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)&&Files.size(file)<=384000);
        byte[] raw=Files.readAllBytes(file);
        edits.put(path,image(path) ? "base64:"+Base64.getEncoder().encodeToString(raw) : text(raw));
      }
      return new SkillImport(live,origin,sha(bytes),edits);
    }finally {
      try(java.util.stream.Stream<Path> walk=Files.walk(temp)){
        for(Path p:(Iterable<Path>)walk.sorted(Comparator.reverseOrder())::iterator)Files.deleteIfExists(p);
      }
    }
  }
}
