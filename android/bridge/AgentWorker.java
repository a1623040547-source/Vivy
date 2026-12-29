package app.vivy.android;

import android.net.Uri;
import android.webkit.*;
import java.io.*;
import java.util.*;
import org.json.*;

final class AgentWorker extends WebView {
  final Main host;
  final boolean trial;
  final String entry;
  final String origin;
  final Map<String, String> files = new HashMap<>();

  String fault = "";
  boolean checked;
  private boolean checking;
  private final StringBuilder incoming = new StringBuilder();

  @SuppressWarnings("SetJavaScriptEnabled")
  AgentWorker(Main h, JSONObject src, boolean candidate) throws Exception {
    super(h);
    host = h;
    trial = candidate;
    // The worker runs local scripts only. It never joins the Android view tree.
    entry = "worker";
    origin = "https://agent-" + (trial ? "trial" : "live") + ".vivy.invalid/";
    JSONArray modules = new JSONArray(src.getString("application/worker.json"));
    StringBuilder loader = new StringBuilder();
    if (modules.length() > 48) throw new IOException("Too many modules");
    for (int i = 0; i < modules.length(); i++) {
      String module = modules.getString(i);
      if (!module.matches("(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]+[.]js"))
        throw new IOException("Invalid module path");
      files.put(origin + module, src.getString("application/" + module));
      loader.append("<script defer src='").append(module).append("'></script>");
    }
    files.put(origin + entry, loader.toString());
    WebSettings s = getSettings();
    s.setJavaScriptEnabled(true);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    s.setBlockNetworkLoads(true);
    s.setGeolocationEnabled(false);
    android.webkit.CookieManager.getInstance().setAcceptCookie(false);
    s.setCacheMode(WebSettings.LOAD_NO_CACHE);
    s.setSupportMultipleWindows(true);
    setWebViewClient(
        new WebViewClient() {
          public void onReceivedSslError(
              WebView view, SslErrorHandler handler, android.net.http.SslError error) {
            handler.cancel();
          }

          public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
            return true;
          }

          public WebResourceResponse shouldInterceptRequest(WebView w, WebResourceRequest req) {
            String path = req.getUrl().toString();
            String content = files.get(path);
            String mime = path.endsWith(".js") ? "application/javascript" : "text/html";
            Map<String, String> headers = new HashMap<>();
            headers.put(
                "Content-Security-Policy",
                "default-src 'none'; script-src 'self'; base-uri 'none'; form-action 'none'");
            headers.put("Cache-Control", "no-store");
            return new WebResourceResponse(
                mime,
                "UTF-8",
                content == null ? 404 : 200,
                content == null ? "Missing" : "OK",
                headers,
                new ByteArrayInputStream(
                    (content == null ? "" : content)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
          }

          public void onPageFinished(WebView w, String url) {
            if (!url.equals(origin + entry) || checking || checked || !current()) return;
            checking=true;
            host.frame.postDelayed(
                () -> {
                  if (!current()) return;
                  evaluateJavascript(
                      "(()=>{try{if(typeof window.receive!=='function'||typeof"
                          + " window.iterate!=='function'||window.selfTest()!==true) return 'Agent"
                          + " contract failed';return true}catch(e){return"
                          + " String(e.message).slice(0,180)}})()",
                      v -> {
                        if (!current() || checked) return;
                        checked = true;
                        if (!"true".equals(v) && fault.isEmpty())
                          fault = "Agent startup or self-test failed. " + v;
                        host.health(AgentWorker.this);
                      });
                },
                450);
          }

          @Override public void onReceivedError(WebView w, WebResourceRequest r, WebResourceError error) {
            if (!r.isForMainFrame() || !current() || checked) return;
            checked=true;
            fault="Worker entry failed";
            host.frame.post(() -> host.health(AgentWorker.this));
          }

          public boolean onRenderProcessGone(WebView w, RenderProcessGoneDetail d) {
            if (current()) {
              checked=true;
              fault = "Renderer stopped";
              host.frame.post(() -> host.health(AgentWorker.this));
            }
            return true;
          }
        });
    setWebChromeClient(
        new WebChromeClient() {
          public boolean onConsoleMessage(ConsoleMessage m) {
            if (current() && m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
              fault =
                  "Script error at "
                      + Uri.parse(m.sourceId()).getLastPathSegment()
                      + " line "
                      + m.lineNumber();
              android.util.Log.w("VivyRecovery","Worker error at line "+m.lineNumber());
              if (checked) host.frame.post(() -> host.health(AgentWorker.this));
            }
            return true;
          }

          public boolean onJsPrompt(
              WebView w, String url, String msg, String def, JsPromptResult reply) {
            try {
              if (!current() || !url.equals(origin + entry) || msg.length() > 400000)
                throw new Exception();
              // Frames are scoped to this WebView. Only dispatch a complete JSON
              // object, through the same origin, role and operation checks.
              if (msg.startsWith("+") || msg.startsWith("=")) {
                int colon = msg.indexOf(':');
                if (colon < 2 || colon > 7 || msg.length() > 6100) throw new IOException();
                int position = Integer.parseInt(msg.substring(1, colon));
                boolean more = msg.startsWith("+");
                if (more && position == 0) incoming.setLength(0);
                if (more && incoming.length() != position) throw new IOException();
                incoming.append(msg, colon + 1, msg.length());
                if (incoming.length() > 400000) throw new IOException();
                if (more) {
                  reply.confirm(String.valueOf(incoming.length()));
                  return true;
                }
                if (incoming.length() != position) throw new IOException();
                msg = incoming.toString();
              }
              incoming.setLength(0);
              dispatch(msg, reply);
            } catch (Exception e) {
              incoming.setLength(0);
              reply.confirm("{\"error\":\"Operation denied or invalid\"}");
            }
            return true;
          }

          public boolean onJsAlert(WebView w, String u, String m, JsResult r) {
            r.cancel();
            return true;
          }

          public boolean onJsConfirm(WebView w, String u, String m, JsResult r) {
            r.cancel();
            return true;
          }
        });
  }

  // A JS prompt stays suspended until its one reply. No main-thread waits,
  // and no new request from this worker can overtake an uncommitted edit.
  record Encoded(String value) {}
  interface Work { Result run() throws Exception; }
  // Only invoke actions whose JS caller returns waiting and resumes on an event.
  // Keeping a WebView prompt open here also pauses other rooms in its renderer.
  interface DeviceWait extends Work {}
  interface Result { Object publish() throws Exception; }

  private void dispatch(String input, JsPromptResult reply) {
    int generation = host.generation;
    host.workspace.execute(() -> {
      try {
        JSONObject request = new JSONObject(input);
        host.runOnUiThread(() -> {
          try {
            if (!current() || generation != host.generation) throw new IOException();
            deliver(host.bridge.call(trial,request),generation,reply);
          } catch (Exception ignored) { reject(reply); }
        });
      } catch (Exception ignored) { host.runOnUiThread(() -> reject(reply)); }
    });
  }

  private void deliver(Object result, int generation, JsPromptResult reply) throws Exception {
    if (!(result instanceof Work work)) {
      reply.confirm(result instanceof Encoded e ? e.value() : new JSONObject().put("value",result).toString());
      return;
    }
    if (work instanceof DeviceWait) {
      String job = host.task.getString("taskId");
      AndroidEnvironment.INSTANCE.getWaitExecutor().execute(() -> {
        try {
          if (generation != host.generation) return;
          Result ready = work.run();
          host.runOnUiThread(() -> finishWait(generation, job, ready));
        } catch (Exception failure) {
          host.runOnUiThread(() -> finishWait(generation, job, null));
        }
      });
      // The prompt acknowledges dispatch only. The checked invoke event carries the result.
      reply.confirm("{\"value\":true}");
      return;
    }
    host.workspace.execute(() -> {
      try {
        if (generation != host.generation) throw new IOException();
        Result ready = work.run();
        host.runOnUiThread(() -> {
          try {
            if (!current() || generation != host.generation) throw new IOException();
            deliver(ready.publish(),generation,reply);
          } catch (Exception ignored) { reject(reply); }
        });
      } catch (Exception ignored) { host.runOnUiThread(() -> reject(reply)); }
    });

  }

  private void finishWait(int generation, String job, Result ready) {
    if (!current() || generation != host.generation || !host.running ||
        host.task == null || !job.equals(host.task.optString("taskId"))) return;
    try {
      if (ready != null) {
        ready.publish();
        return;
      }
    } catch (Exception ignored) { /* report only to the still-current caller */ }
    event("operationError", "Device operation failed");
  }

  private void reject(JsPromptResult reply) {
    if (current()) reply.confirm("{\"error\":\"Operation denied or invalid\"}");
    else reply.cancel();
  }

  public boolean trial() { return trial; }
  public boolean checked() { return checked; }
  public String fault() { return fault; }

  public void checkTools(String contract, java.util.function.Consumer<String> done) {
    if (!trial || !current()) throw new IllegalStateException();
    evaluateJavascript(contract, done::accept);
  }

  public boolean current() {
    return this == (trial ? host.probe : host.agent);
  }

  public void start() {
    loadUrl(origin + entry);
    host.frame.postDelayed(
        () -> {
          if (current() && !checked && fault.isEmpty()) {
            // A slow WebView is not evidence of a broken installed revision.
            // A bounded candidate check still needs a terminal result.
            if (!trial) {
              host.startupEvent("worker","waiting");
              android.util.Log.i("VivyLaunch","Worker self-check pending");
              return;
            }
            checked=true;
            fault = "Startup timeout";
            host.health(this);
          }
        },
        8000);
  }

  public void event(String name, Object payload) {
    if (current())
      evaluateJavascript(
          "window.receive?.("
              + JSONObject.quote(name)
              + ","
              + (payload instanceof String ? JSONObject.quote((String) payload) : payload)
              + ")",
          null);
  }
}
