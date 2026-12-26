package app.vivy.android;

import android.content.Context;
import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.*;
import org.json.*;

final class Gateway {
  private static final String DEEPSEEK_URL = "https://api.deepseek.com/chat/completions";
  private static final String DEEPSEEK_MODEL = "deepseek-flash";
  final Context context;
  volatile HttpsURLConnection connection;
  volatile boolean cancelled;

  Gateway(Context c) {
    context = c;
  }

  // The encrypted connection is scoped to one live turn. It never enters a checkpoint.
  private volatile String pinned;
  private volatile long epoch;

  private long epoch() {
    return context.getSharedPreferences("vault",0).getLong("disconnectEpoch",0);
  }

  void beginTurn() {
    epoch=epoch();
    pinned=defaultRevision();
  }

  void join(Gateway source) {
    epoch=source.epoch;
    pinned=source.pinned;
  }

  Gateway transport() {
    Gateway scoped=new Gateway(context.getApplicationContext());
    scoped.join(this);
    return scoped;
  }

  void endTurn() {
    pinned=null;
  }

  private Key key() throws Exception {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    if (ks.containsAlias("vivy")) return ks.getKey("vivy", null);
    KeyGenerator g = KeyGenerator.getInstance("AES", "AndroidKeyStore");
    g.init(
        new KeyGenParameterSpec.Builder(
                "vivy", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
    return g.generateKey();
  }

  void configure(String endpoint, String token, String model, String pin)
      throws Exception {
    if (endpoint.isEmpty()) {
      endpoint = DEEPSEEK_URL;
      model = DEEPSEEK_MODEL;
    }
    URL u = new URL(endpoint);
    if (!"https".equals(u.getProtocol())
        || u.getHost().isEmpty()
        || u.getUserInfo() != null
        || u.getQuery() != null
        || u.getRef() != null)
      throw new IOException("Enter a full HTTPS URL without credentials or query");
    if (!pin.isEmpty() && !pin.matches("[0-9a-fA-F]{64}"))
      throw new IOException("Use a SHA-256 certificate fingerprint");
    if (token.isEmpty()) throw new IOException("A credential is required");
    JSONObject obj =
        new JSONObject()
            .put("url", endpoint)
            .put("token", token)
            .put("model", model)
            .put("pin", pin);
    storeSelection(defaultRevision(), seal(obj));
  }

  void disconnect() {
    context.getSharedPreferences("vault", 0).edit().remove("model")
        .putLong("disconnectEpoch",epoch()+1).apply();
  }

  private String seal(JSONObject obj) throws Exception {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, key());
    return encode(c.getIV()) + "." + encode(c.doFinal(obj.toString().getBytes("UTF-8")));
  }

  // The encrypted record is also an opaque revision. No credentials are returned
  // to the worker and switching never accepts an endpoint, token or certificate.
  String modelRevision() {
    String snapshot=pinned;
    if (snapshot==null) return defaultRevision();
    return epoch==epoch() ? snapshot : "";
  }

  private String defaultRevision() {
    return context.getSharedPreferences("vault", 0).getString("model", "");
  }

  static String modelId(JSONObject cfg) {
    String id = cfg.optString("model");
    return cfg.optString("url").isEmpty() && id.isEmpty() ? "gemini-flash-latest" : id;
  }

  String prepareSelection(JSONObject cfg, String target) throws Exception {
    JSONObject selected = new JSONObject(cfg.toString());
    selected
        .put("previousModel", modelId(cfg))
        .put("model", target)
        .put("verifiedAt", System.currentTimeMillis());
    return seal(selected);
  }

  void activateSelection(String expected, String prepared) throws IOException {
    if (!expected.equals(modelRevision())) throw new IOException("Changed connection");
    storeSelection(expected,prepared);
    if (pinned!=null) pinned=prepared;
  }

  private void storeSelection(String expected,String prepared) throws IOException {
    if (!expected.equals(defaultRevision())) throw new IOException("Changed connection");
    android.content.SharedPreferences prefs = context.getSharedPreferences("vault", 0);
    if (!prefs.edit().putString("model", prepared).commit()) {
      prefs.edit().putString("model", expected).apply();
      throw new IOException("Could not persist selection");
    }
  }

  static String encode(byte[] a) {
    return Base64.encodeToString(a, Base64.NO_WRAP);
  }

  boolean ready() {
    return !modelRevision().isEmpty();
  }

  JSONObject config() throws Exception {
    String[] parts = modelRevision().split("\\.");
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], 0)));
    return new JSONObject(new String(c.doFinal(Base64.decode(parts[1], 0)), "UTF-8"));
  }

  static String hash(byte[] bytes) throws Exception {
    StringBuilder s = new StringBuilder();
    for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
      s.append(String.format(java.util.Locale.US, "%02x", b));
    return s.toString();
  }

  static boolean matches(X509Certificate cert, String pin) {
    try {
      cert.checkValidity();
      return hash(cert.getEncoded()).equalsIgnoreCase(pin);
    } catch (Exception e) {
      return false;
    }
  }

  JSONObject models(JSONObject cfg) throws Exception {
    String endpoint = cfg.getString("url");
    boolean gemini = endpoint.isEmpty();
    String url;
    if (gemini) url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000";
    else {
      URL source = new URL(endpoint);
      if (!source.getProtocol().equals("https")) throw new IOException();
      String path = source.getPath();
      String suffix = "/chat/completions";
      if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
      String prefix =
          path.endsWith(suffix) ? path.substring(0, path.length() - suffix.length()) : "";
      URL catalog = new URL(source, prefix + "/models");
      if (!source.getProtocol().equals(catalog.getProtocol())
          || !source.getHost().equalsIgnoreCase(catalog.getHost())
          || source.getPort() != catalog.getPort()
          || catalog.getUserInfo() != null) throw new IOException();
      url = catalog.toString();
    }
    return new JSONObject(new String(exchange(url, cfg, null, gemini), "UTF-8"));
  }

  private byte[] exchange(String url, JSONObject cfg, JSONObject obj, boolean gemini)
      throws Exception {
    HttpsURLConnection h = (HttpsURLConnection) new URL(url).openConnection();
    connection = h;
    try {
      if (cancelled) throw new InterruptedIOException();
      String pin = cfg.getString("pin");
      if (!pin.isEmpty()) {
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(
            null,
            new TrustManager[] {
              new X509TrustManager() {
                public X509Certificate[] getAcceptedIssuers() {
                  return new X509Certificate[0];
                }

                public void checkClientTrusted(X509Certificate[] a, String b)
                    throws java.security.cert.CertificateException {
                  throw new java.security.cert.CertificateException();
                }

                public void checkServerTrusted(X509Certificate[] a, String b)
                    throws java.security.cert.CertificateException {
                  if (a.length == 0 || !matches(a[0], pin))
                    throw new java.security.cert.CertificateException();
                }
              }
            },
            null);
        h.setSSLSocketFactory(tls.getSocketFactory());
      }
      h.setConnectTimeout(15000);
      h.setReadTimeout(60000);
      h.setInstanceFollowRedirects(false);
      h.setUseCaches(false);
      h.setRequestMethod(obj == null ? "GET" : "POST");
      h.setDoOutput(obj != null);
      if (obj != null) h.setRequestProperty("Content-Type", "application/json");
      h.setRequestProperty(
          gemini ? "x-goog-api-key" : "Authorization",
          (gemini ? "" : "Bearer ") + cfg.getString("token"));
      if (obj != null)
        try (OutputStream out = h.getOutputStream()) {
          if (cancelled) throw new InterruptedIOException();
          out.write(obj.toString().getBytes("UTF-8"));
        }
      int status = h.getResponseCode();
      if (status != 200) {
        if (obj == null) throw new IOException("Service returned HTTP " + status);
        String reason = "";
        if (status == 400 || status == 422) {
          try (InputStream error = h.getErrorStream()) {
            byte[] sample = new byte[8192];
            int n = 0;
            while (error != null && n < sample.length) {
              int count = error.read(sample, n, sample.length - n);
              if (count <= 0) break;
              n += count;
            }
            reason = new String(sample, 0, n, "UTF-8");
          } catch (IOException ignored) {
          }
        }
        throw ModelFailure.service(status, reason, h.getHeaderField("Retry-After"));
      }
      try (InputStream in = h.getInputStream()) {
        if (obj != null
            && String.valueOf(h.getContentType())
                .toLowerCase(java.util.Locale.ROOT)
                .startsWith("text/event-stream")) {
          InputStream bounded =
              new FilterInputStream(in) {
                int left = 512000;

                @Override
                public int read(byte[] buffer, int offset, int len) throws IOException {
                  int n = super.read(buffer, offset, Math.min(len, left + 1));
                  if (n > left) throw new ModelFailure("response_limit");
                  if (n > 0) left -= n;
                  return n;
                }
              };
          return ModelAdapter.stream(bounded, gemini).toString().getBytes("UTF-8");
        }
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = in.read(chunk)) != -1) {
          if (buf.size() + count > 512000) {
            if (obj != null) throw new ModelFailure("response_limit");
            throw new IOException("Response too large");
          }
          buf.write(chunk, 0, count);
        }
        return buf.toByteArray();
      }
    } finally {
      connection = null;
      h.disconnect();
    }
  }

  PromptCache promptCache() throws Exception {
    JSONObject cfg = config();
    return new PromptCache(cfg.getString("url"), modelId(cfg));
  }

  static final class Reply {
    final JSONObject action, usage;
    String commentary = "";

    Reply(JSONObject action, JSONObject usage) {
      this.action = action;
      this.usage = usage;
    }
  }

  private String observation = "";
  Reply decide(String result, Object prompt, PromptCache cache, Images.Attachment image, String revision)
      throws Exception {
    JSONObject cfg = config();
    observation = result;
    if (!revision.equals(modelRevision())) throw new ModelFailure("changed");
    return complete(cfg, modelId(cfg), prompt, cache, image, false);
  }

  void probe(JSONObject cfg, String model, PromptCache profile) throws Exception {
    String prompt =
        "Vivy model check. Return only this JSON object: {\"op\":\"answer\",\"text\":\"OK\"}";
    Reply result = complete(cfg, model, prompt, profile, null, true);
    if (!result.action.optString("op").matches("answer|chat")
        || result.action.optString("text").trim().isEmpty())
      throw new JSONException("Invalid model probe");
  }

  private Reply complete(
      JSONObject cfg,
      String model,
      Object prompt,
      PromptCache cache,
      Images.Attachment image,
      boolean probe)
      throws Exception {
    JSONObject r = completion(cfg, model, prompt, cache, image, probe, true);
    if (!probe && !cache.family.equals("gemini")) {
      Reply reply=new Reply(cache.dialogue.decision(r,cfg.getString("token")), PromptCache.usage(r));
      reply.commentary=cache.dialogue.commentary;
      return reply;
    }
    String content = ModelAdapter.content(cache.family, r);
    JSONObject action = ModelAdapter.action(content.replace(cfg.getString("token"), "[redacted]"));
    Reply reply = new Reply(action, PromptCache.usage(r));
    if (!probe && action.opt("commentary") instanceof String visible)
      reply.commentary = visible;
    return reply;
  }

  // Ordinary module calls return provider text, independent of the agent protocol.
  String requestText(String revision, String prompt, Images.Attachment image) throws Exception {
    JSONObject cfg = config();
    if (!revision.equals(modelRevision())) throw new IOException("Changed connection");
    String model = modelId(cfg);
    PromptCache cache = new PromptCache(cfg.getString("url"), model);
    JSONObject result = completion(cfg, model, prompt, cache, image, false, false);
    return ModelAdapter.content(cache.family, result).replace(cfg.getString("token"), "[redacted]");
  }

  private JSONObject completion(
      JSONObject cfg,
      String model,
      Object prompt,
      PromptCache cache,
      Images.Attachment image,
      boolean probe,
      boolean decision)
      throws Exception {
    String url = cfg.getString("url");
    // Only legacy Gemini records lack a URL. Never forward those keys to another provider.
    boolean gemini = url.isEmpty();
    JSONObject body = new JSONObject();
    if (gemini) {
      if (model.isEmpty()) model = "gemini-flash-latest";
      if (!model.matches("[a-zA-Z0-9._-]+")) throw new IOException("Invalid model name");
      url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
    } else body.put("model", model);
    cache.encode(body, prompt);
    if (!decision && gemini) body.remove("generationConfig");
    boolean tools = decision && !probe && !gemini;
    if (tools) {
      cache.dialogue.encode(body, observation);
      if ("openai".equals(cache.family)) body.put("parallel_tool_calls",false);
    }
    if (decision && !tools && DEEPSEEK_URL.equals(url)) {
      body.put("response_format", new JSONObject().put("type", "json_object"));
      body.put("thinking", new JSONObject().put("type", "disabled"));
    }
    if (probe) {
      if (gemini) body.getJSONObject("generationConfig").put("maxOutputTokens", 256);
      else body.put(cache.family.equals("openai") ? "max_completion_tokens" : "max_tokens", 256);
    }
    if (image != null) image.attach(body, cache.family);
    return ModelAdapter.response(exchange(url, cfg, body, gemini), gemini);
  }
}
