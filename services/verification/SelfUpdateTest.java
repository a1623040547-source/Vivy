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
        for (String path : new String[]{"lib/arm64-v8a/libvivycore.so", "assets/CODEX-NOTICES.txt", "lib/arm64-v8a/libgit.so", "assets/GIT-COPYING.txt", "assets/source.json", "assets/kit.xz", "assets/kit.id",
            "assets/compiler.bin", "assets/apksig.jar", "assets/xz.jar", "lib/arm64-v8a/libaapt2.so",
            "lib/arm64-v8a/libjrun.so", "assets/public-dev.p12", "assets/unexpected.p12"}) {
          if (!embedded && path.equals("assets/unexpected.p12")) continue;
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
    if (AppIdentity.diagnostic("未通过验证是指什么，需要如何处理？")
        || !AppIdentity.diagnostic("/build status") || AppIdentity.diagnostic("/build export")
        || AppIdentity.diagnostic("请修改编译器状态界面")
        || !AppIdentity.deviceProblem(true,4096).isEmpty()
        || !AppIdentity.deviceProblem(true,16384).isEmpty()
        || !"unsupportedPageSize".equals(AppIdentity.deviceProblem(true,8192))
        || !"unsupportedAbi".equals(AppIdentity.deviceProblem(false,4096))
        || !"pageSizeUnknown".equals(AppIdentity.deviceProblem(true,-1))) throw new AssertionError();
    for (int mask=0;mask<16;mask++) {
      boolean ask=ToolPolicy.canAsk("upper",(mask&1)!=0,(mask&2)!=0,(mask&4)!=0,(mask&8)!=0);
      if (ask!=(mask==15)) throw new AssertionError("Consent prerequisites");
    }
    for (String unsafe : new String[]{"put","get","define","run","policy","wait","../key","sh"})
      if (ToolPolicy.canAsk(unsafe,true,true,true,true)) throw new AssertionError("Agent access");
    if (!ToolPolicy.canReplay("words",true,"interrupted","a","a")
        || ToolPolicy.canReplay("put",true,"interrupted","a","a")
        || ToolPolicy.canReplay("words",false,"interrupted","a","a")
        || ToolPolicy.canReplay("words",true,"cancelled","a","a")
        || ToolPolicy.canReplay("words",true,"interrupted","b","a"))
      throw new AssertionError("Unsafe replay");
    for (String stop : new String[]{"cancelled", "failed", "interrupted"}) {
      if (!AppIdentity.acceptsInstallResult(-1,-1,"permission",stop)
          || !AppIdentity.acceptsInstallResult(7,7,"confirming",stop)
          || AppIdentity.acceptsInstallResult(7,8,"confirming",stop)
          || AppIdentity.acceptsInstallResult(7,7,"installed",stop)
          || AppIdentity.acceptsInstallResult(7,7,stop,"installed")
          || AppIdentity.acceptsInstallResult(-1,-1,stop,stop))
        throw new AssertionError("Stale or repeated install result " + stop);
    }
    if (!AppIdentity.acceptsInstallResult(7,7,"submitted","approval")
        || !AppIdentity.acceptsInstallResult(7,7,"approval","confirming")
        || AppIdentity.acceptsInstallResult(7,7,"confirming","approval")
        || AppIdentity.acceptsInstallResult(-1,-1,"permission","installed"))
      throw new AssertionError("Out-of-order confirmation");
    // Same package, revision and APK digest. Reopening the source chat and
    // explicitly retrying gets B a distinct session. A can never advance B.
    String pkg = "app.test.sample";
    int a = 901, b = 902;
    if (!AppIdentity.acceptsProjectResult(pkg,a,pkg,a,"pending")
        || AppIdentity.acceptsProjectResult(pkg,a,pkg,a,"cancelled")
        || AppIdentity.acceptsProjectResult(pkg,a,pkg,b,"pending")
        || AppIdentity.acceptsProjectResult("app.test.other",b,pkg,b,"pending")
        || !AppIdentity.acceptsProjectResult(pkg,b,pkg,b,"pending")
        || AppIdentity.acceptsProjectResult(pkg,b,pkg,b,"installed")
        || AppIdentity.acceptsInstallResult(b,a,"submitted","approval")
        || AppIdentity.acceptsInstallResult(b,a,"confirming","installed")
        || !AppIdentity.acceptsInstallResult(b,b,"confirming","installed"))
      throw new AssertionError("Retry identity");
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
