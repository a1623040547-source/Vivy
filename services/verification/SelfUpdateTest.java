package app.vivy.android;

public final class SelfUpdateTest {
  private static void reject(Runnable test) {
    try {
      test.run();
      throw new AssertionError("Unexpected acceptance");
    } catch (SecurityException | IllegalStateException expected) {}
  }

  public static void main(String[] args) {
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
