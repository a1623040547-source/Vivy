package app.vivy.android;

import app.vivy.android.GitHub.Failure;
import java.io.IOException;
import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** A single GitHub call. The same immutable target and payload are used for review and delivery. */
final class GitRest {
  private static final Pattern PRIVATE = Pattern.compile(
      "(?i)token|secret|password|passphrase|cookie|authorization|credential|signature|"
      + "private.?key|api.?key|(?:^|_)key$|^(?:auth|email|headers?|env|download_url|__proto__|constructor|prototype)$");
  private static final Pattern PRIVATE_VALUE = Pattern.compile(
      "(?i)github_pat_|gh[pousr]_|bearer\\s|https?://[^/\\s]+@|[?&][^=& ]*(?:token|key|signature|secret|auth|password)=[^& ]+");
  private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");
  private static final String SUMMARY = "id,number,login,name,full_name,private,visibility,default_branch,"
      + "sha,ref,path,html_url,state,title,type,archived,disabled,created_at,updated_at,total_count,"
      + "owner.login,permissions.push,object.sha,commit.sha,items.id,items.full_name,items.number,items.title";
  private static final String DIAGNOSTIC = "message,errors.field,errors.code,errors.resource,errors.message";

  final String method;
  final String path;
  final String body;
  private final String pick;

  GitRest(JSONObject options, String token) throws Failure {
    GitHub.checkToken(token);
    boolean write = "request".equals(options.optString("action"));
    method = write ? options.optString("method") : "GET";
    if (write ? !method.matches("POST|PUT|PATCH|DELETE") :
        !"query".equals(options.optString("action")) || options.has("body") || options.has("method"))
      throw new Failure("invalid");
    path = options.optString("path");
    if (path.length() > 2048 || !path.startsWith("/") || path.startsWith("//") ||
        path.contains("\\") || path.contains("#")) throw new Failure("invalid");
    URI url;
    try { url = URI.create(path); } catch (Exception bad) { throw new Failure("invalid"); }
    String decoded = url.getPath();
    if (url.isAbsolute() || url.getRawAuthority() != null || decoded.contains("//")
        || decoded.contains("\\") || CONTROL.matcher(decoded).find()
        || decoded.matches("(?:.*/)?[.]{1,2}(?:/.*)?"))
      throw new Failure("invalid");
    String query = url.getQuery();
    if (query != null && (CONTROL.matcher(query).find() || PRIVATE_VALUE.matcher("?" + query).find()))
      throw new Failure("invalid");
    GitFiles.publicText(decoded + "\n" + query, token);
    pick = options.optString("pick").trim();
    if (!pick.isEmpty()) {
      String[] paths = pick.split(",", -1);
      if (paths.length > 24) throw new Failure("invalid");
      for (String field : paths) {
        if (!field.trim().matches("[a-zA-Z0-9_-]{1,64}(?:\\.[a-zA-Z0-9_-]{1,64}){0,5}"))
          throw new Failure("invalid");
      }
    }
    Object payload = options.opt("body");
    if (payload != null && !(payload instanceof JSONObject || payload instanceof JSONArray))
      throw new Failure("invalid");
    body = payload == null ? "" : payload.toString();
    if (body == null || body.length() > 16384) throw new Failure("too_large");
    GitFiles.publicText(path + "\n" + body, token);
    if (PRIVATE_VALUE.matcher(body).find() || CONTROL.matcher(body).find()) throw new Failure("private_file");
  }

