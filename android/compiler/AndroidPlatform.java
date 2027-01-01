package app.vivy.android;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** The platform belongs to the device user. Never put it in a distributable kit. */
final class AndroidPlatform {
  static final String ID = "platform-36_r02";
  private static final String ROOT = "https://dl.google.com/android/repository/";
  private static final String TERMS = "1f8729233617b193fd619213792ae16a41b95d2bbbf525dfe66998252ba68b16";
  private static final String ZIP = "37607369a28c5b640b3a7998868d45898ebcb777565a0e85f9acf36f29631d2e";
  private static final String JAR = "d9eb9da824d9e247a352f570f01e1169e725b2954bca9e283a71786c59b59f9a";
  private static final int SIZE = 27768026;
  private final Path dir;

  AndroidPlatform(File store) { dir = store.toPath().resolve("sdk").resolve(ID); }

  private static InputStream google(String name) throws IOException {
    HttpURLConnection c = (HttpURLConnection)new URL(ROOT + name).openConnection();
    c.setConnectTimeout(15000);
    c.setReadTimeout(30000);
    c.setInstanceFollowRedirects(false);
    c.setRequestProperty("Accept-Encoding", "identity");
    if (c.getResponseCode() != 200) {
      c.disconnect();
      throw new IOException("Android SDK source unavailable");
    }
    return c.getInputStream();
  }

  private static String copy(InputStream in, OutputStream out, int limit) throws IOException {
    MessageDigest d;
    try { d = MessageDigest.getInstance("SHA-256"); }
    catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    byte[] buf = new byte[65536];
    for (int n; (n = in.read(buf)) != -1;) {
      if ((limit -= n) < 0) throw new IOException("Unexpected platform size");
      d.update(buf, 0, n);
      if (out != null) out.write(buf, 0, n);
    }
    StringBuilder s = new StringBuilder();
    for (byte b : d.digest()) s.append(String.format(Locale.ROOT, "%02x", b));
    return s.toString();
  }

  static String terms() throws IOException {
    try (InputStream in = google("repository2-3.xml")) { return terms(in); }
  }

  static String terms(InputStream in) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    copy(in, bytes, 4194304);
    String xml = bytes.toString("UTF-8").replace("\r\n", "\n");
    String tag = "<license id=\"android-sdk-license\" type=\"text\">";
    int start = xml.indexOf(tag), end = xml.indexOf("</license>", start);
    if (start < 0 || end < start + tag.length()) throw new IOException("Missing SDK terms");
    String text = xml.substring(start + tag.length(), end);
    if (!TERMS.equals(copy(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), null, 65536)))
      throw new IOException("Android SDK terms changed");
    return text;
  }

  File cached() throws IOException {
    Path jar = dir.resolve("android.jar");
    if (!Files.isRegularFile(jar, LinkOption.NOFOLLOW_LINKS) || Files.size(jar) != SIZE) return null;
    try (InputStream in = Files.newInputStream(jar)) {
      return JAR.equals(copy(in, null, SIZE)) ? jar.toFile() : null;
    }
  }

  interface Source { InputStream fetch() throws IOException; }

  File prepare(boolean accepted) throws IOException {
    return prepare(accepted, () -> google(ID + ".zip"));
  }

  File prepare(boolean accepted, Source source) throws IOException {
    if (!accepted) throw new IOException("SDK agreement required");
    synchronized (AndroidPlatform.class) {
      Files.createDirectories(dir);
      try (RandomAccessFile lock = new RandomAccessFile(dir.resolve("platform.lock").toFile(), "rw");
           java.nio.channels.FileLock held = lock.getChannel().lock()) {
        File ready = cached();
        if (ready != null) return ready;
        Path archive = dir.resolve("platform.part"), part = dir.resolve("jar.part");
        try {
          try (InputStream in = source.fetch(); OutputStream out = Files.newOutputStream(archive)) {
            if (!ZIP.equals(copy(in, out, 65878410))) throw new IOException("Invalid SDK archive");
          }
          try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry entry = zip.getEntry("android-36/android.jar");
            if (entry == null || entry.getSize() != SIZE) throw new IOException("Invalid platform");
            try (InputStream in = zip.getInputStream(entry); FileOutputStream out = new FileOutputStream(part.toFile())) {
              if (!JAR.equals(copy(in, out, SIZE))) throw new IOException("Invalid Android API");
              out.getFD().sync();
            }
          }
          return Files.move(part, dir.resolve("android.jar"), StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING).toFile();
        } finally {
          Files.deleteIfExists(part);
          Files.deleteIfExists(archive);
        }
      }
    }
  }
}
