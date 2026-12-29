package app.vivy.android;

import java.io.*;
import java.util.*;
import java.util.regex.*;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** The same deterministic source plan is consumed by Gradle and the on-device compiler. */
public final class SkillAssembly {
  private static final String ROOT = "application/skills/";
  private static final String ANDROID = "http://schemas.android.com/apk/res/android";
  private static final String ID = "[a-z][a-z0-9_]{0,30}";
  private static final String PACKAGE = ROOT + "(?:" + ID + "/skills/){0,7}(" + ID + ")/";
  private static final Pattern MANIFEST = Pattern.compile(PACKAGE + "skill[.]json");
  private static final Pattern NATIVE = Pattern.compile(PACKAGE +
      "native/([A-Za-z_][A-Za-z0-9_]{0,63}[.](?:kt|java)|AndroidManifest[.]xml)");
  private static final Pattern ASSET = Pattern.compile(PACKAGE +
      "(?!skills/)(?:[a-zA-Z0-9_-]{1,48}[.](svg|png)|(?:[a-zA-Z0-9_-]{1,48}/){0,3}[a-zA-Z0-9_-]{1,48}[.](json|js)|AGENTS[.]md|[.]skill/skills[.]json)");

  private static final Pattern NATIVE_DIR = Pattern.compile(PACKAGE+"native/.*");
  private static final Pattern FOLDER = Pattern.compile(PACKAGE+
      "(?:skills/|native/|(?!(?:skills|native)/)(?:[a-zA-Z0-9_-]{1,48}/){0,3})");
  public static boolean skillFolder(String path) { return FOLDER.matcher(path+"/").matches(); }
  public static boolean skillFile(String path) { return nativePath(path) || assetPath(path); }

  public static boolean assetPath(String path) { return ASSET.matcher(path).matches(); }

  public static boolean owns(String dir, String path) {
    return path.startsWith(dir) && !path.startsWith(dir + "skills/");
  }

  /** Map a snapshot once. A directory name is a candidate identity until its manifest agrees. */
  public static Map<String,String> roots(Iterator<String> paths) {
    Map<String,String> result=new TreeMap<>();
    while(paths.hasNext()){
      String path=paths.next(), id=appId(path);
      if(id==null)continue;
      String dir=path.substring(0,path.length()-"skill.json".length());
      if(result.put(id,dir)!=null)throw new IllegalArgumentException("Duplicate Skill id: "+id);
    }
    return result;
  }

  /** A non-existent ID has no root. Callers creating a package choose the destination explicitly. */
  public static String path(Iterator<String> paths,String id) {
    String dir=roots(paths).get(id);
    return dir==null ? null : dir+"skill.json";
  }

  public final Map<String,String> sources;
  public final String manifest;

  public static boolean nativePath(String path) { return NATIVE.matcher(path).matches(); }

  public static String appId(String path) {
    Matcher m = MANIFEST.matcher(path);
    return m.matches() ? m.group(1) : null;
  }

  public static void checkMembers(Map<String,List<String>> graph) throws IOException {
    Set<String> done=new HashSet<>(), visiting=new HashSet<>();
    for(String id:graph.keySet())visit(graph,id,done,visiting);
  }
  private static void visit(Map<String,List<String>> graph,String id,Set<String> done,Set<String> visiting) throws IOException {
    if(done.contains(id))return;
    if(!graph.containsKey(id))throw new IOException("Missing Skill member: "+id);
    if(!visiting.add(id))throw new IOException("Skill composition cycle: "+id);
    Set<String> names=new HashSet<>();
    for(String child:graph.get(id)){
      if(!names.add(child))throw new IOException("Duplicate member in "+id+": "+child);
      visit(graph,child,done,visiting);
    }
    visiting.remove(id);
    done.add(id);
  }

