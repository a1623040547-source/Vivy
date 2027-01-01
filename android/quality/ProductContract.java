package app.vivy.android;

import java.io.IOException;
import java.io.StringReader;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

public final class ProductContract {
  private ProductContract() {}

  private static void require(boolean valid, String message) {
    if (!valid) throw new IllegalArgumentException(message);
  }

  public static void verifyHost(String host) {
    require(AppIdentity.VIVY.equals(host), "Unexpected Vivy application ID " + host);
  }

  public static void verifyRelease(String applicationId, String manifest) throws Exception {
    verifyHost(applicationId);
    require(!manifest.toUpperCase(Locale.ROOT).contains("<!DOCTYPE"), "Manifest DTD is unsupported");
    Manifest policy = new Manifest();
    SAXParserFactory factory = SAXParserFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.newSAXParser().parse(new InputSource(new StringReader(manifest)), policy);
    require(policy.compiler, "Missing private on-device compiler process");
  }

  private static final class Manifest extends DefaultHandler {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    boolean compiler;

    @Override public void startElement(String uri, String tag, String name, Attributes attrs) {
      String id = attrs.getValue(ANDROID, "name");
      if ("manifest".equals(tag) && attrs.getValue("package") != null)
        verifyHost(attrs.getValue("package"));
      if ("package".equals(tag) && id != null)
        require(!id.equals(AppIdentity.NAMESPACE) && !id.startsWith(AppIdentity.NAMESPACE + "."),
            "Vivy does not require package discovery for updates");
      if ("service".equals(tag) && ".CompileService".equals(id))
        compiler = "false".equals(attrs.getValue(ANDROID, "exported"))
            && ":compiler".equals(attrs.getValue(ANDROID, "process"))
            && !"false".equals(attrs.getValue(ANDROID, "enabled"));
    }
  }

  private static final String PINS = "assets/components.properties";
  private static final List<String> EXTERNAL = Arrays.asList(
      "lib/arm64-v8a/libvivycore.so", "assets/kit.xz", "assets/kit.id",
      "lib/arm64-v8a/libaapt2.so", "lib/arm64-v8a/libjrun.so");

  static boolean external(String path) { return EXTERNAL.contains(path); }

  private static byte[] pins(ZipFile apk) throws IOException {
    ZipEntry e = apk.getEntry(PINS);
    if (e == null) return null;
    if (e.getSize() < 1 || e.getSize() > 16384) throw new IOException("Invalid component manifest");
    byte[] bytes = new byte[(int)e.getSize()];
    try (java.io.DataInputStream in = new java.io.DataInputStream(apk.getInputStream(e))) {
      in.readFully(bytes);
      if (in.read() != -1) throw new IOException("Invalid component manifest length");
    }
    return bytes;
  }

  public static void verifyPayload(ZipFile apk) throws IOException { verifyPayload(apk, null); }

  static void verifyPayload(ZipFile apk, ZipFile installed) throws IOException {
    byte[] expected = installed == null ? null : pins(installed);
    if (expected != null && new java.io.File(apk.getName()).length() > 30000000L) throw new IOException("Light host exceeds 30 MB");
    if (!Arrays.equals(expected, pins(apk))) throw new IOException("Changed component manifest");
    Set<String> unique = new HashSet<>();
    int stores = 0;
    for (Enumeration<? extends ZipEntry> entries = apk.entries(); entries.hasMoreElements();) {
      String name = entries.nextElement().getName();
      if (!unique.add(name)) throw new IOException("Duplicate package entry");
      if (name.equals("assets/public-dev.p12")) stores++;
      else if (name.toLowerCase(Locale.ROOT).matches(".*[.](p12|pk8|keystore|jks|pem|key)$"))
        throw new IOException("Signing credentials in update");
    }
    if (stores != 1) throw new IOException("Expected exactly one public development identity");
    for (String path : Arrays.asList("assets/public-dev.p12", "lib/arm64-v8a/libvivycore.so", "assets/CODEX-NOTICES.txt", "lib/arm64-v8a/libgit.so", "assets/GIT-COPYING.txt", "assets/source.json", "assets/kit.xz", "assets/kit.id",
        "assets/compiler.bin", "assets/apksig.jar", "assets/xz.jar",
        "lib/arm64-v8a/libaapt2.so", "lib/arm64-v8a/libjrun.so")) {
      ZipEntry file = apk.getEntry(path);
      if (expected != null && external(path)) {
        if (file != null) throw new IOException("Unexpected embedded component " + path);
        continue;
      }
      if (file == null || file.getSize() <= 0) throw new IOException("Incomplete compiler payload " + path);
    }
  }
}
