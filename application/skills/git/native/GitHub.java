package app.vivy.android;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Native-only GitHub transport. The endpoint never comes from a web page or a model response. */
final class GitHub {
  static final class Failure extends Exception {
    final String code;
    final int http;

    Failure(String code) {
      this(code, 0);
    }

    Failure(String code, int http) {
      super(code);
      this.code = code;
      this.http = http;
    }
  }

  private final String repository, token;
  private boolean nextPage;

  GitHub(String repository, String token) {
    this.repository = repository;
    this.token = token;
  }

  static String path(String value) throws UnsupportedEncodingException {
    return URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("%2F", "/");
  }

  static void checkToken(String token) throws Failure {
    if (token == null || !token.matches("[a-zA-Z0-9._~-]{8,1024}")) throw new Failure("auth");
  }

  static boolean validName(String repo) {
    return repo.matches("[a-zA-Z0-9][a-zA-Z0-9-]{0,38}/[a-zA-Z0-9_.-]{1,100}")
        && !repo.endsWith("/.") && !repo.endsWith("/..");
  }

  static JSONObject repositories(String token, int page) throws Exception {
    checkToken(token);
    GitHub api = new GitHub(null, token);
    JSONArray entries = (JSONArray) api.request("GET",
        "/user/repos?sort=full_name&direction=asc&per_page=100&page=" + page, null);
    return new JSONObject().put("items", entries).put("more", api.nextPage);
  }

  JSONObject get(String route) throws Exception {
    return (JSONObject) request("GET", route, null);
  }

  boolean empty() throws Exception {
    return ((JSONArray) request("GET", "/branches?per_page=1", null)).length() == 0;
  }

  JSONObject send(String method, String route, JSONObject body) throws Exception {
    return (JSONObject) request(method, route, body);
  }

  private Object request(String method, String route, JSONObject body) throws Exception {
    String base = repository == null ? "" : "/repos/" + repository;
    HttpsURLConnection c = open(method, base + route, token);
    try {
      if (body != null) write(c, body.toString());
      int status = c.getResponseCode();
      if (status != 200 && status != 201) throw problem(c, status, body != null);
      if (repository == null) nextPage = more(c);
      return read(c.getInputStream(), 8 * 1024 * 1024);
    } finally {
      c.disconnect();
    }
  }

  static HttpsURLConnection open(String method, String route, String token) throws Exception {
    if (Thread.currentThread().isInterrupted()) throw new Failure("network");
    checkToken(token);
    URL url = new URL("https://api.github.com" + route);
    if (!"api.github.com".equals(url.getHost()) || url.getUserInfo() != null || url.getPort() != -1)
      throw new Failure("invalid");
    HttpsURLConnection c = (HttpsURLConnection) url.openConnection();
    c.setInstanceFollowRedirects(false);
    c.setUseCaches(false);
    c.setConnectTimeout(15000);
    c.setReadTimeout(45000);
    c.setRequestMethod(method);
    c.setRequestProperty("User-Agent", "Vivy-Android");
    c.setRequestProperty("Accept", "application/vnd.github+json");
    c.setRequestProperty("X-GitHub-Api-Version", "2026-03-10");
    c.setRequestProperty("Authorization", "Bearer " + token);
    return c;
  }

  static void write(HttpsURLConnection c, String body) throws IOException {
    byte[] data = body.getBytes(StandardCharsets.UTF_8);
    c.setDoOutput(true);
    c.setFixedLengthStreamingMode(data.length);
    c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
    try (OutputStream out = c.getOutputStream()) {
      out.write(data);
    }
  }

  static boolean more(HttpsURLConnection c) {
    String link = c.getHeaderField("Link");
    return link != null && link.contains("rel=\"next\"");
  }

  static Object read(InputStream stream, int limit) throws Exception {
    try (InputStream in = stream) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buf = new byte[16384];
      for (int n; (n = in.read(buf)) >= 0; ) {
        if (bytes.size() + n > limit) throw new Failure("too_large");
        bytes.write(buf, 0, n);
      }
      return new JSONTokener(bytes.toString("UTF-8")).nextValue();
    }
  }

  static JSONObject error(String code, int status) {
    try {
      return new JSONObject().put("ok", false).put("code", code).put("http", Math.max(0, status));
    } catch (JSONException impossible) {
      throw new IllegalStateException();
    }
  }

  static Failure problem(HttpsURLConnection c, int status, boolean write) {
    if (status >= 300 && status < 400) return new Failure("redirect", status);
    if (status == 401) return new Failure("auth", status);
    if (status == 404) return new Failure("not_found", status);
    if (status == 429 || status == 403 && ("0".equals(c.getHeaderField("X-RateLimit-Remaining"))
        || c.getHeaderField("Retry-After") != null)) return new Failure("rate_limit", status);
    if (status == 403) return new Failure(write ? "protected" : "denied", status);
    if (status == 409 || status == 422) return new Failure("conflict", status);
    if (status == 413) return new Failure("too_large", status);
    return new Failure("api", status);
  }
}
