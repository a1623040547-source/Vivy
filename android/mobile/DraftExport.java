package app.vivy.android;

import org.json.*;

/** A draft export must cover exactly the settings changed by this turn. */
final class DraftExport {
  private DraftExport() {}

  static boolean matches(String written, String current, boolean screenEdited,
                         JSONObject changes, Object expected) throws JSONException {
    if (written.isEmpty() || !written.equals(current) || !(expected instanceof JSONObject))
      return false;
    JSONObject values = (JSONObject)expected;
    if (changes.length() == 0)
      return !screenEdited && values.length() == 1 && Boolean.TRUE.equals(values.opt("sourceOnly"));
    if (values.length() != changes.length() || values.has("sourceOnly")) return false;
    for (java.util.Iterator<String> keys = changes.keys(); keys.hasNext();) {
      String name = keys.next();
      Object value = values.opt(name);
      if (value instanceof String && ((String)value).trim().isEmpty()) return false;
      if (!changes.get(name).equals(value)) return false;
    }
    return true;
  }
}
