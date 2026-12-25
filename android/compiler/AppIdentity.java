package app.vivy.android;

public final class AppIdentity {
  private AppIdentity() {}

  public static final String NAMESPACE = "app.vivy.android";
  public static final String VIVY = "app.vivy.android.dev";
  public static final String WAW = "app.vivy.android.dev.alpha";

  public static boolean member(String id) {
    return VIVY.equals(id) || WAW.equals(id);
  }

  public static String targetOf(String id) {
    if (VIVY.equals(id)) return WAW;
    if (WAW.equals(id)) return VIVY;
    throw new SecurityException("Unknown build host");
  }

  public static String nameOf(String id) {
    if (VIVY.equals(id)) return "Vivy";
    if (WAW.equals(id)) return "WAW";
    throw new IllegalArgumentException("Unknown app identity");
  }
}
