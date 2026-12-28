package app.vivy.android;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import javax.xml.parsers.DocumentBuilderFactory;
import org.json.*;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

/** Resolve a bounded, fixed-version Maven graph. No repository or build code from a POM runs. */
final class MavenGraph {
  static final String PATH = "application/native-libraries.json";
  static final String GODOT = "org.godotengine:godot:4.4.1.stable";
  static final String GODOT_HASH = "eea688de108d7d72ed157e98a53f640ca8b4db33a4fd560d1b6774c9e4456926";

  // One reviewed host runtime, separate from user-controlled graph budgets. GodotHost
  // uses the kit's Kotlin runtime directly, not the optional FragmentActivity adapter.
  static File godot(File home) throws Exception {
    MavenGraph graph = new MavenGraph(home, new JSONObject().put(GODOT+"@aar", GODOT_HASH),
        true, new JSONObject(), 1);
    graph.remaining = graph.network = 100*MIB;
    return graph.fetch(GODOT, "aar", 100*MIB);
  }
  private static final String CENTRAL = "https://repo.maven.apache.org/maven2/";
  private static final String GOOGLE = "https://dl.google.com/dl/android/maven2/";
  final Map<String,File> binaries = new LinkedHashMap<>();
  private final Map<String,String> selected = new HashMap<>();
  private final Map<String,Model> models = new HashMap<>();
  private final Set<String> active = new HashSet<>();
  private final JSONObject hashes = new JSONObject();
  private final File cache;
  private final JSONObject pins;
  private final boolean frozen;
  private static final int MIB=1024*1024;
  private final int maxFile, maxModels;
  private int remaining;
  private int network;

  static int bounded(JSONObject budget,String field,int fallback,int ceiling) throws Exception {
    if (!budget.has(field)) return fallback;
    Object value=budget.get(field);
    if (!(value instanceof Integer) || (Integer)value<1 || (Integer)value>ceiling)
      throw new IOException("Invalid dependency budget: "+field+" (1.."+ceiling+")");
    return (Integer)value;
  }

  private MavenGraph(File home, JSONObject pins, boolean frozen, JSONObject spec, int count) throws Exception {
    JSONObject b=spec.has("budget") ? spec.getJSONObject("budget") : new JSONObject();
    for (Iterator<String> it=b.keys();it.hasNext();)
      if (!it.next().matches("roots|fileMiB|inputMiB|networkMiB"))
        throw new IOException("Unknown dependency budget option");
    int roots=bounded(b,"roots",24,48);
    if (count>roots) throw new IOException("Too many direct libraries; budget.roots="+roots);
    maxModels=Math.max(32,roots+8);
    maxFile=bounded(b,"fileMiB",16,32)*MIB;
    remaining=bounded(b,"inputMiB",32,64)*MIB;
    network=bounded(b,"networkMiB",32,64)*MIB;
    if (remaining>32*MIB && Runtime.getRuntime().maxMemory()<256L*MIB)
      throw new IOException("Extended graph needs a 256 MiB heap. Lower budget.inputMiB.");
    cache = new File(home, "maven-v1");
    Files.createDirectories(cache.toPath());
    this.pins = pins;
    this.frozen = frozen;
  }

  static String resolve(File home,String prior,JSONObject spec) throws Exception {
    JSONArray roots=spec.getJSONArray("roots");
    if (roots.length()>512) throw new IOException("Too many root entries");
    Set<String> unique = new LinkedHashSet<>();
    for (int i=0;i<roots.length();i++) unique.add(roots.getString(i));
    JSONObject old = prior.isEmpty() ? new JSONObject() : new JSONObject(prior);
    MavenGraph graph = new MavenGraph(home, old.optJSONObject("sha256"), false,spec,unique.size());
    try {
      for (String root : unique) graph.visit(root);
    } finally { graph.prune(); }
    JSONObject result=new JSONObject().put("roots",new JSONArray(unique)).put("sha256",graph.hashes);
    if (spec.has("budget")) result.put("budget",spec.getJSONObject("budget"));
    return result.toString();
  }

  static MavenGraph load(File home, String body) throws Exception {
    JSONObject lock = new JSONObject(body);
    JSONArray roots = lock.getJSONArray("roots");
    MavenGraph graph = new MavenGraph(home, lock.getJSONObject("sha256"), true,lock,roots.length());
    try {
      for (int i=0; i<roots.length(); i++) graph.visit(roots.getString(i));
    } finally { graph.prune(); }
    if (graph.hashes.length() != graph.pins.length()) throw new IOException("Stale library lock");
    return graph;
  }

