package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.w3c.dom.*;

/** Inputs for AAPT2, Kotlin, javac and D8. Never unpack library paths into host sources. */
final class AndroidLibraries {
  private static final String NS = "http://schemas.android.com/apk/res/android";
  final List<String> jars = new ArrayList<>(), packages = new ArrayList<>();
  final List<File> resources = new ArrayList<>();
  final Map<String,File> nativeFiles = new LinkedHashMap<>();
  private final List<Element> manifests = new ArrayList<>();
  private int entries = 24000;
  private long remaining = 96L * 1024 * 1024;

  AndroidLibraries(File job, File kit, MavenGraph graph, String applicationId) throws Exception {
    this(job,kit,graph,applicationId,null);
  }

  AndroidLibraries(File job, File kit, MavenGraph graph, String applicationId, File engine) throws Exception {
    int index=0;
    if (engine!=null) extract(engine,new File(job,"engine"),applicationId,true);
    else if (graph==null || graph.binaries.isEmpty()) return;
    if (graph!=null) for (File file : graph.binaries.values()) {
      if (file.getName().endsWith(".jar")) jars.add(file.toString());
      else extract(file,new File(job,"aar"+index++),applicationId,false);
    }
    Set<String> classes = new HashSet<>();
    for (String path : jars) {
      try (ZipFile jar = new ZipFile(path)) {
        Enumeration<? extends ZipEntry> items = jar.entries();
        while (items.hasMoreElements()) {
          ZipEntry e = items.nextElement();
          validate(e);
          String name = e.getName();
          if (name.endsWith(".class") && !classes.add(name))
            throw new IOException("Duplicate library class: "+name);
          if (!e.isDirectory() && !name.endsWith(".class") && !name.startsWith("META-INF/")
              && !name.endsWith(".java")) throw new IOException("Unsupported JAR resource: "+name);
          if (name.startsWith("META-INF/services/") || name.startsWith("META-INF/versions/"))
            throw new IOException("Unsupported JAR metadata: "+name);
        }
      }
    }
    File[] builtins = new File(kit,"api").listFiles((dir,name)->name.endsWith(".jar"));
    if (builtins==null) throw new IOException("Missing compiler API");
    for (File builtin:builtins) {
      try (ZipFile jar=new ZipFile(builtin)) {
        for (String name:classes)
          if (jar.getEntry(name)!=null) throw new IOException("Already in compiler kit: "+name);
      }
    }
  }

  private void validate(ZipEntry e) throws IOException {
    String name=e.getName();
    if (--entries<0 || e.getSize()<0 || e.getSize()>16777216 || (remaining-=e.getSize())<0
        || name.startsWith("/") || name.contains("\\") || name.contains("..")
        || name.contains("//") || name.contains(":") || name.length()>512)
      throw new IOException("Invalid or oversized library entry");
  }

  static String engineLibrary(String path) throws IOException {
    if (!path.matches("jni/(arm64-v8a|armeabi-v7a|x86|x86_64)/lib(godot_android|c[+][+]_shared)[.]so"))
      throw new IOException("Unexpected engine library: "+path);
    return path.startsWith("jni/arm64-v8a/") ? "lib/"+path.substring(4) : null;
  }

