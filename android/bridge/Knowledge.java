package app.vivy.android;

import android.text.Html;
import java.io.*;
import java.net.*;
import java.util.function.Consumer;
import java.util.*;
import javax.net.ssl.SSLException;
import org.json.*;

// Public HTTPS only. No browser session, arbitrary headers, provider
// credentials, cookies or file access. The response crosses the bridge as untrusted data.
final class Knowledge {
  private final Main a;
  private final Map<String, JSONObject> recent = new LinkedHashMap<>();
  private final PublicSource.Backoff backoff = new PublicSource.Backoff();
  private int generation = -1;
  private Socket pending;
  private Consumer<JSONObject> reply;
  private final PublicSource reader = new PublicSource(text ->
      Html.fromHtml(text, Html.FROM_HTML_MODE_COMPACT).toString());

  Knowledge(Main host) {
    a = host;
  }

  void cancel() {
    closeSocket();
    reply = null;
    generation = -1;
    recent.clear();
    backoff.clear();
  }

  void request(JSONObject q) throws Exception {
    if (!a.running || a.busy) throw new IOException();
    request(q, result -> {
      a.busy = false;
      a.agent.event("knowledge", result);
    });
  }

  // A native Skill call already owns the worker's busy flag and its receipt.
  void request(JSONObject q, Consumer<JSONObject> deliver) throws Exception {
    int g = a.generation;
    if (g != generation) {
      cancel();
      generation = g;
    }
    if (reply != null) throw new IOException();
    reply = deliver;
    boolean search = "search".equals(q.optString("action"));
    String query = q.optString("query").trim();
    a.busy = true;
    final URI target;
    final ApiPage page;
    try {
      if (!search && !q.optString("action").matches("read|fetch")) throw new IOException();
      page = new ApiPage(q);
      target = search ? PublicSource.search(query, q.optString("mode"))
          : PublicSource.destination(q.getString("url"));
    } catch (Exception invalid) {
      a.frame.post(
          () ->
              finish(
                  g,
                  PublicSource.error("invalid", "Check query or public HTTPS URL. JSON pointer starts with / or is empty. Use nextOffset with its snapshot for JSON.")));
      return;
    }

    String address = target.toASCIIString();
    String key = (search ? "search " : "read ") + address;
    boolean refresh = q.optBoolean("refresh");
    a.frame.post(
        () -> {
          if (!active(g) || reply != deliver) return;
          JSONObject previous = recent.get(key);
          if (!refresh && previous != null && PublicSource.fresh(previous, System.currentTimeMillis())) {
            a.io.execute(() -> {
              JSONObject result = page.read(previous, true);
              a.runOnUiThread(() -> {
                if (reply == deliver) finish(g,result);
              });
            });
            return;
          }
          JSONObject wait = backoff.check(target, android.os.SystemClock.elapsedRealtime());
          if (wait != null) {
            finish(g, wait);
            return;
          }
          recent.remove(key);
          String requirement = a.task.optString("requirement");
          if (!search && requirement.contains(address) && target.getRawQuery() == null) {
            start(g, key, target, false, page);
            return;
          }
          a.skills.publicRequest(search, search ? query : address, accepted -> {
            if (reply != deliver) return;
            generation = a.generation;
            if (accepted) start(generation, key, target, search, page);
            else finish(generation, PublicSource.error("declined", "User declined the web request. Do not retry."));
          });
        });
  }

  private boolean active(int g) {
    return g == generation && g == a.generation && a.running;
  }

  private void finish(int g, JSONObject result) {
    if (!active(g)) return;
    Consumer<JSONObject> deliver = reply;
    reply = null;
    if (deliver != null) deliver.accept(result);
  }

  private void closeSocket() {
    Socket sock = pending;
    pending = null;
    if (sock != null)
      new Thread(
              () -> {
                try {
                  sock.close();
                } catch (IOException ignored) {
                }
              })
          .start();
  }

  private void start(int g, String key, URI uri, boolean search, ApiPage page) {
    Socket sock = new Socket();
    pending = sock;
    a.frame.postDelayed(
        () -> {
          if (pending != sock) return;
          closeSocket();
          finish(g, PublicSource.error("timeout", "Request timed out. Retry later."));
        },
        20000);
    a.io.execute(
        () -> {
          JSONObject response;
          try (sock) {
            response = reader.fetch(sock, uri, search);
          } catch (Exception failed) {
            response = PublicSource.error(failed instanceof SSLException ? "protected" :
                failed instanceof JSONException ? "unavailable" :
                failed instanceof SocketTimeoutException ? "timeout" : "network",
                "No readable public HTTPS response. Never bypass transport restrictions.");
          }
          JSONObject result = response;
          JSONObject projected = page.read(result, false);
          a.runOnUiThread(
              () -> {
                if (!active(g) || pending != sock) return;
                pending = null;
                backoff.record(uri, result, android.os.SystemClock.elapsedRealtime());
                if (result.optBoolean("ok") && result.optLong("ttlMs") > 0) {
                  if (recent.size() >= 4) recent.remove(recent.keySet().iterator().next());
                  recent.put(key, result);
                }
                finish(g, projected);
              });
        });
  }
}
