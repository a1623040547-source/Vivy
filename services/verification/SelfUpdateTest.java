package app.vivy.android;

public final class SelfUpdateTest {
  private static void reject(Runnable test) {
    try {
      test.run();
      throw new AssertionError("Unexpected acceptance");
    } catch (SecurityException | IllegalStateException expected) {}
  }

  private static void checkPayload(boolean embedded) throws Exception {
    java.nio.file.Path file = java.nio.file.Files.createTempFile("payload-", ".zip");
    try {
      try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(
          java.nio.file.Files.newOutputStream(file))) {
        for (String path : new String[]{"assets/source.json", "assets/kit.xz", "assets/kit.id",
            "assets/compiler.bin", "assets/apksig.jar", "assets/xz.jar", "lib/arm64-v8a/libaapt2.so",
            "lib/arm64-v8a/libjrun.so", "assets/vivy-open-test.p12"}) {
          if (!embedded && path.endsWith(".p12")) continue;
          zip.putNextEntry(new java.util.zip.ZipEntry(path));
          zip.write(1);
          zip.closeEntry();
        }
      }
      try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(file.toFile())) {
        try {
          ProductContract.verifyPayload(zip);
          if (embedded) throw new AssertionError("Embedded signer accepted");
        } catch (java.io.IOException invalid) {
          if (!embedded || !"Signing credentials in update".equals(invalid.getMessage())) throw invalid;
        }
      }
    } finally {
      java.nio.file.Files.deleteIfExists(file);
    }
  }

  public static void main(String[] args) throws Exception {
    if (!AppIdentity.diagnostic("未通过验证是指什么，需要如何处理？")
        || !AppIdentity.diagnostic("/build status") || AppIdentity.diagnostic("/build export")
        || AppIdentity.diagnostic("请修改编译器状态界面")
        || !AppIdentity.deviceProblem(true,4096).isEmpty()
        || !"unsupportedPageSize".equals(AppIdentity.deviceProblem(true,16384))
        || !"unsupportedAbi".equals(AppIdentity.deviceProblem(false,4096))
        || !"pageSizeUnknown".equals(AppIdentity.deviceProblem(true,-1))) throw new AssertionError();
    checkPayload(false);
    checkPayload(true);
    String host = AppIdentity.VIVY;
    AppIdentity.requireUpdate(host, host, 57, 58, "A", "A");
    String other = "example.unrelated";
    reject(() -> AppIdentity.requireUpdate(host, other, 57, 58, "A", "A"));
    reject(() -> AppIdentity.requireUpdate(other, host, 57, 58, "A", "A"));
    reject(() -> AppIdentity.requireUpdate(other, other, 57, 58, "A", "A"));
    reject(() -> AppIdentity.requireUpdate(host, host, 57, 58, "", ""));
    reject(() -> AppIdentity.requireUpdate(host, host, 57, 58, "A", "B"));
    reject(() -> AppIdentity.requireUpdate(host, host, 57, 57, "A", "A"));
    reject(() -> AppIdentity.requireUpdate(host, host, 57, 56, "A", "A"));
    reject(() -> AppIdentity.requireUpdate(host, host, 57, 59, "A", "A"));
    reject(() -> AppIdentity.nextCode(2100000000L));
    for (String state : new String[]{"submitted", "confirming", "installed", "checking"}) {
      if (!AppIdentity.canResume(state, 58, 58, "source", "source")
          || AppIdentity.canResume(state, 58, 57, "source", "source")
          || AppIdentity.canResume(state, 58, 58, "source", "different"))
        throw new AssertionError(state);
    }
    for (String state : new String[]{"permission", "failed", "interrupted", "cancelled", "verified"})
      if (AppIdentity.canResume(state, 58, 58, "source", "source")) throw new AssertionError(state);
    System.out.println("Self-update identity, version, resume and failure checks passed");
  }
}
