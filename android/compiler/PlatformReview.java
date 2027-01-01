package app.vivy.android;

import android.app.Activity;
import android.app.AlertDialog;
import java.io.IOException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Only a foreground manual build may request Google's device-local SDK license. */
final class PlatformReview {
  enum Result { READY, CANCELLED, UNAVAILABLE, TERMS, DOWNLOAD }

  static void request(Main host, BooleanSupplier current, Consumer<Result> done) {
    Main window = host.deviceWindow();
    Activity screen = window == null ? null : window.permissionWindow();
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
          new AlertDialog.Builder(screen)
              .setTitle(R.string.vi_sdk_title)
              .setMessage(screen.getString(R.string.vi_sdk_review) + "\n\n" + terms)
              .setNegativeButton(R.string.vi_cancel, (dialog, which) -> done.accept(Result.CANCELLED))
              .setOnCancelListener(dialog -> done.accept(Result.CANCELLED))
              .setPositiveButton(R.string.vi_sdk_accept, (dialog, which) -> {
                if (!current.getAsBoolean() || screen != window.permissionWindow()) { done.accept(Result.UNAVAILABLE); return; }
                host.io.execute(() -> {
                  try {
                    platform.prepare(true);
                    host.builder.refresh();
                    screen.runOnUiThread(() -> done.accept(Result.READY));
                  } catch (IOException error) { screen.runOnUiThread(() -> done.accept(Result.DOWNLOAD)); }
                });
              }).show();
        });
      } catch (IOException error) { screen.runOnUiThread(() -> done.accept(Result.TERMS)); }
    });
  }
}
