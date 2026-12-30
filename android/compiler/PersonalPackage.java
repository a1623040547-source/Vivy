package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.*;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

public final class PersonalPackage {
  // Bound streaming output separately from source and Maven download budgets.
  static final int MAX_APK_BYTES = 192 * 1024 * 1024;
  private static final String NS = "http://schemas.android.com/apk/res/android";

  private PersonalPackage() {}

  private static void attr(Element node, String key, String value) {
    node.setAttributeNS(NS, "android:" + key, value);
  }

  private static Element child(Element parent, String tag, String name) throws IOException {
    Element found = null;
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (!(n instanceof Element) || !tag.equals(n.getNodeName())) continue;
      Element e = (Element) n;
      if (name != null && !name.equals(e.getAttributeNS(NS, "name"))) continue;
      if (found != null) throw new IOException("Duplicate manifest element " + tag);
      found = e;
    }
    if (found == null) {
      found = parent.getOwnerDocument().createElement(tag);
      if (name != null) attr(found, "name", name);
      parent.appendChild(found);
    }
    return found;
  }

  private static void qualify(Element e, String key, String namespace) {
    String value = e.getAttributeNS(NS, key);
    if (value.startsWith(".")) attr(e, key, namespace + value);
    else if (!value.isEmpty() && value.indexOf('.') < 0) attr(e, key, namespace + "." + value);
  }

  private static void startup(Element app, String ID) throws IOException {
    if (!app.hasAttributeNS(NS, "appComponentFactory"))
      attr(app, "appComponentFactory", "androidx.core.app.CoreComponentFactory");
    Element provider = child(app, "provider", "androidx.startup.InitializationProvider");
    attr(provider, "authorities", ID + ".androidx-startup");
    attr(provider, "exported", "false");
    for (String type :
        new String[] {
          "androidx.emoji2.text.EmojiCompatInitializer",
          "androidx.lifecycle.ProcessLifecycleInitializer",
          "androidx.profileinstaller.ProfileInstallerInitializer"
        }) attr(child(provider, "meta-data", type), "value", "androidx.startup");
  }

  public static void manifest(File original, File result, long version, String ID)
      throws Exception {
    manifest(original,result,version,ID,null);
  }

  static void manifest(File original, File result, long version, String ID, AndroidLibraries libraries)
      throws Exception {
    if (version < 1 || version > 2100000000L) throw new IOException("Invalid Android version code");
    boolean update = AppIdentity.VIVY.equals(ID);
    String namespace = update ? AppIdentity.NAMESPACE : ID;
    if (!update && !ProjectBuild.validId(ID)) throw new IOException("Invalid project package");
    String text = new String(Files.readAllBytes(original.toPath()), StandardCharsets.UTF_8);
    if (text.startsWith("\uFEFF")) text = text.substring(1);
    if (text.contains("<!DOCTYPE") || text.contains("<!ENTITY"))
      throw new IOException("Manifest must not declare entities or a document type");
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.setExpandEntityReferences(false);
    DocumentBuilder builder = factory.newDocumentBuilder();
    builder.setEntityResolver(
        (id, url) -> {
          throw new SAXException("External entities are disabled");
        });
    Document document =
        builder.parse(new InputSource(new StringReader(text.replace("${applicationId}", ID))));
    Element root = document.getDocumentElement();
    if (!root.getTagName().equals("manifest") || root.getNamespaceURI() != null)
      throw new IOException("AndroidManifest.xml must contain a manifest root");
    root.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:android", NS);
    if (root.hasAttribute("package") && !ID.equals(root.getAttribute("package")))
      throw new IOException("Manifest package must match " + ID);
    root.setAttribute("package", ID);
    root.removeAttributeNS(NS, "versionCodeMajor");
    attr(root, "versionCode", Long.toString(version));
    if (update || !root.hasAttributeNS(NS, "versionName")) attr(root, "versionName", "1.0.0");
    Element sdk = child(root, "uses-sdk", null);
    attr(sdk, "minSdkVersion", "28");
    attr(sdk, "targetSdkVersion", "36");
    root.removeChild(sdk);
    root.insertBefore(sdk, root.getFirstChild());
    if (root.getElementsByTagName("application").getLength() != 1)
      throw new IOException("Expected one application in AndroidManifest.xml");
    Element app = child(root, "application", null);
    root.removeChild(app);
    root.appendChild(app);
    attr(app, "extractNativeLibs", "true");
    for (String key :
        new String[] {
          "name", "appComponentFactory", "backupAgent", "manageSpaceActivity", "zygotePreloadName"
        }) qualify(app, key, namespace);
    for (String tag :
        new String[] {
          "activity", "activity-alias", "provider", "receiver", "service", "instrumentation"
        }) {
      NodeList nodes = (tag.equals("instrumentation") ? root : app).getElementsByTagName(tag);
      for (int i = 0; i < nodes.getLength(); i++) {
        Element component = (Element) nodes.item(i);
        qualify(component, "name", namespace);
        qualify(component, "parentActivityName", namespace);
        qualify(component, "targetActivity", namespace);
      }
    }
    if (libraries != null) libraries.merge(root,app);
    if (update) startup(app, ID);
    Transformer writer = TransformerFactory.newInstance().newTransformer();
    writer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
    try (FileOutputStream out = new FileOutputStream(result)) {
      writer.transform(new DOMSource(root), new StreamResult(out));
    }
  }

  private static String dexName(int index) {
    return index == 1 ? "classes.dex" : "classes" + index + ".dex";
  }

  private static final class Archive implements Closeable {
    private final ZipOutputStream zip;
    private final Set<String> names = new HashSet<>();
    private final byte[] buffer = new byte[65536];
    private int dex;

    Archive(File target) throws IOException {
      zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(target), 65536));
      zip.setLevel(6);
    }

    private void add(String name, InputStream in, ZipEntry stored) throws IOException {
      if (name.startsWith("/")
          || name.contains("\\")
          || name.contains("//")
          || name.indexOf('\0') >= 0
          || ("/" + name + "/").contains("/../")
          || ("/" + name + "/").contains("/./")
          || !names.add(name)) throw new IOException("Invalid or duplicate APK entry " + name);
      ZipEntry item = new ZipEntry(name);
      item.setTime(946684800000L);
      if (stored != null) {
        item.setMethod(ZipEntry.STORED);
        item.setSize(stored.getSize());
        item.setCompressedSize(stored.getSize());
        item.setCrc(stored.getCrc());
      }
      zip.putNextEntry(item);
      int n;
      while ((n = in.read(buffer)) != -1) zip.write(buffer, 0, n);
      zip.closeEntry();
    }

    void resources(File file, boolean linked) throws IOException {
      try (ZipFile source = new ZipFile(file)) {
        if (linked) {
          ZipEntry table = source.getEntry("resources.arsc");
          if (table == null || source.getEntry("AndroidManifest.xml") == null)
            throw new IOException("Missing linked resource table or manifest");
          // The first local header is 30 bytes plus the 14-byte name.
          try (InputStream in = source.getInputStream(table)) {
            add(table.getName(), in, table);
          }
        }
        boolean tableSeen = false;
        Enumeration<? extends ZipEntry> items = source.entries();
        while (items.hasMoreElements()) {
          ZipEntry entry = items.nextElement();
          if (entry.isDirectory()) continue;
          String name = entry.getName();
          if (linked && name.equals("resources.arsc") && !tableSeen) {
            tableSeen = true;
            continue;
          }
          if (name.matches("classes[0-9]*[.]dex")
              || name.matches("(?i)META-INF/([^/]+[.](SF|RSA|DSA|EC)|MANIFEST[.]MF)"))
            throw new IOException("Unexpected code or signature in resource archive: " + name);
          try (InputStream in = source.getInputStream(entry)) {
            add(name, in, null);
          }
        }
      }
    }

    void dexFiles(File directory) throws IOException {
      String[] files = directory.list((dir, name) -> name.matches("classes[0-9]*[.]dex"));
      if (files == null || files.length == 0)
        throw new IOException("No DEX files in " + directory.getName());
      for (int i = 1; i <= files.length; i++) {
        File file = new File(directory, dexName(i));
        if (!file.isFile() || file.length() == 0)
          throw new IOException("Missing " + file.getName());
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
          add(dexName(++dex), in, null);
        }
      }
    }

    public void close() throws IOException {
      zip.close();
    }
  }

  public static void pack(File host, File linked, File appDexDir, File kit, File output)
      throws Exception {
    pack(host,linked,appDexDir,kit,output,Collections.emptyMap());
  }

  static void pack(File host, File linked, File appDexDir, File kit, File output,
      Map<String,File> nativeFiles) throws Exception {
    File pending = File.createTempFile("pack-", ".apk", output.getAbsoluteFile().getParentFile());
    try {
      try (Archive archive = new Archive(pending)) {
        archive.resources(linked, true);
        archive.dexFiles(appDexDir);
        archive.dexFiles(new File(kit, "runtime"));
        archive.resources(new File(kit, "resources.jar"), false);
        for (Map.Entry<String,File> lib : nativeFiles.entrySet()) {
          try (InputStream in=Files.newInputStream(lib.getValue().toPath())) {
            archive.add(lib.getKey(),in,null);
          }
        }
        if (host != null)
          try (ZipFile parent = new ZipFile(host)) {
            ZipEntry pins = parent.getEntry("assets/components.properties");
            if (pins != null) {
              try (InputStream in = parent.getInputStream(pins)) {
                archive.add(pins.getName(), in, null);
              }
            }
            for (String path :
                new String[] {
                  "lib/arm64-v8a/libvivycore.so",
                  "lib/arm64-v8a/libgit.so",
                  "assets/GIT-COPYING.txt",
                  "assets/CODEX-NOTICES.txt",
                  "assets/kit.xz",
                  "assets/kit.id",
                  "assets/public-dev.p12",
                  "assets/COMPONENTS.txt",
                  "assets/NOTICE-AAPT2.txt",
                  "assets/apksig.jar",
                  "assets/xz.jar",
                  "assets/compiler.bin",
                  "lib/arm64-v8a/libjrun.so",
                  "lib/arm64-v8a/libaapt2.so"
                }) {
              if (pins != null && ProductContract.external(path)) continue;
              ZipEntry e = parent.getEntry(path);
              if (e == null) throw new IOException("Missing compiler input " + path);
              try (InputStream in = parent.getInputStream(e)) {
                archive.add(path, in, path.endsWith(".xz") ? e : null);
              }
            }
            try (InputStream in = parent.getInputStream(parent.getEntry("assets/compiler.bin"))) {
              archive.add(dexName(++archive.dex), in, null);
            }
          }
      }
      Files.move(
          pending.toPath(),
          output.toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(pending.toPath());
    }
  }
}
