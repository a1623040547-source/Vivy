package app.vivy.android;

import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import app.vivy.components.ComponentCache.Role;
import java.io.File;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One system dialog at a time per foreground window. No model request is replayed. */
final class ComponentInstaller {
  private static final java.util.concurrent.atomic.AtomicInteger tickets =
      new java.util.concurrent.atomic.AtomicInteger(24000);
  private final Main host, window;
  private final Role role;
  private final BooleanSupplier current;
  private final Consumer<Boolean> done;
  private final ComponentPlan plan;
  private int ticket;
  private ComponentPlan.Step expected;
  private File shared;
  private Runnable pendingReturn;

  static void request(Main host, Role role, BooleanSupplier current, Consumer<Boolean> done) {
    Main window = host.deviceWindow();
    if (window == null || window.permissionWindow() == null || !current.getAsBoolean()
        || window.componentInstall != null) { done.accept(false); return; }
    ComponentInstaller install = new ComponentInstaller(host, window, role, current, done);
    window.componentInstall = install;
    install.advance(null, false);
  }

  private ComponentInstaller(Main host, Main window, Role role, BooleanSupplier current, Consumer<Boolean> done) {
    this.host = host;
    this.window = window;
    this.role = role;
    this.current = current;
    this.done = done;
    plan = new ComponentPlan(new ComponentPlan.SystemState() {
      public boolean installed() throws java.io.IOException {
        try { ComponentInputs.require(host, role); return true; }
        catch (ComponentInputs.Missing absent) { return false; }
      }
      public boolean permission() { return host.getPackageManager().canRequestPackageInstalls(); }
      public boolean current() { return !host.isDestroyed() && !window.isDestroyed(); }
    });
  }

  private void advance(ComponentPlan.Step returned, boolean cancelled) {
    host.io.execute(() -> {
      try {
        ComponentPlan.Step step = returned == null ? plan.begin() : plan.returned(returned, cancelled);
        File ready = step == ComponentPlan.Step.INSTALL ? ComponentInputs.stage(host, role) : null;
        if (step == ComponentPlan.Step.READY && role == Role.BUILDER) host.builder.refresh();
        window.runOnUiThread(() -> present(step, ready));
      } catch (Exception unavailable) { window.runOnUiThread(() -> finish(false)); }
    });
  }

  private void present(ComponentPlan.Step step, File ready) {
    shared = ready;
    if (!current.getAsBoolean() || window.isDestroyed() || host.isDestroyed()) { finish(false); return; }
    if (step == ComponentPlan.Step.READY || step == ComponentPlan.Step.STOP) {
      finish(step == ComponentPlan.Step.READY);
      return;
    }
    if (window.permissionWindow() == null || host.deviceWindow() != window) { finish(false); return; }
    try {
      Intent intent = step == ComponentPlan.Step.PERMISSION
          ? new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + host.getPackageName()))
          : new Intent(Intent.ACTION_INSTALL_PACKAGE, FileProvider.getUriForFile(host,
              host.getPackageName()+".diagnostics", ready))
              .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT,true);
      expected = step;
      ticket = tickets.incrementAndGet();
      if (ticket > 32000) { finish(false); return; }
      window.startActivityForResult(intent, ticket);
    } catch (RuntimeException unavailable) { finish(false); }
  }

  boolean result(int code, int result) {
    if (code != ticket || ticket == 0) return false;
    ticket = 0;
    pendingReturn = () -> {
      if (!current.getAsBoolean()) { finish(false); return; }
      advance(expected, expected == ComponentPlan.Step.INSTALL && result == android.app.Activity.RESULT_CANCELED);
    };
    if (window.visible()) resumed();
    return true;
  }

  void resumed() {
    Runnable resume = pendingReturn;
    pendingReturn = null;
    if (resume != null) resume.run();
  }

  private void finish(boolean ok) {
    if (shared != null) shared.delete();
    if (window.componentInstall != this) return;
    window.componentInstall = null;
    done.accept(ok);
  }
}
