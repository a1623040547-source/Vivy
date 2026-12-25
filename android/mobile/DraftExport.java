package app.vivy.android;

import org.json.*;

/** A draft export must cover exactly the settings changed by this turn. */
final class DraftExport {
  private DraftExport() {}

  // Keep established screen keys. Qualify dialog fields shared by both surfaces.
  static void collect(JSONObject changes, JSONObject data, JSONObject prior, JSONObject screen)
      throws JSONException {
    for (java.util.Iterator<String> it=data.keys(); it.hasNext();) {
      String k=it.next();
      Object v=data.get(k);
      if (!(v instanceof Number || v instanceof String || v instanceof Boolean) || v.equals(prior.opt(k))) continue;
      String name=screen!=null && screen.has(k) ? "dialog_"+k : k;
      if (changes.has(name)) throw new JSONException("Ambiguous setting: "+name);
      changes.put(name,v);
    }
  }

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