  private void extract(File file, File dir,String applicationId,boolean engine) throws Exception {
    try (ZipFile zip=new ZipFile(file)) {
      Enumeration<? extends ZipEntry> items=zip.entries();
      while (items.hasMoreElements()) {
        ZipEntry e=items.nextElement();
        String n=e.getName();
        String nativePath=null;
        if (engine && n.startsWith("jni/") && !e.isDirectory()) {
          nativePath=engineLibrary(n);
          if (nativePath==null) continue;
          if (--entries<0 || e.getSize()<64 || e.getSize()>72L*1024*1024 || (remaining-=e.getSize())<0)
            throw new IOException("Invalid engine size");
        } else validate(e);
        if (e.isDirectory()) continue;
        boolean jar=n.equals("classes.jar") || n.matches("libs/[^/]+[.]jar");
        if (nativePath!=null || n.equals("AndroidManifest.xml") || n.startsWith("res/") || jar) {
          File dest=new File(dir,n);
          Files.createDirectories(dest.getParentFile().toPath());
          try (InputStream in=zip.getInputStream(e);
              OutputStream out=Files.newOutputStream(dest.toPath(),StandardOpenOption.CREATE_NEW)) {
            byte[] bytes=new byte[16384];
            int count;
            long left=e.getSize();
            while ((count=in.read(bytes))!=-1) {
              if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
              if ((left-=count)<0) throw new IOException("Invalid AAR length");
              out.write(bytes,0,count);
            }
            if (left!=0) throw new IOException("Truncated AAR");
          }
          if (jar) jars.add(dest.toString());
          if (nativePath!=null) nativeFiles.put(nativePath,dest);
        } else if (!n.matches("R.txt|public.txt|proguard.txt|lint.jar|annotations.zip|META-INF/.*"))
          throw new IOException("Unsupported AAR input: "+n);
      }
    }
    File manifest=new File(dir,"AndroidManifest.xml");
    if (manifest.length()>524288) throw new IOException("Library manifest too large");
    String xml=new String(Files.readAllBytes(manifest.toPath()),StandardCharsets.UTF_8);
    xml=xml.replace("${applicationId}",applicationId);
    if (xml.contains("${") || xml.contains("tools:")) throw new IOException("Manifest requires Gradle merger");
    Element root=MavenGraph.xml(xml);
    String pkg=root.getAttribute("package");
    if (!root.getTagName().equals("manifest") || !pkg.matches("[A-Za-z_]\\w*(\\.[A-Za-z_]\\w*)+")
        || packages.contains(pkg) || pkg.equals(AppIdentity.NAMESPACE))
      throw new IOException("Invalid or duplicate library namespace");
    // The pinned adapter needs neither the downloader nor a second FileProvider.
    if (engine) {
      if (!pkg.equals("org.godotengine.godot") || nativeFiles.size()!=2)
        throw new IOException("Incomplete Godot ARM64 runtime");
    } else manifests.add(root);
    packages.add(pkg);
    File res=new File(dir,"res");
    if (res.isDirectory()) resources.add(res);
  }

  void merge(Element root,Element app) throws IOException {
    for (Element manifest : manifests) {
      String pkg=manifest.getAttribute("package");
      for (Element e : MavenGraph.children(manifest,null)) {
        String tag=e.getTagName();
        if (tag.equals("uses-sdk")) {
          String min=e.getAttributeNS(NS,"minSdkVersion");
          if (!min.isEmpty() && (!min.matches("[0-9]{1,3}") || Integer.parseInt(min)>28))
            throw new IOException(pkg+" requires API "+min);
        } else if (tag.equals("application")) {
          if (e.hasAttributes()) throw new IOException("Library application attributes require review");
          for (Element component : MavenGraph.children(e,null)) {
            if (!component.getTagName().matches("activity|service|receiver|provider|meta-data"))
              throw new IOException("Unsupported component: "+component.getTagName());
            if (!component.getTagName().equals("meta-data")) {
              if ("true".equals(component.getAttributeNS(NS,"exported"))
                  || !MavenGraph.children(component,"intent-filter").isEmpty())
                throw new IOException("Review exported library component: "+pkg);
              component.setAttributeNS(NS,"android:exported","false");
              String name=component.getAttributeNS(NS,"name");
              if (name.startsWith(".") || !name.contains("."))
                component.setAttributeNS(NS,"android:name",pkg+(name.startsWith(".")?"":".")+name);
            }
            append(app,component);
          }
        } else if (tag.matches("uses-permission|uses-feature")) append(root,e);
        else throw new IOException("Unsupported manifest element: "+tag);
      }
    }
  }

  private static void append(Element parent,Element e) throws IOException {
    String name=e.getAttributeNS(NS,"name");
    if (name.isEmpty()) throw new IOException("Missing android:name");
    for (Element prior : MavenGraph.children(parent,e.getTagName())) {
      if (name.equals(prior.getAttributeNS(NS,"name"))) {
        if (e.getTagName().equals("uses-permission") && e.getAttributes().getLength()==1
            && prior.getAttributes().getLength()==1) return;
        throw new IOException("Manifest collision: "+name);
      }
    }
    parent.appendChild(parent.getOwnerDocument().importNode(e,true));
  }
}
