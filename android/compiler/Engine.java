package app.vivy.android;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.*;
import org.json.JSONObject;

final class Engine {
  interface Progress {
    void show(int n, String en, String cn);
  }

  private final Context context;
  private ComponentInputs inputs;
  private final File job;
  private File home, bin;
  private File kit, deviceSdk;
  String projectLock;
  private final Progress progress;
  private volatile boolean cancelled;
  private volatile Process active;

  Engine(Context ctx, Progress listener) {
    this(ctx, listener, new File(ctx.getNoBackupFilesDir(), "compiler/current"));
  }

  Engine(Context ctx, Progress listener, File work) {
    context = ctx;
    job = work;
    progress = listener;
  }

  void cancel() {
    cancelled = true;
    Process p = active;
    if (p != null) p.destroyForcibly();
  }

  private void check() throws IOException {
    if (cancelled || Thread.currentThread().isInterrupted())
      throw new InterruptedIOException("Cancelled");
  }

  private static File directory(File file) throws IOException {
    if (!file.isDirectory() && !file.mkdirs())
      throw new IOException("Not enough space to create " + file.getName());
    return file;
  }

  private static void remove(File f) {
    if (!f.exists()) return;
    if (f.isDirectory() && !Files.isSymbolicLink(f.toPath())) {
      File[] list = f.listFiles();
      if (list != null) for (File child : list) remove(child);
    }
    f.delete();
  }

  private void copy(InputStream in, OutputStream out, int limit) throws IOException {
    byte[] buffer = new byte[65536];
    int n;
    while ((n = in.read(buffer)) != -1) {
      check();
      if ((limit -= n) < 0) throw new IOException("Input too large");
      out.write(buffer, 0, n);
    }
  }

  private static String text(File f) throws IOException {
    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
  }

  private void restoreJar(InputStream raw, OutputStream target) throws Exception {
    // Close only the nested stream, leaving the surrounding kit readable.
    try (ZipInputStream entries =
            new ZipInputStream(
                new FilterInputStream(raw) {
                  @Override
                  public void close() {}
                });
        ZipOutputStream jar = new ZipOutputStream(new BufferedOutputStream(target, 131072))) {
      jar.setLevel(3);
      byte[] buffer = new byte[32768];
      ZipEntry e;
      while ((e = entries.getNextEntry()) != null) {
        check();
        ZipEntry dest = new ZipEntry(e.getName());
        dest.setTime(946684800000L);
        if (e.getName().equals("resources.arsc")) {
          dest.setMethod(ZipEntry.STORED);
          dest.setSize(e.getSize());
          dest.setCrc(e.getCrc());
        }
        jar.putNextEntry(dest);
        int n;
        while ((n = entries.read(buffer)) != -1) jar.write(buffer, 0, n);
        jar.closeEntry();
      }
    }
  }

  private void removeTools(File directory, File keep) {
    File[] saved = directory.listFiles();
    if (saved == null) return;
    for (File f : saved)
      if (!f.equals(keep) && (f.getName().startsWith("kit-") || f.getName().equals("unpacking")))
        remove(f);
  }

  // A missing or stale bootstrap file needs at most one replacement file at a time.
  static boolean reusablePayload(File dir, boolean external) {
    return new File(dir,"ready").isFile() && payload(dir, external);
  }

  private static boolean payload(File dir, boolean external) {
    File platform = new File(dir,"android/android.jar");
    if (external ? platform.exists() : platform.length() <= 0) return false;
    for (String name : new String[]{
        "android/d8.jar","compiler/plugin.jar","packages.txt","libs.zip","resources.jar"})
      if (new File(dir,name).length()<=0) return false;
    for (String name : new String[]{"runtime","api"}) {
      String[] files=new File(dir,name).list();
      if (files==null || files.length==0) return false;
    }
    return true;
  }

  File toolBin() { return bin; }

  private void resolveTools() throws IOException {
    if (inputs != null) return;
    ComponentInputs choice = ComponentInputs.builder(context);
    home = choice.cache(context);
    bin = choice.bin;
    inputs = choice;
  }

