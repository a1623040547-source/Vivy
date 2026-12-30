package app.vivy.android;

import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** New exports only. Paths, provider URIs and project identities never come from tool input. */
final class SharedText {
  static final int LIMIT = 16384;

  static boolean allowed(String name) {
    return name.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} _.-]{0,79}\\.(txt|md|json|csv)");
  }

  static boolean valid(String action, JSONObject input) {
    if (action.equals("files.list")) return input.length() == 0 ||
        (input.length() == 1 && input.opt("offset") instanceof Integer && input.optInt("offset") >= 0);
    if (!(input.opt("name") instanceof String) || !allowed(input.optString("name"))) return false;
    if (action.equals("files.read")) return input.length() == 1;
    if (!action.equals("files.create") || input.length() != 2 ||
        !(input.opt("text") instanceof String)) return false;
    String text = input.optString("text");
    return text.length() <= LIMIT && text.indexOf(0) < 0 &&
        StandardCharsets.UTF_8.newEncoder().canEncode(text) &&
        text.getBytes(StandardCharsets.UTF_8).length <= LIMIT;
  }
}
