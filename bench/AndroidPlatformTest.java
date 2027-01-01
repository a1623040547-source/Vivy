package app.vivy.android;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class AndroidPlatformTest {
  static void reject(Callable<?> op) throws Exception {
    try { op.call(); throw new AssertionError("accepted invalid input"); }
    catch (IOException expected) {}
  }
  public static void main(String[] args) throws Exception {
    Path sdk = Paths.get(System.getenv("ANDROID_HOME"));
    if (!Files.readAllLines(sdk.resolve("licenses/android-sdk-license")).contains(
        "24333f8a63b6825ea9c5514f83c2829b004d1fee")) throw new IOException("Use a licensed SDK");
    Path tmp = Files.createTempDirectory(Paths.get(args[0]), "platform-test-");
    AndroidPlatform platform = new AndroidPlatform(tmp.toFile());
    try (InputStream in = Files.newInputStream(Paths.get(args[1]))) {
      AndroidPlatform.terms(in);
    }
    reject(() -> AndroidPlatform.terms(new ByteArrayInputStream(new byte[1])));
    AndroidPlatform.Source never = () -> { throw new AssertionError("unexpected download"); };
    reject(() -> platform.prepare(false, never));
    reject(() -> platform.prepare(true, () -> new ByteArrayInputStream(new byte[6])));
    if (platform.cached() != null) throw new AssertionError();
    AtomicInteger requests = new AtomicInteger();
    AndroidPlatform.Source source = () -> {
      requests.incrementAndGet();
      return Files.newInputStream(Paths.get(args[2]));
    };
    ExecutorService jobs = Executors.newFixedThreadPool(2);
    File file;
    try {
      Future<File> a = jobs.submit(() -> platform.prepare(true, source));
      Future<File> b = jobs.submit(() -> platform.prepare(true, source));
      file = a.get();
      if (!file.equals(b.get()) || requests.get() != 1) throw new AssertionError();
    } finally { jobs.shutdownNow(); }
    AndroidPlatform restarted = new AndroidPlatform(tmp.toFile());
    if (!file.equals(restarted.prepare(true, never))) throw new AssertionError();
    try (RandomAccessFile bad = new RandomAccessFile(file, "rw")) { bad.write(0); }
    if (restarted.cached() != null) throw new AssertionError();
    restarted.prepare(true, source);
    if (requests.get()!=2 || restarted.cached()==null) throw new AssertionError();
    System.out.println("verified license text, denial, truncation, concurrency, restart, repair");
    if (args.length == 4 && args[3].equals("online")) {
      AndroidPlatform.terms();
      System.out.println(new AndroidPlatform(tmp.resolve("live").toFile()).prepare(true));
    }
  }
}
