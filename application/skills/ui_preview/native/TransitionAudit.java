package app.vivy.android;

/** One watched Compose node, from just before dispatch until the settle sample. */
final class TransitionAudit {
  private final String phase;
  private final double maxJump;
  private final double interval;
  private boolean visible, changed;
  private double left, top;
  private long last;
  int count, missed, peakFrame, problem = -1;
  double peak;
  String failure = "", gap = "";

  TransitionAudit(String phase, double maxJump, double hz) {
    if (!phase.matches("stay|enter|exit") || !Double.isFinite(maxJump) || maxJump < 0
        || !Double.isFinite(hz) || hz <= 0) throw new IllegalArgumentException("Invalid transition");
    this.phase = phase;
    this.maxJump = maxJump;
    interval = 1000 / hz;
  }

  void incomplete(String why) {
    if (gap.isEmpty()) gap = why;
  }

  private void reject(String reason) {
    if (failure.isEmpty()) {
      failure = reason;
      problem = count;
    }
  }

  void sample(long time, int matches, double x, double y) {
    if (count > 0 && time - last > 2.5 * interval) {
      missed += Math.max(1, (int)Math.round((time - last) / interval) - 1);
      incomplete("sampling_gap");
    }
    if (matches > 1) reject("duplicate_target");
    boolean present = matches > 0;
    if (count == 0) {
      if (present == phase.equals("enter")) incomplete("wrong_precondition");
    } else if (present != visible) {
      if (phase.equals("stay")) reject("target_disappeared");
      else if (changed) reject("visibility_reversed");
      changed = true;
    } else if (present) {
      double jump = Math.hypot(x - left, y - top);
      if (jump > peak) {
        peak = jump;
        peakFrame = count;
      }
      if (jump > maxJump) reject("position_jump");
    }
    last = time;
    visible = present;
    left = x;
    top = y;
    count++;
  }

  String verdict() {
    if (count < 3) incomplete("insufficient_frames");
    if (!gap.isEmpty()) return "inconclusive";
    if (failure.isEmpty() && !phase.equals("stay") && !changed) {
      failure = "transition_missing";
      problem = count - 1;
    }
    return failure.isEmpty() ? "pass" : "fail";
  }
}
