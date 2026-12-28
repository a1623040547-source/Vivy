package app.vivy.android;

import java.io.IOException;
import java.util.Iterator;
import org.json.JSONArray;
import org.json.JSONObject;

/** The caller selects note scope from the persisted task, never model input. */
final class NoteScope {
  private NoteScope() {}

  static boolean applies(JSONObject task) {
    String job = task.optString("taskId");
    return !job.isEmpty() && job.equals(task.optString("localReviewJob"));
  }

  private static IOException rejected() {
    return new IOException("Write one new .md or .txt document under files/ in the original project.");
  }

  // Path safety and workspace confinement are checked by the project editor.
  private static void validate(String path, Object text) throws IOException {
    if (!path.startsWith("files/") || !(path.endsWith(".md") || path.endsWith(".txt"))
        || !(text instanceof String) || ((String) text).isBlank()
        || ((String) text).length() > 12000 || ((String) text).indexOf(0) >= 0)
      throw rejected();
  }

  static void beforeWrite(JSONObject before, JSONArray changes, String base, String head)
      throws IOException {
    if (base.isEmpty() || !base.equals(head) || changes.length() != 1) throw rejected();
    JSONObject edit = changes.optJSONObject(0);
    if (edit == null || !"write".equals(edit.opt("op")) || !(edit.opt("path") instanceof String))
      throw rejected();
    String key = edit.optString("path");
    if (before.has(key)) throw rejected();
    validate(key, edit.opt("body"));
  }

  // Check both directions. Filtering only for changed documents misses unrelated
  // rewrites, deletions, extra files, and replacements of pre-existing notes.
  static String added(JSONObject before, JSONObject after) throws IOException {
    if (after.length() != before.length() + 1) throw rejected();
    String note = null;
    for (Iterator<String> it = after.keys(); it.hasNext();) {
      String key = it.next();
      Object value = after.opt(key);
      if (before.has(key)) {
        if (!(value instanceof String) || !value.equals(before.opt(key))) throw rejected();
      } else {
        if (note != null) throw rejected();
        validate(key, value);
        note = key;
      }
    }
    if (note == null) throw rejected();
    return note;
  }
}
