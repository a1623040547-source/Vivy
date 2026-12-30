package app.vivy.android;

/** Deterministic replay of the actual device-side transition evaluator. */
public final class TransitionAuditTest {
  static TransitionAudit trace(String phase, int... counts) {
    TransitionAudit t = new TransitionAudit(phase, 4, 60);
    for(int n : counts) t.sample(16L*t.count,n,40,12);
    return t;
  }
  static void verify(boolean result) {
    if (!result) throw new AssertionError();
  }
  public static void main(String[] args) {
    verify(trace("stay",1,1,1).verdict().equals("pass"));
    verify(trace("exit",1,1,0).verdict().equals("pass"));
    verify(trace("enter",0,1,1).verdict().equals("pass"));
    TransitionAudit flash=trace("exit",1,0,1,0);
    verify(flash.verdict().equals("fail") && flash.problem==2 && flash.failure.equals("visibility_reversed"));
    verify(trace("stay",1,0,1).failure.equals("target_disappeared"));
    verify(trace("stay",1,2,1).failure.equals("duplicate_target"));
    verify(trace("enter",0,0,0).verdict().equals("fail"));
    TransitionAudit jump=trace("stay",1,1);
    jump.sample(32,1,44,15);
    jump.sample(48,1,40,12);
    verify(jump.verdict().equals("fail") && jump.peak==5 && jump.problem==2);
    TransitionAudit gap=trace("stay",1,1);
    gap.sample(100,1,40,12);
    verify(gap.verdict().equals("inconclusive") && gap.missed>0);
    verify(trace("exit",0,0,0).verdict().equals("inconclusive"));
    for(String why:new String[]{"unsupported_surface","extra_window","window_tag_on_main","unsupported_window","frame_budget","settle_timeout","capture_failed"}) {
      TransitionAudit partial=trace("stay",1,1,1);
      partial.incomplete(why);
      verify(partial.verdict().equals("inconclusive") && partial.gap.equals(why));
    }
    System.out.println("PASS bounded transition replay: stable, enter, exit, flicker, duplicate, jump and incomplete coverage");
  }
}
