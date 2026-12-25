package app.vivy.android;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;

final class SpaceFiles {
  private SpaceFiles() {}

  static void add(Context c, SpaceHistory h, Uri uri) throws Exception {
    String name = "File";
    try (Cursor row =
        c.getContentResolver()
            .query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (row != null && row.moveToFirst() && !row.isNull(0)) name = row.getString(0);
    }
    name = name.trim().replaceAll("[\\p{Cntrl}/\\\\]", "_");
    if (name.isEmpty() || name.length() > 150) throw new IOException();
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (InputStream in = c.getContentResolver().openInputStream(uri)) {
      byte[] buf = new byte[32768];
      for (int n; (n = in.read(buf)) != -1; ) {
        if (n + bytes.size() > 1048576) throw new IOException();
        bytes.write(buf, 0, n);
      }
    }
    h.save(
        "file/" + UUID.randomUUID(),
        name,
        new JSONObject().put("bytes", Base64.getEncoder().encodeToString(bytes.toByteArray())),
        "",
        "");
  }

  static void write(Context c, SpaceHistory h, SpaceHistory.Entry entry, Uri uri) throws Exception {
    JSONObject data = h.data(entry);
    try (OutputStream raw = c.getContentResolver().openOutputStream(uri, "wt")) {
      if (entry.item.startsWith("file/")) {
        raw.write(Base64.getDecoder().decode(data.getString("bytes")));
        return;
      }
      try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(raw))) {
        for (String key : (Iterable<String>) data::keys) {
          if (!ProjectFiles.safe(key)) throw new IOException();
          zip.putNextEntry(new ZipEntry(key));
          String body = data.getString(key);
          zip.write(
              key.matches(".*[.](png|webp|jpg)") && body.startsWith("base64:")
                  ? Base64.getDecoder().decode(body.substring(7))
                  : body.getBytes(StandardCharsets.UTF_8));
          zip.closeEntry();
        }
      }
    }
  }
}
