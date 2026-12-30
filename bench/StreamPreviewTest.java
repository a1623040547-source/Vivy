package app.vivy.android;
import java.util.concurrent.*;

final class StreamPreviewTest {
  public static void main(String[] args) throws Exception {
    ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    BlockingQueue<String> events = new LinkedBlockingQueue<>();
    try {
      try (StreamPreview stream = new StreamPreview(timer, events::add)) {
        stream.append("C");
        if (!"C".equals(events.poll())) throw new AssertionError("first");
        stream.append("hecking");
        if (!"Checking".equals(events.poll(2, TimeUnit.SECONDS))) throw new AssertionError("silent tail");
        stream.append(" now");
        stream.flush();
        if (!"Checking now".equals(events.poll())) throw new AssertionError("final");
        stream.append(" stale");
      }
      timer.schedule(() -> {}, 140, TimeUnit.MILLISECONDS).get();
      if (!events.isEmpty()) throw new AssertionError("late update");
      System.out.println("Stream preview: first, silent tail, final flush and cancellation passed");
    } finally { timer.shutdownNow(); }
  }
}
