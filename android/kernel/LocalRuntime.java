package app.vivy.android;

import static androidx.javascriptengine.JavaScriptSandbox.*;

import androidx.javascriptengine.*;
import java.util.concurrent.*;
import org.json.*;

// Each program receives a copy of the operating environment. There is no bridge to
// the Activity, the filesystem, the network or the provider in this process.
final class LocalRuntime {
  private final Main host;
  private boolean available;
  private volatile Future<?> pending;

  LocalRuntime(Main host) {
    this.host = host;
    available = JavaScriptSandbox.isSupported();
  }

  boolean available() {
    return available;
  }

  void cancel() {
    Future<?> task = pending;
    if (task != null) task.cancel(true);
    pending = null;
  }

  void run(String program, String snapshot) throws Exception {
    if (!available || program.length() > 160000) throw new IllegalArgumentException();
    int generation = host.generation;
    host.busy = true;
    pending =
        host.io.submit(
            () -> {
              String value = null, failure = null;
              boolean disabled = false;
              try {
                String script = "(" + program + ")(JSON.parse(" + JSONObject.quote(snapshot) + "))";
                value = evaluate(script);
                if (value == null || value.length() > 380000)
                  failure = "Reduce the result or edit fewer files.";
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
              } catch (TimeoutException e) {
                failure = "Local program timed out. Reduce the work or use batch.";
              } catch (UnsupportedOperationException e) {
                disabled = true;
                failure = "Isolated scripting unavailable. Use batch.";
              } catch (Exception e) {
                String text = String.valueOf(e.getCause() == null ? e : e.getCause());
                failure = "Program failed. " + text.substring(0, Math.min(420, text.length()));
              }
              String error = failure, result = value;
              boolean fallback = disabled;
              host.runOnUiThread(
                  () -> {
                    if (host.generation != generation || !host.running) return;
                    host.busy = false;
                    pending = null;
                    if (fallback) available = false;
                    host.agent.event(
                        error == null ? "local" : "operationError", error == null ? result : error);
                  });
            });
  }

  String evaluate(String code) throws Exception {
    var connection = JavaScriptSandbox.createConnectedInstanceAsync(host.getApplicationContext());
    JavaScriptSandbox connected;
    try {
      connected = connection.get(5, TimeUnit.SECONDS);
    } catch (Exception e) {
      // A late connection still occupies the app's single sandbox slot.
      connection.addListener(
          () -> {
            try {
              connection.get().close();
            } catch (Exception ignored) {
            }
          },
          Runnable::run);
      if (e instanceof InterruptedException) throw e;
      throw new UnsupportedOperationException(e);
    }
    try (JavaScriptSandbox box = connected) {
      if (!box.isFeatureSupported(JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)
          || !box.isFeatureSupported(JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT))
        throw new UnsupportedOperationException();
      IsolateStartupParameters limits = new IsolateStartupParameters();
      limits.setMaxHeapSizeBytes(24L * 1024 * 1024);
      limits.setMaxEvaluationReturnSizeBytes(512 * 1024);
      try (JavaScriptIsolate isolate = box.createIsolate(limits)) {
        return isolate.evaluateJavaScriptAsync(code).get(3, TimeUnit.SECONDS);
      }
    }
  }
}
