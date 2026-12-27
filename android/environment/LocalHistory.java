package app.vivy.android;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** One private bare repository per stable project. Run on the serial workspace executor. */
final class LocalHistory {
  private final File git, repo;
  private static final String ENCODING = "\nVivy-Base64: ";
  private static final int LIMIT = 16 * 1024 * 1024;

  LocalHistory(Context context, String stableProjectId) throws Exception {
    this(context.getNoBackupFilesDir(),
        new File(context.getApplicationInfo().nativeLibraryDir, "libgit.so"), stableProjectId);
  }

  LocalHistory(File root, File executable, String project) throws Exception {
    if (project.trim().isEmpty()) throw new IOException("Missing project identity");
    if (!executable.isAbsolute() || !executable.canExecute()) throw new IOException("Local Git unavailable");
    git = executable;
    byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes(project));
    repo = new File(new File(root,"local-history"),
        Base64.getUrlEncoder().withoutPadding().encodeToString(hash) + ".git");
    Files.createDirectories(repo.toPath());
    if (!new File(repo,"HEAD").isFile()) {
      try (Run run = new Run()) {
        run.command(null, "init", "--quiet", "--bare", "--template=");
      }
    }
  }

  private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
  private static String text(byte[] value) { return new String(value, StandardCharsets.UTF_8); }

  private static String branch(String ref) throws IOException {
    if (!validRef(ref))
      throw new IOException("Invalid local branch");
    return "refs/heads/" + ref;
  }

  static boolean validRef(String ref) {
    return ref != null && ref.length() <= 180
        && ref.matches("[a-zA-Z0-9_-]+(/[a-zA-Z0-9_-]+)*");
  }

  private static String oid(String id) throws IOException {
    if (!id.matches("[0-9a-f]{40}")) throw new IOException("Invalid Git object id");
    return id;
  }

  private static void path(String key) throws IOException {
    if (key.length()>512 || key.matches("(?s).*([\\p{Cntrl}\\\\]).*"))
      throw new IOException("Invalid history path");
    for (String part : key.split("/",-1))
      if (part.isEmpty() || part.equals(".") || part.equals("..") || part.equalsIgnoreCase(".git"))
        throw new IOException("Invalid history path");
  }

  private static String fileAncestor(JSONObject source, String key) {
    for (int i=key.indexOf('/'); i>=0; i=key.indexOf('/',i+1)) {
      String prefix=key.substring(0,i);
      if (source.has(prefix)) return prefix;
    }
    return null;
  }

  // A disposable, isolated index avoids checking out files or interpreting project hooks.
  private final class Run implements AutoCloseable {
    final Path dir;
    Run() throws IOException { dir = Files.createTempDirectory(repo.toPath(), "work-"); }

    byte[] invoke(byte[] input, boolean allowMissing, String... args) throws Exception {
      Path in=dir.resolve("in"), out=dir.resolve("out"), err=dir.resolve("err");
      if (!args[0].equals("fast-import")) Files.write(in,input==null ? new byte[0] : input);
      List<String> argv = new ArrayList<>();
      Collections.addAll(argv,git.getPath(),"-c","core.hooksPath=/dev/null","-c","gc.auto=0","-c","transfer.unpackLimit=0");
      Collections.addAll(argv,args);
      ProcessBuilder builder = new ProcessBuilder(argv).directory(repo)
          .redirectInput(in.toFile()).redirectOutput(out.toFile()).redirectError(err.toFile());
      Map<String,String> env = builder.environment();
      env.clear();
      env.put("GIT_CONFIG_NOSYSTEM","1");
      env.put("GIT_CONFIG_GLOBAL","/dev/null");
      env.put("GIT_DIR",repo.getPath());
      env.put("GIT_INDEX_FILE",dir.resolve("index").toString());
      env.put("GIT_AUTHOR_NAME","Vivy");
      env.put("GIT_AUTHOR_EMAIL","vivy@localhost");
      env.put("GIT_COMMITTER_NAME","Vivy");
      env.put("GIT_COMMITTER_EMAIL","vivy@localhost");
      Process proc = builder.start();
      try {
        if (!proc.waitFor(20,TimeUnit.SECONDS)) throw new IOException("Git timeout: "+args[0]);
        int exit=proc.exitValue();
        if (exit!=0) {
          if (allowMissing && exit==1) return null;
          if (args[0].equals("merge-file") && exit<=127) return null;
          throw new IOException("Git "+args[0]+" failed ("+exit+")");
        }
        if (Files.size(out)>LIMIT) throw new IOException("History output exceeds project budget");
        return Files.readAllBytes(out);
      } finally {
        if (proc.isAlive()) proc.destroyForcibly();
      }
    }

    String command(byte[] input, String... args) throws Exception {
      return text(invoke(input,false,args)).trim();
    }

    @Override public void close() throws IOException {
      try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
        for (Path file : files) Files.deleteIfExists(file);
      }
      Files.deleteIfExists(dir);
    }
  }

  private static final class Blob {
    final byte[] data;
    final boolean binary;
    Blob(String value) {
      if (value.startsWith("base64:")) {
        String encoded=value.substring(7);
        byte[] decoded=null;
        try {
          decoded=Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException literal) {
          // A text file may start with the marker without being a binary asset.
        }
        if (decoded!=null && Base64.getEncoder().encodeToString(decoded).equals(encoded)) {
          data=decoded;
          binary=true;
          return;
        }
      }
      data=bytes(value);
      binary=false;
    }
  }

  // Stream each distinct legacy blob once. The bundled Git includes fast-import,
  // but not its optional unpack-objects helper (transfer.unpackLimit=0).
  final class Import implements AutoCloseable {
    private final Run run;
    private final OutputStream output;
    private final Set<String> binaryBlobs=new HashSet<>();
    private final Map<String,Integer> blobs=new HashMap<>(), commits=new LinkedHashMap<>();
    private int mark;

    Import() throws IOException {
      run=new Run();
      output=new BufferedOutputStream(Files.newOutputStream(run.dir.resolve("in")));
    }

    private void write(String line) throws IOException { output.write(bytes(line)); }
    private void data(byte[] value) throws IOException {
      write("data "+value.length+"\n");
      output.write(value);
      output.write('\n');
    }

    void blob(String hash,String value) throws IOException {
      Blob b=new Blob(value);
      mark++;
      if (b.binary) binaryBlobs.add(hash);
      blobs.put(hash,mark);
      write("blob\nmark :"+mark+"\n");
      data(b.data);
    }

    private String parent(String id) throws IOException {
      Integer m=commits.get(id);
      return m==null ? oid(id) : ":"+m;
    }

    void snapshot(String name,SortedMap<String,String> files,String left,String right,long time)
        throws Exception {
      JSONArray binary=new JSONArray();
      for (Map.Entry<String,String> file:files.entrySet()) {
        String key=file.getKey();
        path(key);
        for (int i=key.indexOf('/');i>=0;i=key.indexOf('/',i+1))
          if (files.containsKey(key.substring(0,i))) throw new IOException("File blocks source directory");
        Integer ref=blobs.get(file.getValue());
        if (ref==null) throw new IOException("Missing legacy object");
        if (binaryBlobs.contains(file.getValue())) binary.put(key);
      }
      String from=left.isEmpty() ? "" : "from "+parent(left)+"\n";
      String merge=right.isEmpty() || right.equals(left) ? "" : "merge "+parent(right)+"\n";
      commits.put(name,++mark);
      write("commit "+branch("snapshots/"+name)+"\nmark :"+mark+
          "\ncommitter Vivy <vivy@localhost> "+time+" +0000\n");
      data(bytes("Workspace snapshot\n"+ENCODING+binary+"\n"));
      write(from+merge+"deleteall\n");
      for (Map.Entry<String,String> file:files.entrySet()) {
        String key=file.getKey().replace("\"","\\\"");
        write("M 100644 :"+blobs.get(file.getValue())+" \""+key+"\"\n");
      }
      write("\nget-mark :"+mark+"\n");
    }

    Map<String,String> finish() throws Exception {
      write("done\n");
      output.close();
      String[] ids=run.command(null,"fast-import","--quiet","--done").split("\n");
      if (ids.length!=commits.size()) throw new IOException("Incomplete history import");
      Map<String,String> result=new LinkedHashMap<>();
      int i=0;
      for (String key:commits.keySet()) result.put(key,oid(ids[i++]));
      return result;
    }

    public void close() throws IOException {
      try { output.close(); } finally { run.close(); }
    }
  }

  byte[] contributionPatch(String before, String after) throws Exception {
    try (Run run = new Run()) {
      return run.invoke(null,false,"diff","--no-ext-diff","--no-textconv","--no-renames",
          "--binary",oid(before),oid(after),"--",".",":(exclude).skill/skills.json");
    }
  }

  String head(String ref) throws Exception {
    try (Run run = new Run()) {
      byte[] value = run.invoke(null,true,"rev-parse","--verify","--quiet",branch(ref));
      return value==null ? "" : oid(text(value).trim());
    }
  }

  JSONArray branches() throws Exception {
    try (Run run = new Run()) {
      byte[] raw = run.invoke(null, false, "for-each-ref",
          "--format=%(refname)%00%(objectname)%00%(committerdate:unix)%00%(subject)",
          "refs/heads/branches/");
      JSONArray rows = new JSONArray();
      for (String line : text(raw).split("\n")) {
        if (line.isEmpty()) continue;
        String[] fields = line.split("\0", -1);
        if (fields.length != 4 || !fields[0].startsWith("refs/heads/branches/")) continue;
        String shortName = fields[0].substring("refs/heads/branches/".length());
        if (!validRef(shortName) || !fields[1].matches("[0-9a-f]{40}")) continue;
        String name = "branches/" + shortName;
        long time = 0;
        try { time = Long.parseLong(fields[2]); } catch (NumberFormatException ignored) {}
        rows.put(new JSONObject().put("name", name).put("displayName", shortName).put("ref", name)
            .put("revision", fields[1]).put("time", time).put("message", fields[3]));
      }
      return rows;
    }
  }

  void set(String ref, String id, String expected) throws Exception {
    oid(id);
    if (!expected.isEmpty()) oid(expected);
    String old = expected.isEmpty() ? "0000000000000000000000000000000000000000" : expected;
    try (Run run = new Run()) {
      run.command(null, "update-ref", branch(ref), id, old);
    }
  }

  String commit(String ref, JSONObject source, String message, String... parents) throws Exception {
    return commitChecked(ref,source,message,()->true,parents);
  }

  String commitChecked(String ref, JSONObject source, String message,
      java.util.function.BooleanSupplier current,String... parents) throws Exception {
    String old = head(ref);
    if (parents.length==0 && !old.isEmpty()) parents=new String[]{old};
    for (String parent : parents) oid(parent);
    try (Run run = new Run()) {
      List<String> paths = new ArrayList<>();
      source.keys().forEachRemaining(paths::add);
      Collections.sort(paths);
      StringBuilder inputs = new StringBuilder();
      JSONArray images = new JSONArray();
      int index=0;
      long batchSize=0;
      // Only numeric temporary names reach the filesystem. Git receives validated
      // project paths via NUL-delimited index records and stores the original bytes.
      for (String key : paths) {
        path(key);
        if (fileAncestor(source,key)!=null) throw new IOException("File blocks source directory");
        if (!(source.get(key) instanceof String)) throw new IOException("Expected source string");
        String value = source.getString(key);
        Blob blob=new Blob(value);
        byte[] data=blob.data;
        if (blob.binary) images.put(key);
        // Account for the cat-file header and delimiter so every commit is readable.
        batchSize+=data.length+64L;
        if (batchSize>LIMIT) throw new IOException("Source exceeds history budget");
        Path file=run.dir.resolve("blob"+index++);
        Files.write(file,data);
        inputs.append(file).append('\n');
      }
      StringBuilder entries = new StringBuilder();
      if (!paths.isEmpty()) {
        String[] hashes = run.command(bytes(inputs.toString()),"hash-object","-w","--no-filters","--stdin-paths").split("\n");
        if (hashes.length!=paths.size()) throw new IOException("Incomplete Git object set");
        for (int i=0;i<hashes.length;i++)
          entries.append("100644 ").append(oid(hashes[i])).append('\t').append(paths.get(i)).append('\0');
        run.command(bytes(entries.toString()),"update-index","-z","--index-info");
      } else {
        run.command(null,"read-tree","--empty");
        run.command(new byte[0],"hash-object","-t","tree","-w","--stdin");
      }
      String tree=oid(run.command(null,"write-tree"));
      String body=message.trim()+"\n"+ENCODING+images+"\n";
      if (!old.isEmpty()) {
        String previous=text(run.invoke(null,false,"cat-file","commit",old));
        boolean same=previous.startsWith("tree "+tree+"\n") && previous.endsWith(ENCODING+images+"\n");
        if (same && (parents.length==1 && parents[0].equals(old) ||
            previous.startsWith("tree "+tree+"\nparent "+String.join("\nparent ",parents)+"\nauthor ")
            && previous.endsWith("\n\n"+body))) return old;
        if (!parents[0].equals(old)) throw new IOException("Local branch advanced");
      }
      List<String> args = new ArrayList<>(Arrays.asList("commit-tree",tree));
      for (String parent : parents) Collections.addAll(args,"-p",parent);
      String id=oid(run.command(bytes(body),args.toArray(new String[0])));
      String expected=old.isEmpty()?"0000000000000000000000000000000000000000":old;
      if(!current.getAsBoolean())throw new IOException("Cancelled");
      try {
        run.command(null,"update-ref",branch(ref),id,expected);
      } catch (IOException conflict) {
        throw new IOException("Local branch advanced", conflict);
      }
      return id;
    }
  }

  private static String line(ByteArrayInputStream stream) throws IOException {
    ByteArrayOutputStream out=new ByteArrayOutputStream();
    for (int ch; (ch=stream.read())!=-1;) {
      if (ch=='\n') return text(out.toByteArray());
      out.write(ch);
    }
    throw new IOException("Incomplete Git header");
  }

  JSONObject read(String commit) throws Exception {
    try (Run run = new Run()) {
      String header=text(run.invoke(null,false,"cat-file","commit",oid(commit)));
      int at=header.lastIndexOf(ENCODING);
      if (at<0) throw new IOException("Missing source encoding");
      JSONArray images=new JSONArray(header.substring(at+ENCODING.length()));
      Set<String> binary=new HashSet<>();
      for (int i=0;i<images.length();i++) binary.add(images.getString(i));
      String listing=text(run.invoke(null,false,"ls-tree","-rz",commit));
      JSONObject source=new JSONObject();
      if (listing.isEmpty()) return source;
      Map<String,String> paths=new LinkedHashMap<>();
      StringBuilder batch=new StringBuilder();
      for (String entry : listing.split("\0")) {
        if (!entry.startsWith("100644 blob ") || entry.indexOf('\t')!=52)
          throw new IOException("Unsupported Git entry");
        String key=entry.substring(53), id=oid(entry.substring(12,52));
        path(key);
        paths.put(key,id);
        batch.append(id).append('\n');
      }
      ByteArrayInputStream stream=new ByteArrayInputStream(run.invoke(bytes(batch.toString()),false,"cat-file","--batch"));
      for (Map.Entry<String,String> row : paths.entrySet()) {
        String[] fields=line(stream).split(" ");
        if (fields.length!=3 || !fields[0].equals(row.getValue()) || !"blob".equals(fields[1]))
          throw new IOException("Wrong Git object");
        int size=Integer.parseInt(fields[2]);
        if (size<0 || size>=stream.available()) throw new IOException("Incomplete Git blob");
        byte[] data=new byte[size];
        if (stream.read(data,0,size)!=size || stream.read()!='\n') throw new IOException("Incomplete Git data");
        source.put(row.getKey(),binary.contains(row.getKey()) ? "base64:"+Base64.getEncoder().encodeToString(data) : text(data));
      }
      return source;
    }
  }

  JSONObject merge(String base,String ours,String theirs) throws Exception {
    JSONObject before=read(base), left=read(ours), right=read(theirs);
    return merge(before,left,right);
  }

  JSONObject merge(JSONObject before,JSONObject left,JSONObject right) throws Exception {
    ThreeWay merged=new ThreeWay(before,left,right);
    JSONArray conflicts=new JSONArray();
    try (Run run=new Run()) {
      for (int i=0;i<merged.conflicts.length();i++) {
        String key=merged.conflicts.getJSONObject(i).getString("path");
        String b=before.optString(key), l=left.optString(key), r=right.optString(key);
        if (before.has(key) && left.has(key) && right.has(key) && !key.endsWith(".json")
            && !b.startsWith("base64:") && !l.startsWith("base64:") && !r.startsWith("base64:")) {
          Files.write(run.dir.resolve("ours"),bytes(l));
          Files.write(run.dir.resolve("base"),bytes(b));
          Files.write(run.dir.resolve("theirs"),bytes(r));
          byte[] data=run.invoke(null,false,"merge-file","-p",run.dir.resolve("ours").toString(),
              run.dir.resolve("base").toString(),run.dir.resolve("theirs").toString());
          if (data!=null) {
            merged.source.put(key,text(data));
            continue;
          }
        }
        conflicts.put(key);
      }
    }
    // Concurrent additions can be distinct paths yet impossible in one Git tree.
    // Keep our side and report the incoming path instead of silently losing a file.
    Set<String> blocked=new TreeSet<>();
    for (Iterator<String> it=merged.source.keys();it.hasNext();) {
      String key=it.next(), ancestor=fileAncestor(merged.source,key);
      if (ancestor!=null) blocked.add(left.has(ancestor) ? key : ancestor);
    }
    for (String key : blocked) {
      merged.source.remove(key);
      conflicts.put(key);
    }
    return new JSONObject().put("source",merged.source).put("conflicts",conflicts);
  }
}