  JSONObject send(String token) {
    boolean write = !"GET".equals(method);
    HttpsURLConnection c = null;
    int status = 0;
    try {
      c = GitHub.open(method, path, token);
      if (!body.isEmpty()) GitHub.write(c, body);
      status = c.getResponseCode();
      if (status < 200 || status >= 300) {
        Failure failure = GitHub.problem(c, status, write);
        JSONObject result = GitHub.error(write && (status < 0 || status >= 500) ? "unconfirmed" : failure.code, status);
        if (status >= 400 && status < 500) {
          try {
            Object problem = GitHub.read(c.getErrorStream(), 32768);
            if (problem instanceof JSONObject) new Fields(token, DIAGNOSTIC).attach(result, problem);
          } catch (Exception ignored) {
            // Failure codes survive an empty or non-JSON error response.
          }
        }
        return result;
      }
      JSONObject result = new JSONObject().put("ok", true).put("http", status)
          .put("more", GitHub.more(c)).put("truncated", false);
      if (write) {
        String id = c.getHeaderField("X-GitHub-Request-Id");
        if (id == null || !id.matches("[a-fA-F0-9:]{4,96}") || id.contains(token))
          id = UUID.randomUUID().toString();
        result.put("status", "accepted").put("id", id.replace(':', '-')).put("verified", true);
      }
      if (status == 204 || status == 205 || c.getContentLength() == 0) return result;
      try {
        Object value = GitHub.read(c.getInputStream(), 1024 * 1024);
        if (!(value instanceof JSONObject || value instanceof JSONArray)) throw new Failure("unsupported");
        String fields = pick.isEmpty() ? SUMMARY : pick;
        if (pick.isEmpty() && path.equals("/") && value instanceof JSONObject)
          fields = rootFields((JSONObject) value);
        new Fields(token, fields).attach(result, value);
      } catch (Exception invalid) {
        if (!write) return GitHub.error(invalid instanceof Failure ? invalid.getMessage() : "api", status);
        result.put("truncated", true);
      }
      return result;
    } catch (Failure problem) {
      return GitHub.error(problem.code, problem.http);
    } catch (Exception unavailable) {
      return GitHub.error(write ? "unconfirmed" : unavailable instanceof IOException ? "network" : "api", status);
    } finally {
      if (c != null) c.disconnect();
    }
  }

  private static String rootFields(JSONObject index) {
    List<String> templates = new ArrayList<>();
    for (Iterator<String> it = index.keys(); it.hasNext(); ) {
      String key = it.next();
      if (key.endsWith("_url") && index.optString(key).startsWith("https://api.github.com/"))
        templates.add(key);
    }
    return String.join(",", templates);
  }

  private static final class Fields {
    private final Set<String> selected = new HashSet<>();
    private final Set<String> parents = new HashSet<>();
    private final String token;
    private int remaining = 7600;
    private boolean shortened;

    Fields(String token, String pick) {
      this.token = token;
      for (String field : pick.split(",")) {
        String name = field.trim();
        selected.add(name);
        for (int i = name.indexOf('.'); i > 0; i = name.indexOf('.', i + 1))
          parents.add(name.substring(0, i));
      }
    }

    void attach(JSONObject envelope, Object input) throws Exception {
      Object result = filter(input, "", 0, false);
      if (result != null && result.toString().length() <= 8192) envelope.put("data", result);
      else shortened = true;
      envelope.put("truncated", shortened);
    }

    private boolean spend(int count) {
      if (count > remaining) { shortened = true; return false; }
      remaining -= count;
      return true;
    }

    private Object filter(Object value, String path, int depth, boolean subtree) throws Exception {
      if (depth > 8 || !spend(3)) { shortened = true; return null; }
      if (value instanceof JSONArray) {
        JSONArray values = (JSONArray) value, out = new JSONArray();
        for (int i = 0; i < values.length(); i++) {
          if (i == 100 || remaining < 32) { shortened = true; break; }
          Object item = filter(values.get(i), path, depth + 1, subtree);
          if (item != null) out.put(item);
        }
        return out;
      }
      if (value instanceof JSONObject) {
        JSONObject source = (JSONObject) value, out = new JSONObject();
        for (Iterator<String> it = source.keys(); it.hasNext(); ) {
          String key = it.next();
          String keyPath = path.isEmpty() ? key : path + "." + key;
          boolean include = subtree || selected.contains(keyPath);
          if (!include && !parents.contains(keyPath)) continue;
          if (!key.matches("[a-zA-Z0-9_-]{1,64}") || key.contains(token)
              || PRIVATE_VALUE.matcher(key).find() || PRIVATE.matcher(key).find()) continue;
          if (!spend(key.length() + 4)) break;
          Object item = filter(source.get(key), keyPath, depth + 1, include);
          if (item != null) out.put(key, item);
        }
        return out;
      }
      if (!subtree) return null;
      if (value instanceof String) {
        String s = (String) value;
        try { GitFiles.publicText(s, token); } catch (Failure unsafe) { return null; }
        if (PRIVATE_VALUE.matcher(s).find()) return null;
        if (s.length() > 1600) { s = s.substring(0, 1600); shortened = true; }
        return spend(JSONObject.quote(s).length()) ? s : null;
      }
      return spend(value.toString().length()) ? value : null;
    }
  }
}
