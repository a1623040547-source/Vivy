package app.vivy.android;

public final class AppIdentity {
  private AppIdentity() {}

  public static final String NAMESPACE = "app.vivy.android";
  public static final String VIVY = "app.vivy.android.dev";
  public static final String LABEL = "Vivy";

  static long nextCode(long installed) {
    if (installed < 1 || installed >= 2100000000L)
      throw new IllegalStateException("Invalid or exhausted version code");
    return installed + 1;
  }

  static void requireUpdate(String host, String target, long current, long candidate,
      String installedSigner, String candidateSigner) {
    if (!VIVY.equals(host) || !VIVY.equals(target) || nextCode(current) != candidate
        || installedSigner == null || installedSigner.isEmpty()
        || !installedSigner.equals(candidateSigner)) throw new SecurityException("Invalid update");
  }

  static boolean acceptsProjectResult(String target, int session,
      String savedTarget, int savedSession, String status) {
    return session >= 0 && session == savedSession && target.equals(savedTarget) && "pending".equals(status);
  }

  static boolean acceptsInstallResult(int expected, int session, String current, String next) {
    if (expected != session) return false;
    if (session < 0)
      return "permission".equals(current) && next.matches("cancelled|failed|interrupted");
    return switch (next) {
      case "approval" -> "submitted".equals(current);
      case "confirming" -> "approval".equals(current);
      case "installed", "cancelled", "failed", "interrupted" ->
          current.matches("submitted|approval|confirming");
      default -> false;
    };
  }

  static boolean canResume(String state, long expected, long installed,
      String approvedSource, String installedSource) {
    return installed == expected && state.matches("submitted|confirming|installed|checking")
        && !approvedSource.isEmpty() && approvedSource.equals(installedSource);
  }

  static String deviceProblem(boolean arm64, long page) {
    if (!arm64) return "unsupportedAbi";
    if (page <= 0) return "pageSizeUnknown";
    return page == 4096 || page == 16384 ? "" : "unsupportedPageSize";
  }

  static boolean diagnostic(String input) {
    return input.trim().matches("(?i)/build\\s+status");
  }
}
