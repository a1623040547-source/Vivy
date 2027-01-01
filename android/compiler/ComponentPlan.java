package app.vivy.android;

import java.io.IOException;

/** One foreground preparation. An installer callback alone never proves readiness. */
final class ComponentPlan {
  enum Step { PERMISSION, INSTALL, READY, STOP }
  interface SystemState {
    boolean installed() throws IOException;
    boolean permission();
    boolean current();
  }
  private final SystemState system;
  private Step pending;
  ComponentPlan(SystemState system) { this.system = system; }

  synchronized Step begin() throws IOException {
    if (pending != null) return Step.STOP;
    return decide(true);
  }

  synchronized Step returned(Step expected, boolean cancelled) throws IOException {
    if (pending == null || pending != expected || expected == Step.READY || expected == Step.STOP)
      return Step.STOP;
    pending = Step.STOP;
    if (cancelled || !system.current()) return Step.STOP;
    if (expected == Step.INSTALL) return pending = system.installed() ? Step.READY : Step.STOP;
    return decide(false);
  }

  private Step decide(boolean first) throws IOException {
    pending = Step.STOP;
    if (!system.current()) return Step.STOP;
    if (system.installed()) return pending = Step.READY;
    if (system.permission()) return pending = Step.INSTALL;
    return pending = first ? Step.PERMISSION : Step.STOP;
  }
}