  private void unpack() throws Exception {
    resolveTools();
    directory(home);
    synchronized (Engine.class) {
      try (RandomAccessFile lock = new RandomAccessFile(new File(home, "kit.lock"), "rw");
           java.nio.channels.FileLock held = lock.getChannel().lock()) {
        restoreTools();
      }
    }
  }

  private void restoreTools() throws Exception {
    String id;
    try (InputStream i = inputs.open("kit.id")) {
      byte[] hash = new byte[64];
      new DataInputStream(i).readFully(hash);
      id = new String(hash, StandardCharsets.US_ASCII);
    }
    if (!id.matches("[0-9a-f]{64}")) throw new IOException("Invalid compiler tool ID");
    kit = new File(home, "kit-" + id);
    directory(home);
    if (Files.isSymbolicLink(kit.toPath())) throw new IOException("Invalid compiler cache");
    removeTools(home, kit);
    boolean external = inputs.usesDevicePlatform();
    if (external) {
      deviceSdk = new AndroidPlatform(context.getNoBackupFilesDir()).cached();
      if (deviceSdk == null) throw new IOException("Prepare Android 36 with /build check");
    }
    boolean repair = reusablePayload(kit, external);
    if (repair && RuntimeCache.current(kit)) return;
    if (!repair) remove(kit);
    progress.show(1, repair ? "Checking compiler runtime" : "Preparing compiler cache",
        repair ? "正在检查编译运行环境" : "正在初始化编译缓存");
    if (!repair && home.getUsableSpace() < 450L * 1024 * 1024)
      throw new IOException("Free at least 450 MiB before installing the compiler tools.");
    // Validate the signed package's compressed toolset before rebuilding an evicted cache.
    try (InputStream raw=inputs.open("kit.xz")) {
      java.security.MessageDigest sha=java.security.MessageDigest.getInstance("SHA-256");
      byte[] chunk=new byte[131072];
      for (int n; (n=raw.read(chunk))!=-1;) { check(); sha.update(chunk,0,n); }
      StringBuilder actual=new StringBuilder();
      for (byte b : sha.digest()) actual.append(String.format(Locale.ROOT,"%02x",b));
      if (!id.contentEquals(actual)) throw new IOException("Compiler checksum failed. Use a complete same-signed update.");
    }
    File staging = new File(home, "unpacking");
    remove(staging);
    directory(staging);
    // Keep all the compiler inputs together when Android evicts a cache.
    try {
      context
          .getSystemService(android.os.storage.StorageManager.class)
          .setCacheBehaviorGroup(staging, true);
    } catch (IOException | UnsupportedOperationException unavailable) {
      // File systems without cache grouping still support manual cache clearing.
    }
    Set<String> runtime = new HashSet<>(Arrays.asList(RuntimeCache.MODULES, RuntimeCache.JVM));
    try (ZipInputStream in =
        new ZipInputStream(
            new BufferedInputStream(
                new org.tukaani.xz.XZInputStream(
                    new BufferedInputStream(inputs.open("kit.xz"), 131072), 24576),
                131072))) {
      ZipEntry entry;
      while ((entry = in.getNextEntry()) != null) {
        String name = entry.getName();
        check();
        boolean bootstrap = runtime.remove(name);
        if (repair && !bootstrap) continue;
        File original = new File(kit, name);
        if (repair) {
          if (!new File(kit.getCanonicalFile(),name).equals(original.getCanonicalFile())) throw new IOException("Invalid runtime path");
          if (RuntimeCache.matches(original,entry)) continue;
          if (home.getUsableSpace() < entry.getSize()) throw new IOException("Insufficient space to repair compiler runtime");
        }
        boolean flat = name.endsWith(".jar.flat");
        File next = new File(staging, flat ? name.substring(0, name.length() - 5) : name);
        if (!next.getCanonicalPath().startsWith(staging.getCanonicalPath() + "/"))
          throw new IOException("Invalid tool path");
        if (entry.isDirectory()) continue;
        directory(next.getParentFile());
        try (OutputStream out = new FileOutputStream(next)) {
          if (!next.setReadOnly()) throw new IOException("Cannot protect tool files");
          if (flat) restoreJar(in, out);
          else copy(in, out, 170000000);
        }
        if (repair) {
          in.closeEntry();
          check();
          directory(original.getParentFile());
          Files.move(next.toPath(),original.toPath(),StandardCopyOption.ATOMIC_MOVE,
              StandardCopyOption.REPLACE_EXISTING);
        }
      }
      if (!runtime.isEmpty()) throw new IOException("Missing compiler runtime");
    } catch (Exception failure) {
      remove(staging);
      throw failure;
    }
    File verified = repair ? kit : staging;
    if (!payload(verified, external)) throw new IOException("Incomplete compiler extraction. Check storage and retry.");
    check();
    Path ready = new File(staging, "ready").toPath();
    Files.write(ready, RuntimeCache.stamp(verified), StandardOpenOption.CREATE_NEW);
    if (repair) {
      Files.move(ready,new File(kit,"ready").toPath(),StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
      remove(staging);
    } else Files.move(staging.toPath(),kit.toPath(),StandardCopyOption.ATOMIC_MOVE);
  }

  static String jars(File folder) throws IOException {
    File[] names = folder.listFiles((d, s) -> s.endsWith(".jar"));
    if (names == null || names.length == 0) throw new IOException("Missing dependencies");
    Arrays.sort(names);
    List<String> paths = new ArrayList<>();
    for (File p : names) paths.add(p.getAbsolutePath());
    return String.join(":", paths);
  }

  private static List<String> args(String... values) {
    return new ArrayList<>(Arrays.asList(values));
  }

  void run(List<String> command) throws Exception {
    check();
    File log = new File(job, "diagnostics");
    ProcessBuilder pb =
        new ProcessBuilder(command).directory(job).redirectErrorStream(true).redirectOutput(log);
    Map<String, String> env = pb.environment();
    String java = new File(kit, "jre").toString();
    env.put("HOME", job.toString());
    env.put("TMPDIR", job.toString());
    env.put("JAVA_HOME", java);
    env.put("LD_LIBRARY_PATH", java + "/lib/server:" + java + "/lib");
    Process p = pb.start();
    active = p;
    try {
      check();
      if (!p.waitFor(200, TimeUnit.SECONDS)) {
        String stage=command.contains("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler")?"Kotlin":
            command.contains("jdk.compiler/com.sun.tools.javac.Main")?"Java":
            command.contains("com.android.tools.r8.D8")?"D8":"resources";
        throw new java.util.concurrent.TimeoutException(stage+" timed out after 200s. Source retained. No package produced; check load before retrying.");
      }
      if (p.exitValue() != 0) {
        StringBuilder error = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(log))) {
          String line;
          while ((line = reader.readLine()) != null && error.length() < 1500) {
            if (line.contains("warning:") || line.startsWith("Note:")) continue;
            error
                .append(
                    line.replace(job.toString() + "/", "").replace(home.toString(), "<compiler>"))
                .append('\n');
          }
        }
        throw new IOException("Compiler exit " + p.exitValue() + ". " + error.toString().trim());
      }
    } finally {
      active = null;
      if (p.isAlive()) p.destroyForcibly();
    }
  }

  private List<String> java(String... parameters) {
    List<String> list =
        args(
            bin + "/libjrun.so",
            "-XX:+UseSerialGC",
            "-XX:TieredStopAtLevel=1",
            "-Xms96m",
            "-Xmx960m",
            "-XX:ActiveProcessorCount=3",
            "-Djava.io.tmpdir=" + job,
            "-Duser.home=" + job,
            "-Dfile.encoding=UTF-8",
            "-Dkotlin.colors.enabled=false",
            "-Djava.awt.headless=true",
            "-Didea.io.use.nio2=true",
            "-Dkotlin.cli.jvm.useFastJarFileSystem=false");
    Collections.addAll(list, parameters);
    return list;
  }

  private static void files(File root, String suffix, List<String> out) throws IOException {
    File[] list = root.listFiles();
    if (list == null) throw new IOException("Missing compiler outputs");
    Arrays.sort(list);
    for (File f : list) {
      if (f.isDirectory()) files(f, suffix, out);
      else if (f.getName().endsWith(suffix)) out.add(f.getAbsolutePath());
    }
  }

  static boolean sourcePath(String path) {
    return path.matches(
            "android/(?:[a-zA-Z0-9_]{1,48}/){1,6}[a-zA-Z_][a-zA-Z0-9_]{0,63}[.](java|kt)")
        || path.equals("android/app/AndroidManifest.xml")
        || path.matches(
            "android/app/res/[a-z][a-zA-Z0-9_-]{0,63}/[a-z][a-z0-9_]{0,63}[.](xml|png|webp|jpg)");
  }

  File tools() throws Exception {
    unpack();
    return kit;
  }

  String platformPath() throws Exception {
    if (kit == null) unpack();
    return (deviceSdk == null ? new File(kit, "android/android.jar") : deviceSdk).getPath();
  }

  // Exports and trusted preview slices use identical graph validation, pins, and AAR extraction.
  AndroidLibraries libraries(JSONObject source,String target,boolean update) throws Exception {
    projectLock=null;
    try {
      MavenGraph graph=null;
      if(source.has(MavenGraph.PATH)) {
        File store=context.getNoBackupFilesDir();
        String body=source.getString(MavenGraph.PATH);
        if(!update) {
          progress.show(2,"Resolving project libraries","解析工程依赖");
          body=ProjectLibraries.lock(store,target,body);
          projectLock=body;
          check();
        }
        graph=MavenGraph.load(store,body);
      }
      File engine=null;
      if (update && AppIdentity.VIVY.equals(target) && SkillAssembly.path(source.keys(),"godot") != null) {
        progress.show(2,"Verifying Godot ARM64 runtime","正在校验 Godot ARM64 引擎");
        engine=MavenGraph.godot(context.getNoBackupFilesDir());
      }
      return new AndroidLibraries(job,kit,graph,target,engine);
    } catch(Exception dependency) {
      throw new IOException(MavenGraph.PATH+": "+dependency.getMessage(),dependency);
    }
  }

  // The preview runner owns its own slice cache.
  File compile(File src,File r,String cp,String sdk,List<String> extra) throws Exception {
    return compile(null,src,r,cp,sdk,extra);
  }

  private File compile(String target, File src, File r, String cp, String sdk, List<String> extra) throws Exception {
      File classes = directory(new File(job, "classes"));
      List<String> kt =
          java(
              "-cp",
              jars(new File(kit, "compiler")),
              "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
              "-no-reflect",
              "-no-stdlib",
              "-no-jdk",
              "-jvm-target",
              "17",
              "-Xplugin=" + kit + "/compiler/plugin.jar",
              "-cp",
              cp,
              "-d",
              classes.toString());
      int options = kt.size();
      files(src, ".kt", kt);
      boolean hasKotlin = kt.size() > options;
      List<String> inputs = new ArrayList<>();
      files(src, ".java", inputs);
      if (!hasKotlin && inputs.isEmpty()) throw new IOException("Missing Java or Kotlin files");
      files(r, ".java", inputs);
      kt.addAll(inputs);
      DexReuse reuse=null;
      File output=new File(job,"dex");
      if(target!=null)try {
        reuse=new DexReuse(home,target,job,kit,kt.subList(options,kt.size()),cp,extra);
        if(reuse.restore(output)){
          progress.show(5,"Reused verified bytecode","已复用校验过的字节码");
          return output;
        }
      } catch(Exception miss){reuse=null;}
      check();
      if (hasKotlin) run(kt);
      progress.show(4, "Compiling Java", "编译 Java");
      List<String> javac =
          java(
              "-m",
              "jdk.compiler/com.sun.tools.javac.Main",
              "-proc:none",
              "-encoding",
              "UTF-8",
              "-source",
              "17",
              "-target",
              "17",
              "-cp",
              classes + ":" + cp,
              "-d",
              classes.toString());
      javac.addAll(inputs);
      if (!inputs.isEmpty()) run(javac);
      progress.show(5, "Creating Android bytecode", "生成 Android 字节码");
      File dex = directory(new File(job, "dex"));
      List<String> d8 =
          java(
              "-cp",
              kit + "/android/d8.jar",
              "com.android.tools.r8.D8",
              "--release",
              "--min-api",
              "28",
              "--thread-count",
              "3",
              "--lib",
              sdk,
              "--output",
              dex.toString());
      files(classes, ".class", d8);
      d8.addAll(extra);
      run(d8);
      if(reuse!=null)try{reuse.remember(dex);}catch(Exception ignored){ /* Optional cache. */ }
      return dex;
  }

  long build(File requestFile) throws Exception {
    try(RandomAccessFile lock=new RandomAccessFile(new File(context.getNoBackupFilesDir(),"compile.lock"),"rw");
        java.nio.channels.FileLock guard=lock.getChannel().lock()){
      return buildLocked(requestFile);
    }
  }

  private long buildLocked(File requestFile) throws Exception {
    resolveTools();
    if (!LocalBuild.supported())
      throw new IOException("This compiler needs ARM64 Android with 4 or 16 KiB memory pages.");
    progress.show(1, "Preparing the workspace", "准备构建环境");
    remove(job);
    directory(job);
    try {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (InputStream in = Files.newInputStream(requestFile.toPath())) {
        copy(in, bytes, Versions.MAX_BYTES + 65536);
      }
      JSONObject request = new JSONObject(bytes.toString("UTF-8")),
          source = request.getJSONObject("source");
      long version = request.getLong("code");
      boolean update = !request.has("project");
      String target = update ? AppIdentity.VIVY : request.getString("project");
      if (!update && bytes.size() > 4 * 1024 * 1024 + 65536) throw new IOException("Project request too large");
      if (!update && !ProjectBuild.validId(target)) throw new IOException("Invalid project package");
      if (version < 1
          || (update && version != LocalBuild.nextCode(context))
          || version > 2100000000
          || source.length() > (update ? Versions.MAX_FILES : 512)
          || source.length() == 0) throw new IOException("Unexpected project size or version");
      File assets = directory(new File(job, "assets"));
      if (update) {
        if(source.toString().getBytes(StandardCharsets.UTF_8).length > Versions.MAX_BYTES) throw new IOException("Workspace limit reached");
        List<String> violations = ProjectVerifier.architecture(source);
        if (!violations.isEmpty()) throw new IOException(violations.get(0));
        Files.write(
            new File(assets, "source.json").toPath(),
            source.toString().getBytes(StandardCharsets.UTF_8));
      }
      File unsigned = new File(job, "unsigned.apk"), signed = new File(job, "signed.apk");
      CheckedBuild checked=update?new CheckedBuild(home,context.getApplicationInfo().sourceDir+":"+version+
          ":"+UpgradeJournal.digest(source)):null;
      if (checked==null || !checked.take(unsigned)) {
        packageSource(source,update,target,version,assets,unsigned);
      } else {
        progress.show(6,"Reusing checked package","复用已检查的构建");
      }
      check();
      // Only the compiler can reuse this private unsigned candidate.
      if (update && request.optBoolean("compileOnly")) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(unsigned)) {
          for (String entry : new String[]{"AndroidManifest.xml","classes.dex","assets/source.json"})
            if (zip.getEntry(entry)==null || zip.getEntry(entry).getSize()<=0)
              throw new IOException("Missing package entry: " + entry);
        }
        long size=unsigned.length();
        checked.save(unsigned);
        return size;
      }
      progress.show(7, "Signing and checking this build", "签名并核验安装包");
      check();
      if (update) DeviceSigner.sign(context, unsigned, signed);
      else DeviceSigner.signProject(context, unsigned, signed, target);
      check();
      if (signed.length() > PersonalPackage.MAX_APK_BYTES)
        throw new IOException("Signed APK is " + signed.length() + " bytes; limit " + PersonalPackage.MAX_APK_BYTES);
      Files.move(signed.toPath(),requestFile.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
      return 0;
    } catch (Exception problem) {
      if (kit != null && !new File(kit, "jre/lib/server/libjvm.so").isFile()) remove(kit);
      throw problem;
    } finally {
      remove(job);
    }
  }

  private void packageSource(JSONObject source, boolean update,String target,long version,File assets,File unsigned)
      throws Exception {
      File src = directory(new File(job, "src"));
      for (Iterator<String> keys = source.keys(); keys.hasNext(); ) {
        String path = keys.next();
        // Directory instructions travel in the source archive, never in the compiler/resource inputs.
        if (!path.startsWith("android/") || path.endsWith("/AGENTS.md") || path.endsWith("/.skill/skills.json")) continue;
        if (!sourcePath(path)) throw new IOException("Unsupported input " + path);
        File next = new File(src, path);
        directory(next.getParentFile());
        String body = source.getString(path);
        byte[] data =
            path.matches(".*[.](webp|png|jpg)")
                ? Base64.getDecoder().decode(body.substring(7))
                : body.getBytes(StandardCharsets.UTF_8);
        Files.write(next.toPath(), data, StandardOpenOption.CREATE_NEW);
      }
      if (update) {
        SkillAssembly plan = ProjectVerifier.assembly(source);
        ProductContract.verifyRelease(context.getPackageName(), plan.manifest);
        Files.write(new File(src, "android/app/AndroidManifest.xml").toPath(),
            plan.manifest.getBytes(StandardCharsets.UTF_8));
        for (Map.Entry<String,String> module : plan.sources.entrySet()) {
          File dest = new File(src, "installed/" + module.getKey());
          directory(dest.getParentFile());
          Files.write(dest.toPath(), module.getValue().getBytes(StandardCharsets.UTF_8),
              StandardOpenOption.CREATE_NEW);
        }
      }
      directory(new File(src, "android/app/res"));
      unpack();
      progress.show(2, "Linking resources", "编译 Android 资源");
      File manifest = new File(job, "AndroidManifest.xml");
      AndroidLibraries libraries=libraries(source,target,update);
      PersonalPackage.manifest(
          new File(src, "android/app/AndroidManifest.xml"), manifest, version, target, libraries);
      File r = directory(new File(job, "generated"));
      String sdk = platformPath(), aapt = bin + "/libaapt2.so";
      run(args(aapt, "compile", "--dir", src + "/android/app/res", "-o", "resources.zip"));
      List<String> link = args(
              aapt,
              "link",
              "--manifest",
              manifest.toString(),
              "-I",
              sdk,
              "--auto-add-overlay",
              "--java",
              r.toString(),
              "--custom-package",
              update ? AppIdentity.NAMESPACE : target,
              "--extra-packages",
              text(new File(kit, "packages.txt")).trim().replace('\n', ':')
                  + (libraries.packages.isEmpty() ? "" : ":" + String.join(":",libraries.packages)),
              "-A",
              assets.toString(),
              "-o",
              "linked.apk",
              kit + "/libs.zip");
      for (File res : libraries.resources) {
        String flat = res.getParentFile()+"/compiled.zip";
        run(args(aapt,"compile","--dir",res.toString(),"-o",flat));
        link.addAll(args("-R",flat));
      }
      link.addAll(args("-R","resources.zip"));
      run(link);
      progress.show(3, "Compiling Kotlin and Compose", "编译 Kotlin 和 Compose");
      String cp = sdk + ":" + jars(new File(kit, "api"));
      if (update)
        for (String jar : new String[] {"apksig.jar", "xz.jar"}) {
          File f = new File(job, jar);
          try (InputStream in = context.getAssets().open(jar)) {
            Files.copy(in, f.toPath());
          }
          cp += ":" + f;
        }
      for (String jar : libraries.jars) cp += ":" + jar;
      File dex = compile(target, src, r, cp, sdk, libraries.jars);
      String name = update ? AppIdentity.LABEL : target;
      progress.show(6, "Packaging " + name, "打包 " + name);
      PersonalPackage.pack(
          update ? new File(context.getApplicationInfo().sourceDir) : null,
          new File(job, "linked.apk"),
          dex,
          kit,
          unsigned,libraries.nativeFiles);
  }
}
