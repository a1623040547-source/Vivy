package app.vivy.android;

import android.app.Activity;
import android.content.Intent;
import java.io.IOException;
import org.json.*;

// The same binding check applies before rendering and before dispatch.
// A read-only result is sent back to the calling screen, including its preview.
final class Features {
  private final Main host;

  Features(Main host) {
    this.host = host;
  }

  static boolean supports(String name) {
    return "describe".equals(name) || Operations.supports(name);
  }

  Object invoke(String name, JSONObject args) throws Exception {
    return invoke(name, args, false);
  }

  Object invoke(String name, JSONObject args, boolean trial) throws Exception {
    return invoke(name, args, trial, null);
  }

  Object invoke(String name, JSONObject args, boolean trial, String source) throws Exception {
    if ("describe".equals(name))
      return new JSONObject()
          .put("platform", Capability.describe())
          .put("build", host.versions.code);
    if (!Operations.supports(name)) throw new IOException("Unknown feature");
    return Operations.invoke(host, name, args, trial, source);
  }

  // Use request codes 20000 through 29999 for an Android activity result.
  void result(int requestCode, int resultCode, Intent intent) {
    if (resultCode == Activity.RESULT_CANCELED) emit("cancelled", requestCode);
  }

  void emit(String name, Object value) {
    if (host.live != null) host.live.event("native." + name, value);
  }
}
