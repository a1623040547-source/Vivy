package app.vivy.android;

import java.util.function.Consumer;
import org.json.JSONObject;

/** One live or candidate loop. The Android host owns IPC, grants and turn persistence. */
interface AgentRuntime {
  interface Factory {
    AgentRuntime create(Main host, JSONObject source, boolean trial) throws Exception;
  }
  boolean current();
  boolean trial();
  boolean checked();
  String fault();
  void start();
  void event(String name, Object payload);
  void checkTools(String contract, Consumer<String> done);
  void destroy();
}
