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

  public static void verifyHost(String host, String target, String label) {
    String main = AppIdentity.VIVY, companion = AppIdentity.WAW;
    require(!main.equals(companion) && AppIdentity.member(host), "Unknown application " + host);
    require(companion.equals(AppIdentity.targetOf(main)) && main.equals(AppIdentity.targetOf(companion)),
        "Both installed apps must build one another");
    require("Vivy".equals(AppIdentity.nameOf(main)) && "WAW".equals(AppIdentity.nameOf(companion)),
        "Unexpected launcher labels");
    require(target.equals(AppIdentity.targetOf(host)) && label.equals(AppIdentity.nameOf(target)),
        "Delivery disagrees with the installed application identity");
  }

  public static void verifyRelease(String applicationId, String manifest) throws Exception {
    require(AppIdentity.VIVY.equals(applicationId), "Only Vivy can be the distribution entry point");
    verifyHost(applicationId, AppIdentity.WAW, "WAW");
    verifyHost(AppIdentity.WAW, applicationId, "Vivy");
    require(!manifest.toUpperCase(Locale.ROOT).contains("<!DOCTYPE"), "Manifest DTD is unsupported");
    Manifest policy = new Manifest();
    SAXParserFactory factory = SAXParserFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.newSAXParser().parse(new InputSource(new StringReader(manifest)), policy);
    require(policy.seen.contains(AppIdentity.VIVY) && policy.seen.contains(AppIdentity.WAW),
        "Make both build targets visible in manifest queries");
    require(policy.compiler, "Missing private on-device compiler process");
  }

  private static final class Manifest extends DefaultHandler {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    final Set<String> seen = new HashSet<>();
    boolean compiler;

    @Override public void startElement(String uri, String tag, String name, Attributes attrs) {
      String id = attrs.getValue(ANDROID, "name");
      if ("package".equals(tag) && id != null &&
          (id.equals(AppIdentity.NAMESPACE) || id.startsWith(AppIdentity.NAMESPACE + "."))) {
        require(AppIdentity.member(id), "Unexpected self-build target " + id);
        seen.add(id);
      }
      if ("activity".equals(tag) && ".CompileActivity".equals(id))
        compiler = "false".equals(attrs.getValue(ANDROID, "exported"))
            && ":compiler".equals(attrs.getValue(ANDROID, "process"))
            && !"false".equals(attrs.getValue(ANDROID, "enabled"));
    }
  }

  public static void verifyPayload(ZipFile apk) throws IOException {
    for (String path : Arrays.asList("assets/source.json", "assets/kit.xz", "assets/kit.id",
        "assets/compiler.bin", "assets/apksig.jar", "assets/xz.jar",
        "lib/arm64-v8a/libaapt2.so", "lib/arm64-v8a/libjrun.so", "assets/vivy-open-test.p12")) {
      ZipEntry file = apk.getEntry(path);
      if (file == null || file.getSize() <= 0) throw new IOException("Incomplete compiler payload " + path);
    }
  }
}
