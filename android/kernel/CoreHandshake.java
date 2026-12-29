package app.vivy.android;

import java.util.concurrent.*;

/** Bound local startup only. The caller has not sent turn/start or any tool operation. */
final class CoreHandshake {
  static <T> T await(ExecutorService io, Process child, Callable<T> exchange, long timeoutMs) throws Exception {
    Future<T> pending = io.submit(exchange);
    try {
      return pending.get(timeoutMs, TimeUnit.MILLISECONDS);
    } catch (ExecutionException failure) {
      if (failure.getCause() instanceof Exception cause) throw cause;
      throw failure;
    } catch (TimeoutException stalled) {
      // Interrupt alone cannot unblock a process pipe read. Kill only the captured child.
      pending.cancel(true);
      child.destroyForcibly();
      throw stalled;
    } catch (InterruptedException cancelled) {
      pending.cancel(true);
      try { child.destroyForcibly(); }
      finally { Thread.currentThread().interrupt(); }
      throw cancelled;
    }
  }
}
