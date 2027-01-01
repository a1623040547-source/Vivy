package app.vivy.android;

import java.io.IOException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.json.JSONArray;

/** One optional transport-only addition. Never stored with a checkpoint. */
final class RequestProjection {
  private final BooleanSupplier current;
  private final Consumer<JSONArray> add;

  RequestProjection(BooleanSupplier current,Consumer<JSONArray> add) {
    this.current=current;
    this.add=add;
  }

  private boolean valid() {
    try { return current.getAsBoolean(); }
    catch(RuntimeException unavailable) { return false; }
  }

  void accept(JSONArray input) {
    if(input!=null && valid())add.accept(input);
  }

  private static final class Withdrawn extends IOException {}

  void checkBeforeWrite() throws IOException {
    if(!valid())throw new Withdrawn();
  }

  interface Attempt { byte[] send(RequestProjection projection) throws Exception; }

  static byte[] dispatch(RequestProjection projection,Attempt attempt) throws Exception {
    if(projection!=null && projection.valid()) {
      try { return attempt.send(projection); }
      catch(Withdrawn stale) { /* No body write began. Rebuild once from the original. */ }
    }
    return attempt.send(null);
  }
}
