package app.vivy.android;

/** Run with the compiled release Kotlin classes and kotlin-stdlib on the JVM classpath. */
public final class PermissionDecisionTest {
  private static void expect(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
  }

  public static void main(String[] args) {
    var d = PermissionDecision.INSTANCE;
    expect("status_only", d.dispatch(false,false,false));
    expect("not_submitted", d.dispatch(true,false,false));
    expect("submitted", d.dispatch(true,true,false));
    expect("dispatch_failed", d.dispatch(true,true,true));
    expect("dismissed_or_blocked", d.notificationState("retry_allowed","dismissed_or_blocked",false,10L));
    expect("retry_allowed", d.notificationState("retry_allowed","dismissed_or_blocked",true,10L));
    expect("granted", d.notificationState("granted","dismissed_or_blocked",false,10L));
    expect("retry_allowed", d.notificationState("retry_allowed","dismissed_or_blocked",false,120001L));
    expect("first_request", d.state(false,true,false,"",false,false));
    expect("foreground_required", d.state(false,false,false,"",false,false));
    expect("pending", d.state(false,true,true,"",false,false));
    expect("granted", d.state(true,true,false,"denied",false,false));
    expect("denied", d.outcome(-1,false,false,true));
    expect("already_requested", d.state(false,true,false,"denied",true,true));
    expect("retry_allowed", d.state(false,true,false,"denied",true,false));
    expect("settings_required", d.outcome(-1,false,true,false));
    expect("settings_required", d.state(false,true,false,"denied",false,false));
    expect("dismissed_or_blocked", d.outcome(-1,false,false,false));
    expect("interrupted", d.outcome(null,false,false,false));
    expect("changed", d.outcome(0,false,false,false));
    expect("granted", d.outcome(0,true,false,false));
    expect(false, d.recipient(true,"chat/1","chat/2"));
    expect(false, d.recipient(true,"other/1","chat/1"));
    expect(true, d.recipient(true,"chat/1","chat/1"));
    expect(false, d.recipient(false,"chat/1","chat/1"));
    for(String reason:new String[]{"stale","invalid_accuracy","invalid_time","invalid_max_age"})
      expect(reason,d.locationOutcome(false,"granted",reason));
    expect("fix",d.locationOutcome(true,"granted",""));
    expect("timeout",d.locationOutcome(false,"granted","timeout"));
    expect("denied",d.locationOutcome(false,"denied","foreground_location"));
    expect("no_fix",d.locationOutcome(false,"private","example raw provider error"));
    expect(true, d.canResumePermission(true,true,0));
    expect(true, d.canResumePermission(true,true,1));
    expect(false, d.canResumePermission(true,true,2));
    expect(false, d.canResumePermission(false,true,1));
    expect(false, d.canResumePermission(true,false,1));
    for(String receipt:new String[]{"granted","denied","interrupted","dismissed_or_blocked","settings_required"}) {
      boolean own=d.recipient(true,"fixture/1","fixture/1");
      expect("pending",d.state(false,true,true,"",false,true));
      expect(receipt.equals("granted"),d.confirmed(own,receipt,true));
      expect(false,d.confirmed(own,receipt,false));
      expect(false,d.confirmed(d.recipient(true,"fixture/1","fixture/2"),receipt,true));
      expect(false,d.confirmed(d.recipient(false,"fixture/1","fixture/1"),receipt,true));
      if(!"granted".equals(receipt)){
        expect(false,d.next(receipt).isEmpty());
        expect("already_requested",d.state(false,true,false,receipt,true,true));
      }
    }
    System.out.println("Permission decisions and recipient checks passed");
  }
}
