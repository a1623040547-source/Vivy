package app.vivy.android;

import java.util.concurrent.*;
import java.util.function.Consumer;

/** Coalesce text within a request, including the tail before a silent tool call. */
final class StreamPreview implements AutoCloseable {
  private final StringBuilder text = new StringBuilder();
  private final Consumer<String> sink;
  private final ScheduledExecutorService timer;
  private ScheduledFuture<?> pending;
  private boolean closed;
  private int sent;

  StreamPreview(ScheduledExecutorService timer, Consumer<String> sink) {
    this.timer = timer;
    this.sink = sink;
  }

  synchronized void append(String chunk) {
    if (closed || chunk.isEmpty()) return;
    text.append(chunk);
    if (sent == 0) flush();
    else if (pending == null) pending = timer.schedule(this::flush, 80, TimeUnit.MILLISECONDS);
  }

  synchronized void flush() {
    pending = null;
    if (closed || text.length() == sent) return;
    sent = text.length();
    sink.accept(text.toString());
  }

  @Override public synchronized void close() {
    closed = true;
    if (pending != null) pending.cancel(false);
  }
}