  // Retain at most two full graphs. Evicted inputs are always verified against the source lock.
  private void prune() throws Exception {
    File[] files=cache.listFiles();
    if (files==null) return;
    Set<String> keep=new HashSet<>();
    for (Iterator<String> it=hashes.keys();it.hasNext();) keep.add(hashes.getString(it.next()));
    Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
    long used=0;
    for (File file:files) if (keep.contains(file.getName().split("[.]")[0])) used+=file.length();
    for (File file:files) {
      if (keep.contains(file.getName().split("[.]")[0])) continue;
      if (file.getName().endsWith(".tmp")) {
        if (System.currentTimeMillis()-file.lastModified()>3600000L) file.delete();
      } else if (used+file.length()>64L*1024*1024) file.delete();
      else used+=file.length();
    }
  }

  static long bytes(File dir) {
    if (Files.isSymbolicLink(dir.toPath())) return 0;
    if (dir.isFile()) return dir.length();
    File[] children=dir.listFiles();
    long total=0;
    if (children!=null) for (File f:children) total+=bytes(f);
    return total;
  }

  static String[] parts(String id) throws IOException {
    String[] p = id.split(":", -1);
    if (p.length != 3 || id.length()>180 || id.contains("..") ||
        !p[0].matches("[A-Za-z0-9_]+([.][A-Za-z0-9_-]+)*") ||
        !p[1].matches("[A-Za-z0-9_][A-Za-z0-9_.-]*") ||
        !p[2].matches("[0-9][A-Za-z0-9_.-]*") || p[2].endsWith("SNAPSHOT"))
      throw new IOException("Expected group:artifact:fixed-version");
    return p;
  }

  private File fetch(String id, String ext) throws Exception {
    return fetch(id,ext,ext.equals("pom") ? 524288 : maxFile);
  }

