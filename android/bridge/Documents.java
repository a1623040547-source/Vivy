package app.vivy.android;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.json.*;

// Android grants access to exactly the URI chosen by the user for this operation.
// Nothing is persisted here, including the URI itself.
final class Documents {
  private final Main a;
  private int generation;
  private int requestCode;
  private String output;

  Documents(Main a) {
    this.a = a;
  }

  void request(JSONObject q) throws Exception {
    boolean save = "save".equals(q.getString("action"));
    if (!save && !"open".equals(q.getString("action"))) throw new IOException();
    String text = save ? q.getString("text") : null;
    if (save && text.getBytes(StandardCharsets.UTF_8).length > 96000) throw new IOException();
    String name = q.optString("name", "Vivy.txt").replaceAll("[^A-Za-z0-9_. -]", "_");
    if (name.length() > 80 || name.isEmpty()) name = "Vivy.txt";
    Intent intent =
        new Intent(save ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(save ? "text/plain" : "*/*");
    if (save) intent.putExtra(Intent.EXTRA_TITLE, name);
    int g = a.generation;
    a.busy = true;
    a.frame.post(
        () -> {
          if (!current(g)) return;
          a.access.review(
              save ? "Save a text file?" : "Open a text file?",
              save
                  ? "Choose where to save "
                      + text.length()
                      + " characters.\n\n"
                      + text.substring(0, Math.min(text.length(), 240))
                  : "The agent can read the selected text and share results with your model"
                      + " provider for this request.",
              () -> {
                if (!current(g)) return;
                generation = g;
                output = text;
                requestCode = 100 + (g % 18000);
                try {
                  a.startActivityForResult(intent, requestCode);
                } catch (Exception e) {
                  finish(g, "Document picker unavailable", null);
                }
              },
              () -> finish(g, "Document permission declined", null));
        });
  }

  private boolean current(int g) {
    return a.running && a.generation == g;
  }

  void cancel() {
    output = null;
    requestCode = 0;
  }

  void result(int code, int result, Intent intent) {
    int g = generation;
    if (code != requestCode || !current(g)) return;
    Uri uri = intent == null ? null : intent.getData();
    String content = output;
    cancel();
    if (result != Activity.RESULT_OK || uri == null || !"content".equals(uri.getScheme())) {
      finish(g, "Document selection cancelled", null);
      return;
    }
    a.io.execute(
        () -> {
          if (!current(g)) return;
          String text = null;
          try {
            if (content == null) {
              try (InputStream in = a.getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] block = new byte[4096];
                for (int n; (n = in.read(block)) != -1; ) {
                  if (bytes.size() + n > 96000) throw new IOException();
                  bytes.write(block, 0, n);
                }
                text =
                    StandardCharsets.UTF_8
                        .newDecoder()
                        .decode(ByteBuffer.wrap(bytes.toByteArray()))
                        .toString();
                if (text.indexOf(0) >= 0) throw new IOException();
              }
            } else {
              try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
              }
            }
            String value = text;
            a.runOnUiThread(() -> finish(g, null, value));
          } catch (Exception e) {
            a.runOnUiThread(
                () -> finish(g, "Document unavailable. Use UTF-8 text up to 96 KB.", null));
          }
        });
  }

  private void finish(int g, String error, String text) {
    if (!current(g)) return;
    cancel();
    a.busy = false;
    if (error != null) a.agent.event("operationError", error);
    else a.agent.event(text == null ? "saved" : "opened", text == null ? "" : text);
  }
}
