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

  static boolean canResume(String state, long expected, long installed,
      String approvedSource, String installedSource) {
    return installed == expected && state.matches("submitted|confirming|installed|checking")
        && !approvedSource.isEmpty() && approvedSource.equals(installedSource);
  }

  static String deviceProblem(boolean arm64, long page) {
    if (!arm64) return "unsupportedAbi";
    if (page <= 0) return "pageSizeUnknown";
    return page == 4096 ? "" : "unsupportedPageSize";
  }

  static boolean diagnostic(String input) {
    String text = input.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[ 　，,。？?!！]+", "");
    return text.equals("/buildstatus") || text.equals("unverifiedcompiler")
        || text.matches("(?:本地|本机)?(?:编译环境|编译器|编译|构建|apk|unverifiedcompiler)(?:为什么|为何)?(?:未通过验证|不可用|无法验证|验证失败|未通过android验证|未通过|自检|诊断|状态)(?:怎么办|怎么处理|如何处理|是什么原因|是什么意思|如何解决)?")
        || text.matches("未通过验证(?:是指什么|是什么意思|是什么原因)(?:需要)?(?:如何处理|怎么办|如何解决)?")
        || text.equals("whyisthecompilerunverified") || text.equals("compilerstatus");
  }
}
