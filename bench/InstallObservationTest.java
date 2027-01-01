package app.vivy.android;

import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import static app.vivy.android.InstallObservation.Result.*;

/** A synthetic terminal callback wins between the installer query and conditional journal write. */
final class InstallObservationTest {
  private static String read(Path file) {
    try { return Files.readString(file); }
    catch (IOException error) { throw new AssertionError(error); }
  }

  private static boolean save(Path file, String result) {
    if (!AppIdentity.acceptsInstallResult(17, 17, read(file), result)) return false;
    try { Files.writeString(file, result); return true; }
    catch (IOException error) { throw new AssertionError(error); }
  }

  public static void main(String[] args) throws Exception {
    Path journal = Path.of(args[0]);
    Runnable[] wake = new Runnable[1];
    long[] now = {0}, due = {0};
    InstallObservation watch = new InstallObservation((callback, delay) -> {
      wake[0] = callback;
      due[0] = now[0] + delay;
    });
    for (String result : new String[]{"installed", "cancelled", "failed"}) {
      Files.writeString(journal, "confirming");
      int[] attempts = {0};
      Runnable recheck = () -> {
        attempts[0]++;
        var action = InstallObservation.inspect(read(journal), true, () -> {
          if (!save(journal, result)) throw new AssertionError("terminal callback lost");
          return false;
        }, unused -> { throw new AssertionError("extra observation"); },
        () -> save(journal, "interrupted"));
        if (action != IGNORE) throw new AssertionError("double consumption");
      };
      var first = InstallObservation.inspect(read(journal), false, () -> false,
          missing -> watch.schedule(missing, () -> true, recheck),
          () -> { throw new AssertionError("premature interruption"); });
      assert first == WAIT && due[0] - now[0] == 1000;
      now[0] = due[0];
      wake[0].run();
      wake[0].run();
      assert attempts[0] == 1 && result.equals(read(journal));
    }
    watch.schedule(false, () -> true, () -> { throw new AssertionError("obsolete owner"); });
    assert due[0] - now[0] == 5000;
    Runnable previous = wake[0];
    watch.schedule(true, () -> false, () -> { throw new AssertionError("lost foreground"); });
    previous.run();
    wake[0].run();
    System.out.println("PASS 3 terminal races, duplicate delivery, 1s/5s delay, supersession and lost foreground");
  }
}
