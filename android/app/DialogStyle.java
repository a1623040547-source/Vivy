package app.vivy.android;

import android.graphics.Color;
import org.json.JSONObject;

// Mutable presentation tokens never supply dialog text, action handlers or button visibility.
final class DialogStyle {
  static final String PATH = "application/presentation/dialogs.json";
  final int surface, ink, accent, radius, buttonRadius, titleSize, bodySize;

  private DialogStyle(JSONObject o) throws Exception {
    if (o.length() != 7) throw new IllegalArgumentException("Expected exactly seven dialog tokens");
    surface = color(o, "surface");
    ink = color(o, "ink");
    accent = color(o, "accent");
    radius = number(o, "radius", 0, 32);
    buttonRadius = number(o, "buttonRadius", 0, 28);
    titleSize = number(o, "titleSize", 17, 24);
    bodySize = number(o, "bodySize", 14, 19);
    if (Color.luminance(surface) < .75
        || contrast(surface, ink) < 4.5
        || contrast(surface, accent) < 4.5)
      throw new IllegalArgumentException("Use a light surface and contrasting ink and accent");
  }

  static DialogStyle read(JSONObject src) throws Exception {
    return new DialogStyle(new JSONObject(src.getString(PATH)));
  }

  private static float contrast(int a, int b) {
    return (Color.luminance(a) + .05f) / (Color.luminance(b) + .05f);
  }

  private static int color(JSONObject o, String k) throws Exception {
    String s = o.getString(k);
    if (!s.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException(k + " requires #RRGGBB");
    return Color.parseColor(s);
  }

  private static int number(JSONObject o, String key, int min, int max) throws Exception {
    Object obj = o.get(key);
    if (!(obj instanceof Integer) || (int) obj < min || (int) obj > max)
      throw new IllegalArgumentException(key + " must be an integer " + min + "–" + max);
    return (int) obj;
  }

  // Recovery must remain usable even if the active version has damaged presentation data.
  private DialogStyle() {
    surface = Color.WHITE;
    ink = accent = 0xff191919;
    radius = buttonRadius = 24;
    titleSize = 20;
    bodySize = 16;
  }

  static DialogStyle current(Main host) {
    try {
      return read(host.versions.live);
    } catch (Exception damaged) {
      return new DialogStyle();
    }
  }

  static Modal builder(Main host) {
    return new Modal(host);
  }
}