  public SkillAssembly(Map<String,String> files, Map<String,String> entries) throws Exception {
    Map<String,String> roots=roots(files.keySet().iterator());
    Map<String,String> compiled = new TreeMap<>();
    StringBuilder modules = new StringBuilder();
    StringBuilder components = new StringBuilder();
    Set<String> registered = new HashSet<>(), classes = new HashSet<>();
    for (String path : new TreeSet<>(files.keySet())) {
      if (!path.startsWith(ROOT) || !NATIVE_DIR.matcher(path).matches()) continue;
      Matcher match = NATIVE.matcher(path);
      if (!match.matches() || !entries.containsKey(match.group(1))
          || !path.equals(roots.get(match.group(1))+"native/"+match.group(2)))
        throw new IOException("Unowned native source " + path);
      String filename = match.group(2);
      if (!filename.endsWith(".xml"))
        compiled.put("modules/" + match.group(1) + "/" + filename, files.get(path));
    }
    for (String id : new TreeSet<>(entries.keySet())) {
      String entry = entries.get(id);
      String base = roots.get(id) + "native/";
      if (!id.matches("[a-z][a-z0-9_]{0,30}") || !entry.matches("[a-zA-Z_][a-zA-Z0-9_]{0,63}")
          || !roots.containsKey(id)
          || !(files.containsKey(base + entry + ".kt") || files.containsKey(base + entry + ".java"))
          || !classes.add(entry))
        throw new IOException("Missing or duplicate native entry for skill " + id);
      modules.append("    register(\"").append(id).append("\", ").append(entry).append("())\n");
      String fragment = files.get(base + "AndroidManifest.xml");
      if (fragment != null) addComponents(fragment, components, registered);
    }
    compiled.put("InstalledModules.kt", "package app.vivy.android\n\n" +
        "internal fun installModules(register: (String, SkillModule) -> Unit) {\n" + modules + "}\n");
    sources = Collections.unmodifiableMap(compiled);
    String host = files.get("android/app/AndroidManifest.xml");
    int offset = host == null ? -1 : host.lastIndexOf("</application>");
    if (offset < 0) throw new IOException("Host application manifest missing");
    manifest = host.substring(0,offset) + components + host.substring(offset);
  }

  private static void addComponents(String fragment, StringBuilder out, Set<String> seen) throws Exception {
    if (fragment.contains("<!")) throw new IOException("Skill manifest declarations are not supported");
    SAXParserFactory factory = SAXParserFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.newSAXParser().parse(new InputSource(new StringReader(fragment)), new DefaultHandler() {
      int depth, applications;
      public void startElement(String uri, String name, String qname, Attributes a) throws SAXException {
        depth++;
        if (!uri.isEmpty()) throw new SAXException("Invalid component namespace");
        if (depth==1 && name.equals("manifest") && a.getLength()==0) return;
        if (depth==2 && name.equals("application") && a.getLength()==0 && ++applications==1) return;
        boolean service = name.equals("service");
        if (depth!=3 || !(service || name.equals("activity")) || !"false".equals(a.getValue(ANDROID, "exported")))
          throw new SAXException("Only private skill activities and services may be declared");
        String type = a.getValue(ANDROID,"name");
        if (type==null || !type.matches("[.][a-zA-Z_][a-zA-Z0-9_]{0,63}") || !seen.add(type))
          throw new SAXException("Invalid or duplicate skill component");
        out.append("\n        <").append(name);
        for (int i=0; i<a.getLength(); i++) {
          String key = a.getLocalName(i), value = a.getValue(i);
          if (!ANDROID.equals(a.getURI(i)) || !key.matches(service ? "name|exported|process" : "name|exported|process|configChanges|windowSoftInputMode|theme")
              || !value.matches("[a-zA-Z0-9_@.:/|]+")
              || (key.equals("process") && !value.matches(":[a-z][a-z0-9_]{0,31}")))
            throw new SAXException("Unsupported skill component attribute " + key);
          out.append(" android:").append(key).append("=\"").append(value).append("\"");
        }
        out.append(" />\n");
      }
      public void endElement(String uri, String name, String qname) { depth--; }
    });
  }
}
