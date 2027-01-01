package app.vivy.android;

import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/** Foreground observation only. Installing, approving and verifying belong to Android and the journal. */
final class InstallObservation {
  interface Delay { void post(Runnable callback, long millis); }
  enum Result { WAIT, RELOAD, IGNORE }

  // A disappearing session may already have a terminal broadcast queued.
  static Result inspect(String state, boolean previouslyMissing, BooleanSupplier inProgress,
      Consumer<Boolean> follow, BooleanSupplier interruptIfCurrent) {
    boolean pending = inProgress.getAsBoolean();
    boolean observe = state.equals("submitted") || state.equals("confirming");
    if (pending || (observe && !previouslyMissing)) {
      if (observe) follow.accept(!pending);
      return Result.WAIT;
    }
    return interruptIfCurrent.getAsBoolean() ? Result.RELOAD : Result.IGNORE;
  }

  private final Delay delay;
  private Runnable scheduled;

  InstallObservation(Delay delay) { this.delay = delay; }

  void detach() { scheduled = null; }

  void schedule(boolean missing, BooleanSupplier stillOwner, Runnable refresh) {
    scheduled = new Runnable() {
      public void run() {
        if (scheduled != this) return;
        scheduled = null;
        if (stillOwner.getAsBoolean()) refresh.run();
      }
    };
    delay.post(scheduled, missing ? 1000 : 5000);
  }
}
