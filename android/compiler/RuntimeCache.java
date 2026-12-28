package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

/** Local cache health, not an authenticity check. The packaged kit is verified by Engine. */
final class RuntimeCache {
  private RuntimeCache() {}
  static final String MODULES = "jre/lib/modules";
  static final String JVM = "jre/lib/server/libjvm.so";

  // A ready marker from an older build carried no information about its files.
  // Check the two bootstrap binaries without scanning tens of MiB on each preview.
  static byte[] stamp(File kit) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    DataOutputStream out = new DataOutputStream(bytes);
    out.writeInt(1);
    byte[] block = new byte[4096];
    for (String path : new String[]{MODULES, JVM}) {
      File file = new File(kit, path);
      if (!new File(kit.getCanonicalFile(),path).equals(file.getCanonicalFile())) throw new IOException("Unexpected runtime path");
      try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
        long size = f.length();
        out.writeLong(size);
        out.writeLong(file.lastModified());
        CRC32 crc = new CRC32();
        f.readFully(block);
        crc.update(block);
        f.seek(size - block.length);
        f.readFully(block);
        crc.update(block);
        out.writeLong(crc.getValue());
      }
    }
    return bytes.toByteArray();
  }

  static boolean current(File kit) {
    File ready = new File(kit, "ready");
    try {
      byte[] actual = stamp(kit);
      return ready.length() == actual.length && java.util.Arrays.equals(actual, Files.readAllBytes(ready.toPath()));
    } catch (IOException unavailable) {
      return false;
    }
  }

  static boolean matches(File file, ZipEntry entry) throws IOException {
    if (!file.isFile() || file.length()!=entry.getSize() || entry.getCrc()<0) return false;
    CRC32 crc = new CRC32();
    try (InputStream in = new FileInputStream(file)) {
      byte[] buffer = new byte[65536];
      for (int n; (n=in.read(buffer))!=-1;) crc.update(buffer,0,n);
    }
    return crc.getValue()==entry.getCrc();
  }
}
