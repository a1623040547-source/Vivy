package app.vivy.android;

import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import android.app.AlertDialog;
import java.io.IOException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Only a foreground build may request Google's device-local SDK license. */
final class PlatformReview {
  enum Result { READY, CANCELLED, UNAVAILABLE, TERMS, DOWNLOAD }

  static void request(Main host, BooleanSupplier current, Consumer<Result> done) {
    Main window = host.deviceWindow();
    ShellActivity screen = window == null ? null : window.permissionWindow();
    if (screen == null || !current.getAsBoolean()) { done.accept(Result.UNAVAILABLE); return; }
    AndroidPlatform platform = new AndroidPlatform(host.getNoBackupFilesDir());
    host.io.execute(() -> {
      try {
        if (platform.cached() != null) {
          host.builder.refresh();
          screen.runOnUiThread(() -> done.accept(Result.READY));
          return;
        }
        String terms = AndroidPlatform.terms();
        screen.runOnUiThread(() -> {
          if (!current.getAsBoolean() || screen != window.permissionWindow() || screen.isDestroyed()
              || screen.isFinishing()) { done.accept(Result.UNAVAILABLE); return; }
          AlertDialog dialog = new AlertDialog.Builder(screen)
              .setTitle(R.string.vi_sdk_title)
              .setMessage(screen.getString(R.string.vi_sdk_review) + "\n\n" + terms)
              .setNegativeButton(R.string.vi_cancel, (ignored, which) -> done.accept(Result.CANCELLED))
              .setOnCancelListener(ignored -> done.accept(Result.CANCELLED))
              .setPositiveButton(R.string.vi_sdk_accept, (ignored, which) -> {
                if (!current.getAsBoolean() || screen != window.permissionWindow()) { done.accept(Result.UNAVAILABLE); return; }
                host.io.execute(() -> {
                  try {
                    platform.prepare(true);
                    host.builder.refresh();
                    screen.runOnUiThread(() -> done.accept(Result.READY));
                  } catch (IOException error) { screen.runOnUiThread(() -> done.accept(Result.DOWNLOAD)); }
                });
              }).create();
          LifecycleEventObserver owner = (source, event) -> {
            if (event == Lifecycle.Event.ON_DESTROY && dialog.isShowing()) {
              dialog.dismiss();
              done.accept(Result.UNAVAILABLE);
            }
          };
          screen.getLifecycle().addObserver(owner);
          dialog.setOnDismissListener(ignored -> screen.getLifecycle().removeObserver(owner));
          try { dialog.show(); }
          catch (RuntimeException unavailable) {
            screen.getLifecycle().removeObserver(owner);
            done.accept(Result.UNAVAILABLE);
          }
        });
      } catch (IOException error) { screen.runOnUiThread(() -> done.accept(Result.TERMS)); }
    });
  }
}
