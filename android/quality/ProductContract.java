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
      if ("activity".equals(tag) && ".CompileActivity".equals(id))
        compiler = "false".equals(attrs.getValue(ANDROID, "exported"))
            && ":compiler".equals(attrs.getValue(ANDROID, "process"))
            && !"false".equals(attrs.getValue(ANDROID, "enabled"));
    }
  }

  public static void verifyPayload(ZipFile apk) throws IOException {
    int stores = 0;
    for (Enumeration<? extends ZipEntry> entries = apk.entries(); entries.hasMoreElements();) {
      String name = entries.nextElement().getName();
      if (name.equals("assets/public-dev.p12")) stores++;
      else if (name.toLowerCase(Locale.ROOT).matches(".*[.](p12|pk8|keystore|jks|pem|key)$"))
        throw new IOException("Signing credentials in update");
    }
    if (stores != 1) throw new IOException("Expected exactly one public development identity");
    for (String path : Arrays.asList("assets/public-dev.p12", "lib/arm64-v8a/libvivycore.so", "assets/CODEX-NOTICES.txt", "lib/arm64-v8a/libgit.so", "assets/GIT-COPYING.txt", "assets/source.json", "assets/kit.xz", "assets/kit.id",
        "assets/compiler.bin", "assets/apksig.jar", "assets/xz.jar",
        "lib/arm64-v8a/libaapt2.so", "lib/arm64-v8a/libjrun.so")) {
      ZipEntry file = apk.getEntry(path);
      if (file == null || file.getSize() <= 0) throw new IOException("Incomplete compiler payload " + path);
    }
  }
}
