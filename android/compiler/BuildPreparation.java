package app.vivy.android;

import app.vivy.components.ComponentCache.Role;
import java.util.function.Consumer;
import org.json.JSONObject;

/** One foreground build. Setup may suspend it, never resubmit the model turn or change the draft. */
final class BuildPreparation {
  private final Main host;
  private final JSONObject task, draft;
  private final int generation;
  private final long base;
  private final boolean installationHeld;
  private final String thread;
  private final Runnable resume;
  private final Consumer<String> pause;
  private int step;
  private boolean builder, platform;

  private BuildPreparation(Main host, Runnable resume, Consumer<String> pause) {
    this.host = host;
    this.resume = resume;
    this.pause = pause;
    task = host.task;
    generation = host.generation;
    thread = host.thread;
    draft = host.versions.draft;
    base = host.versions.id;
    installationHeld = InstallScope.held(task);
  }

  static boolean request(Main host, LocalBuild.Status status, Runnable resume, Consumer<String> pause) {
    if (status != LocalBuild.Status.NEEDS_BUILDER && status != LocalBuild.Status.NEEDS_PLATFORM)
      return false;
    new BuildPreparation(host, resume, pause).advance(status);
    return true;
  }

  private boolean current() {
    return host.running && host.task == task && generation == host.generation &&
        thread.equals(host.thread) && !host.isDestroyed() && !task.optBoolean("userStopped");
  }

  private boolean unchanged() {
    return base == host.versions.id && draft == host.versions.draft;
  }

  private boolean excluded() {
    return InstallScope.held(task) && (builder || !installationHeld);
  }

  private void advance(LocalBuild.Status status) {
    if (!current()) return;
    if (!unchanged()) { pause.accept(host.getString(R.string.vi_setup_changed)); return; }
    if (host.deviceWindow() == null) {
      pause.accept(host.getString(R.string.vi_setup_return));
      return;
    }
    int ticket = ++step;
    if (status == LocalBuild.Status.NEEDS_BUILDER && !builder) {
      if (InstallScope.held(task)) {
        pause.accept(host.getString(R.string.vi_setup_held));
        return;
      }
      builder = true;
      ComponentInstaller.request(host, Role.BUILDER, () -> current() && unchanged() && !excluded() && ticket == step,
          ok -> returned(ticket, ok ? null : host.getString(R.string.vi_setup_builder)));
    } else if (status == LocalBuild.Status.NEEDS_PLATFORM && !platform) {
      platform = true;
      PlatformReview.request(host, () -> current() && unchanged() && !excluded() && ticket == step,
          result -> returned(ticket, switch (result) {
            case READY -> null;
            case CANCELLED -> host.getString(R.string.vi_setup_cancelled);
            case TERMS -> host.getString(R.string.vi_setup_terms);
            case DOWNLOAD -> host.getString(R.string.vi_setup_download);
            case UNAVAILABLE -> host.getString(R.string.vi_setup_return);
          }));
    } else if (LocalBuild.canCompile(status)) {
      resume.run();
    } else {
      pause.accept(status.describe(host.outcomes.chinese()));
    }
  }

  private void returned(int ticket, String error) {
    if (ticket != step || !current()) return;
    step++;
    if (!unchanged()) { pause.accept(host.getString(R.string.vi_setup_changed)); return; }
    if (excluded()) { pause.accept(host.getString(R.string.vi_setup_held)); return; }
    if (error != null) { pause.accept(error); return; }
    advance(host.builder.capabilities().local);
  }
}
