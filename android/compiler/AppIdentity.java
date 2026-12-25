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
    if (member(id)) return id;
    throw new SecurityException("Unknown build host");
  }

  static long nextCode(long installed) {
    if (installed < 1 || installed >= 2100000000L)
      throw new IllegalStateException("Invalid or exhausted version code");
    return installed + 1;
  }

  static void requireUpdate(String host, String target, long current, long candidate,
      String installedSigner, String candidateSigner) {
    if (!targetOf(host).equals(target) || nextCode(current) != candidate
        || installedSigner == null || installedSigner.isEmpty()
        || !installedSigner.equals(candidateSigner)) throw new SecurityException("Invalid update");
  }

  static boolean canResume(String state, long expected, long installed,
      String approvedSource, String installedSource) {
    return installed == expected && state.matches("submitted|confirming|installed|checking")
        && !approvedSource.isEmpty() && approvedSource.equals(installedSource);
  }

  public static String nameOf(String id) {
    if (VIVY.equals(id)) return "Vivy";
    if (WAW.equals(id)) return "WAW";
    throw new IllegalArgumentException("Unknown app identity");
  }
}
