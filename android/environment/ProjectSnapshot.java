package app.vivy.android;

import java.io.IOException;
import java.util.*;
import org.json.*;

final class ProjectSnapshot {
  static List<String> paths(JSONObject files) {
    List<String> keys = new ArrayList<>();
    files.keys().forEachRemaining(keys::add);
    Collections.sort(keys);
    return keys;
  }

  private static String string(JSONObject action, String key) throws Exception {
    if (!(action.opt(key) instanceof String)) throw new IOException("Expected text in " + key);
    return action.getString(key);
  }

  private static String load(JSONObject files, String key) throws Exception {
    if (!files.has(key)) throw new IOException("Project file not found. Use the project-root-relative path from project_list.");
    return files.getString(key);
  }

  // Only mutate a disposable snapshot. The owner publishes after the whole batch validates.
  static JSONObject operate(JSONObject files,String revision,JSONObject q,
      java.util.function.Predicate<String> editable,Set<String> required) throws Exception {
    JSONObject out = new JSONObject().put("revision", revision);
    switch (q.getString("action")) {
      case "list":
        return out.put("files",new JSONArray(paths(files)));
      case "read":
        {
          String key = q.getString("path"), text = load(files, key);
          int start = q.optInt("offset", 0);
          if (start < 0
              || start > text.length()
              || start < text.length() && Character.isLowSurrogate(text.charAt(start)))
            throw new IOException("Invalid read offset.");
          int end = Math.min(start + 48000, text.length());
          if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end--;
          if (end < text.length()) out.put("next", end);
          return out.put("path", key).put("body", text.substring(start, end));
        }
      case "search":
        {
          String query = string(q, "query");
          if (query.isEmpty() || query.length() > 150)
            throw new IOException("Use a short literal search query.");
          JSONArray hits = new JSONArray();
          outer:
          for (String key : paths(files)) {
            String[] lines = files.getString(key).split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
              int at = lines[i].indexOf(query);
              if (at < 0) continue;
              if (hits.length() == 30) {
                out.put("more", true);
                break outer;
              }
              int from = Math.max(at - 100, 0);
              hits.put(
                  new JSONObject()
                      .put("path", key)
                      .put("line", i + 1)
                      .put(
                          "text",
                          lines[i].substring(from, Math.min(lines[i].length(), from + 400))));
            }
          }
          return out.put("matches", hits);
        }
      case "edit":
        {
          if (!revision.equals(q.optString("revision")))
            throw new IOException("Project revision changed. Read it again.");
          JSONArray changes = q.getJSONArray("changes");
          if (changes.length() == 0 || changes.length() > 32)
            throw new IOException("Expected 1 to 32 changes.");
          Set<String> changed = new LinkedHashSet<>();
          for (int i = 0; i < changes.length(); i++) {
            JSONObject edit = changes.getJSONObject(i);
            String key = string(edit, "path");
            if (!editable.test(key)) throw new IOException("Protected or unsupported path");
            switch (string(edit, "op")) {
              case "write":
                files.put(key, string(edit, "body"));
                break;
              case "remove":
                load(files, key);
                files.remove(key);
                break;
              case "patch":
                {
                  String text = load(files, key), needle = string(edit, "find");
                  int start = text.indexOf(needle);
                  if (needle.isEmpty() || start < 0 || start != text.lastIndexOf(needle))
                    throw new IOException("Patch requires one unique match.");
                  files.put(
                      key,
                      text.substring(0, start)
                          + string(edit, "replace")
                          + text.substring(start + needle.length()));
                  break;
                }
              default:
                throw new IOException("Unsupported project operation.");
            }
            if (required!=null && (!files.has(key) ? required.contains(key)
                : files.getString(key).length()>96000 || files.getString(key).trim().isEmpty()))
              throw new IOException("Invalid Vivy source");
            changed.add(key);
          }
          return out.put("paths", new JSONArray(changed));
        }
      default:
        throw new IOException("Unsupported project operation.");
    }
  }
}
