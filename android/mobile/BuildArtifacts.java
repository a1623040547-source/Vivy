package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Locale;

/** Private, immutable outputs. Rebuilding the same version never replaces different bytes. */
final class BuildArtifacts {
  private BuildArtifacts() {}

  static File file(File root, String id, long version, String digest) throws IOException {
    if (!id.matches("[a-zA-Z0-9_]+(?:[.][a-zA-Z0-9_]+)*") || version <= 0
        || !digest.matches("[0-9a-f]{64}")) throw new IOException("Invalid build reference");
    return new File(new File(new File(root, "artifacts"), id), version + "-" + digest + ".apk");
  }

  // The installer borrows managed exports. Only the compiler's temporary
  // candidate belongs to the attempt and can be removed on cancel or submit.
  static void releaseCandidate(File cache, File candidate) {
    if (candidate.toPath().normalize().startsWith(cache.toPath()))
      candidate.delete();
  }

  static String digest(File file) throws Exception {
    MessageDigest hash = MessageDigest.getInstance("SHA-256");
    try (InputStream in = new FileInputStream(file)) {
      byte[] buffer = new byte[65536];
      for (int n; (n = in.read(buffer)) != -1;) hash.update(buffer, 0, n);
    }
    StringBuilder hex = new StringBuilder();
    for (byte b : hash.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
    return hex.toString();
  }

  static File publish(File root, String id, long version, String digest, File input) throws Exception {
    File output = file(root, id, version, digest);
    if (input.length() <= 0) throw new IOException("Empty APK");
    if (output.isFile() && digest.equals(digest(output))) return output;
    Files.createDirectories(output.getParentFile().toPath());
    Path staging = Files.createTempFile(output.getParentFile().toPath(), ".apk-", ".tmp");
    try {
      try (FileOutputStream stream = new FileOutputStream(staging.toFile())) {
        if (Files.copy(input.toPath(), stream) != input.length()) throw new IOException("Incomplete APK");
        stream.getFD().sync();
      }
      if (!digest.equals(digest(staging.toFile()))) throw new IOException("APK digest mismatch");
      Files.move(staging, output.toPath(), StandardCopyOption.ATOMIC_MOVE);
      return output;
    } finally {
      Files.deleteIfExists(staging);
    }
  }
}