  private File fetch(String id, String ext, int limit) throws Exception {
    String[] p = parts(id);
    String key = id + "@" + ext;
    String expected = pins == null ? "" : pins.optString(key);
    if ((frozen || !expected.isEmpty()) && !expected.matches("[0-9a-f]{64}"))
      throw new IOException("Missing SHA-256 for " + key);
    File existing = new File(cache, expected + "." + ext);
    boolean hit = !expected.isEmpty() && existing.isFile();
    File tmp = hit ? null : File.createTempFile("lib-", ".tmp", cache);
    HttpsURLConnection http = null;
    try {
      if (!hit) {
        if (cache.getUsableSpace()<Math.min(limit,remaining)+128L*MIB)
          throw new IOException("Free storage for library download and 128 MiB reserve");
        if (network<=0) throw new IOException("Dependency network budget exhausted");
        String repo = p[0].startsWith("androidx.") || p[0].startsWith("com.android.") ||
            p[0].startsWith("com.google.android.") ? GOOGLE : CENTRAL;
        String path = p[0].replace('.', '/')+"/"+p[1]+"/"+p[2]+"/"+p[1]+"-"+p[2]+"."+ext;
        http = (HttpsURLConnection)new URL(repo+path).openConnection();
        http.setInstanceFollowRedirects(false);
        http.setConnectTimeout(12000);
        http.setReadTimeout(18000);
        http.setUseCaches(false);
        if (http.getResponseCode()!=200) throw new IOException(key+" HTTP "+http.getResponseCode());
      }
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      long length=hit ? existing.length() : http.getContentLengthLong();
      if (length>limit || length>remaining || (!hit && length>network))
        throw new IOException("Dependency size exceeds budget: "+key);
      try (InputStream in = hit ? new FileInputStream(existing) : http.getInputStream();
          OutputStream out = hit ? null : new FileOutputStream(tmp)) {
        byte[] bytes = new byte[32768];
        int n;
        while ((n=in.read(bytes))!=-1) {
          if ((remaining-=n)<0 || (limit-=n)<0 || (!hit && (network-=n)<0) || Thread.currentThread().isInterrupted())
            throw new IOException("Dependency download budget exceeded");
          if (!hit) out.write(bytes,0,n);
          digest.update(bytes,0,n);
        }
      }
      StringBuilder hex = new StringBuilder();
      for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT,"%02x",b));
      String hash = hex.toString();
      if (!expected.isEmpty() && !hash.equals(expected)) throw new IOException("SHA-256 mismatch: "+key);
      hashes.put(key,hash);
      File result = new File(cache,hash+"."+ext);
      if (!hit) Files.move(tmp.toPath(), result.toPath(), StandardCopyOption.ATOMIC_MOVE);
      else result.setLastModified(System.currentTimeMillis());
      return result;
    } finally {
      if (http!=null) http.disconnect();
      if (tmp!=null) tmp.delete();
    }
  }

  static Element xml(String body) throws Exception {
    if (body.contains("<!DOCTYPE") || body.contains("<!ENTITY")) throw new IOException("Unsafe XML");
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware(true);
    f.setExpandEntityReferences(false);
    javax.xml.parsers.DocumentBuilder b = f.newDocumentBuilder();
    b.setEntityResolver((id,url)->{ throw new IOException("External XML disabled"); });
    return b.parse(new InputSource(new StringReader(body))).getDocumentElement();
  }

  static List<Element> children(Element parent, String tag) {
    List<Element> result = new ArrayList<>();
    if (parent!=null) for (Node n=parent.getFirstChild(); n!=null; n=n.getNextSibling())
      if (n instanceof Element && (tag==null || tag.equals(n.getNodeName()))) result.add((Element)n);
    return result;
  }

  private static Element child(Element parent, String tag) {
    List<Element> nodes = children(parent,tag);
    return nodes.isEmpty() ? null : nodes.get(0);
  }

  private static String field(Element parent, String tag) {
    Element node = child(parent,tag);
    return node==null ? "" : node.getTextContent().trim();
  }

  private static final class Model {
    final Map<String,String> props = new HashMap<>(), managed = new HashMap<>();
    final List<String> edges = new ArrayList<>();
    String type;
    String value(String v) {
      return v.startsWith("${") && v.endsWith("}") ? props.getOrDefault(v.substring(2,v.length()-1),v) : v;
    }
    void dependencies(Element section, boolean management) throws IOException {
      for (Element e : children(child(section,"dependencies"),"dependency")) {
        String scope = field(e,"scope");
        if (scope.matches("test|provided") || field(e,"optional").equals("true")) continue;
        if (!scope.matches("|api|compile|runtime") || child(e,"classifier")!=null ||
            child(e,"exclusions")!=null || !field(e,"type").matches("|jar|aar"))
          throw new IOException("Unsupported dependency rules: "+field(e,"artifactId"));
        String ga = value(field(e,"groupId"))+":"+value(field(e,"artifactId"));
        String v = value(field(e,"version"));
        if (management) managed.put(ga,v);
        else edges.add(ga+":"+(v.isEmpty()?managed.getOrDefault(ga,""):v));
      }
    }
  }

  private Model model(String id) throws Exception {
    if (models.containsKey(id)) return models.get(id);
    if (models.size()+active.size()>=maxModels || active.size()>16 || !active.add(id))
      throw new IOException("Parent cycle or library graph too large");
    String[] p = parts(id);
    Element root = xml(new String(Files.readAllBytes(fetch(id,"pom").toPath()), StandardCharsets.UTF_8));
    if (!root.getTagName().equals("project") || !p[1].equals(field(root,"artifactId")))
      throw new IOException("Wrong POM: "+id);
    for (Element profile : children(child(root,"profiles"),"profile"))
      if (child(profile,"dependencies")!=null)
        throw new IOException("Conditional dependencies require Gradle: "+id);
    Model m = new Model();
    Element parent = child(root,"parent");
    if (parent!=null) {
      Model base = model(field(parent,"groupId")+":"+field(parent,"artifactId")+":"+field(parent,"version"));
      m.props.putAll(base.props);
      m.managed.putAll(base.managed);
      m.edges.addAll(base.edges);
    }
    for (Element e : children(child(root,"properties"),null)) m.props.put(e.getTagName(),e.getTextContent().trim());
    m.props.put("project.groupId",p[0]);
    m.props.put("project.version",p[2]);
    m.type = field(root,"packaging");
    if (m.type.isEmpty()) m.type="jar";
    m.dependencies(child(root,"dependencyManagement"),true);
    m.dependencies(root,false);
    models.put(id,m);
    active.remove(id);
    return m;
  }

  private void visit(String id) throws Exception {
    String[] p = parts(id);
    String prior = selected.put(p[0]+":"+p[1],id);
    if (prior!=null) {
      if (!id.equals(prior)) throw new IOException("Version conflict: "+prior+" / "+id);
      if (!binaries.containsKey(id)) throw new IOException("Dependency cycle: "+id);
      return;
    }
    Model m = model(id);
    if (!m.type.matches("jar|aar")) throw new IOException("Unsupported artifact: "+id);
    for (String dep : m.edges) visit(dep);
    binaries.put(id,fetch(id,m.type));
  }
}
