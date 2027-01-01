package app.vivy.android;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One submitted standalone install. Confine decisions to the main queue. */
final class ProjectReceiptWatch {
  interface Probe { void read(Consumer<Boolean> present); }
  private final InstallObservation.Delay delay;
  private final Probe probe;
  private final BooleanSupplier current;
  private final Consumer<String> finish;
  private long generation;
  private boolean terminal;

  ProjectReceiptWatch(InstallObservation.Delay delay, Probe probe,
      BooleanSupplier current, Consumer<String> finish) {
    this.delay=delay;
    this.probe=probe;
    this.current=current;
    this.finish=finish;
  }

  void check() { if(!terminal) schedule(++generation,false,0); }

  private void schedule(long token,boolean missing,long millis) {
    delay.post(() -> {
      if(!live(token))return;
      probe.read(present -> {
        if(!live(token))return;
        // A failed query is not evidence of a vanished session.
        if(Boolean.FALSE.equals(present) && missing) settle(token,"unconfirmed");
        else schedule(token,Boolean.FALSE.equals(present),Boolean.FALSE.equals(present)?1500:5000);
      });
    },millis);
  }

  void finished(boolean success) {
    // Let the primary broadcast provide Android's specific failure or cancellation.
    if(terminal)return;
    terminal=true;
    long token=++generation;
    delay.post(()->settle(token,success?"installed":"failed"),1000);
  }

  private boolean live(long token) { return token==generation && current.getAsBoolean(); }
  private void settle(long token,String state) {
    if(!live(token))return;
    generation++;
    finish.accept(state);
  }
}
