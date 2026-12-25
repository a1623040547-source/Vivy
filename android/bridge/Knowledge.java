package app.vivy.android;

import android.text.Html;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.*;
import org.json.*;

// Public, user-approved HTTPS only. No browser session, arbitrary headers, provider
// credentials, cookies or file access. The response crosses the bridge as untrusted data.
final class Knowledge {
  private static final int MAX_BYTES = 384 * 1024, MAX_TEXT = 12000;
  private static final Pattern RESULT =
      Pattern.compile(
          "(?is)<a"
              + " [^>]{0,256}?href=[\"']([^\"']{1,3000})[\"'][^>]{0,150}class=[\"']result-link[\"'][^>]*>(.{1,1200}?)</a>");
  private static final Pattern SNIPPET =
      Pattern.compile("(?is)<td class=[\"']result-snippet[\"'][^>]*>(.{1,3000}?)</td>");
  private final Main a;
  private final Map<String, JSONObject> recent = new LinkedHashMap<>();
  private int generation = -1;
  private Socket pending;

  Knowledge(Main host) {
    a = host;
  }

  void cancel() {
    closeSocket();
    generation = -1;
    recent.clear();
  }

  void request(JSONObject q) throws Exception {
    if (!a.running || a.busy) throw new IOException();
    int g = a.generation;
    if (g != generation) {
      cancel();
      generation = g;
    }
    boolean search = "search".equals(q.optString("action"));
    String query = q.optString("query").trim();
    a.busy = true;
    final URI target;
    try {
      if (!search && !"read".equals(q.optString("action"))) throw new IOException();
      if (search
          && (query.isEmpty() || query.length() > 240 || query.matches("(?s).*[\\p{Cc}\\p{Cf}].*")))
        throw new IOException();
      target =
          destination(
              search
                  ? "https://lite.duckduckgo.com/lite/?q=" + URLEncoder.encode(query, "UTF-8")
                  : q.getString("url"));
    } catch (Exception invalid) {
      a.frame.post(
          () ->
              finish(
                  g,
                  error("Use a short search query or a public HTTPS page with no credentials.")));
      return;
    }

    String address = target.toASCIIString();
    String key = (search ? "search " : "read ") + address;
    boolean refresh = q.optBoolean("refresh");
    a.frame.post(
        () -> {
          if (!active(g)) return;
          JSONObject previous = recent.get(key);
          if (!refresh && previous != null) {
            try {
              finish(g, previous.put("cached", true));
            } catch (JSONException ignored) {
              finish(g, error("Cached page unavailable."));
            }
            return;
          }
          String requirement = a.task.optString("requirement");
          if (!search && requirement.contains(address) && target.getRawQuery() == null) {
            start(g, key, target, false);
            return;
          }
          a.skills.publicRequest(search, search ? query : address, accepted -> {
            generation = a.generation;
            if (accepted) start(generation, key, target, search);
            else finish(generation, error("User declined the web request. Do not retry."));
          });
        });
  }

  private boolean active(int g) {
    return g == generation && g == a.generation && a.running;
  }

  private void finish(int g, JSONObject result) {
    if (!active(g)) return;
    a.busy = false;
    a.agent.event("knowledge", result);
  }

  private static JSONObject error(String reason) {
    try {
      return new JSONObject().put("ok", false).put("error", reason);
    } catch (JSONException impossible) {
      throw new IllegalStateException(impossible);
    }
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

  private void start(int g, String key, URI uri, boolean search) {
    Socket sock = new Socket();
    pending = sock;
    a.frame.postDelayed(
        () -> {
          if (pending != sock) return;
          closeSocket();
          finish(g, error("Web request timed out."));
        },
        20000);
    a.io.execute(
        () -> {
          JSONObject response;
          try (sock) {
            response = fetch(sock, uri, search);
          } catch (Exception failed) {
            response =
                error(
                    "Could not read a public HTTPS text response. Private addresses, redirects and"
                        + " oversized pages are blocked.");
          }
          JSONObject result = response;
          a.runOnUiThread(
              () -> {
                if (!active(g) || pending != sock) return;
                pending = null;
                if (result.optBoolean("ok")) {
                  if (recent.size() >= 4) recent.remove(recent.keySet().iterator().next());
                  recent.put(key, result);
                }
                finish(g, result);
              });
        });
  }

  private static URI destination(String value) throws Exception {
    if (value.length() > 2048) throw new IOException();
    URI uri = new URI(value);
    String host = uri.getHost();
    if (!"https".equalsIgnoreCase(uri.getScheme())
        || host == null
        || uri.getUserInfo() != null
        || uri.getFragment() != null
        || (uri.getPort() != -1 && uri.getPort() != 443)
        || !host.matches("[a-zA-Z0-9.-]+\\.[A-Za-z]{2,63}")
        || host.length() > 253
        || host.toLowerCase(Locale.ROOT)
            .matches(
                ".*\\.(local|lan|localdomain|home|localhost|invalid|test|internal|onion|arpa)"))
      throw new IOException();
    if (uri.toASCIIString().length() > 2048) throw new IOException();
    return new URI(uri.toASCIIString());
  }

  private static boolean isPublic(InetAddress ip) {
    if (ip.isAnyLocalAddress()
        || ip.isLoopbackAddress()
        || ip.isLinkLocalAddress()
        || ip.isSiteLocalAddress()
        || ip.isMulticastAddress()) return false;
    byte[] bytes = ip.getAddress();
    int x = bytes[0] & 255, y = bytes[1] & 255, z = bytes[2] & 255;
    if (bytes.length == 4)
      return x > 0
          && x < 224
          && !(x == 100 && y >= 64 && y <= 127)
          && !(x == 192 && (y == 0 || y == 88 && z == 99))
          && !(x == 198 && (y == 18 || y == 19 || y == 51 && z == 100))
          && !(x == 203 && y == 0 && z == 113);
    // Global unicast only. Exclude transition mechanisms and documentation space.
    return (x & 224) == 32
        && !(x == 32 && y == 2)
        && !(x == 32 && y == 1 && (z < 2 || z == 13 && (bytes[3] & 255) == 184))
        && !(x == 63 && y == 255 && z < 16);
  }

  private static JSONObject fetch(Socket sock, URI uri, boolean search) throws Exception {
    String host = uri.getHost();
    InetAddress[] ips = InetAddress.getAllByName(host);
    for (InetAddress ip : ips) if (!isPublic(ip)) throw new IOException();
    // Connect directly to the checked address to prevent a second DNS lookup.
    sock.connect(new InetSocketAddress(ips[0], 443), 6000);
    sock.setSoTimeout(8000);
    SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
    try (SSLSocket tls = (SSLSocket) factory.createSocket(sock, host, 443, true)) {
      SSLParameters parameters = tls.getSSLParameters();
      parameters.setEndpointIdentificationAlgorithm("HTTPS");
      parameters.setServerNames(Collections.singletonList(new SNIHostName(host)));
      tls.setSSLParameters(parameters);
      tls.startHandshake();
      String path = uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
      if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
      String request =
          "GET "
              + path
              + " HTTP/1.1\r\nHost: "
              + host
              + "\r\nUser-Agent: Vivy/1.0 (Android; public documentation reader)\r\n"
              + "Accept-Encoding: identity\r\nConnection: close\r\n\r\n";
      tls.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
      tls.getOutputStream().flush();
      return parse(new BufferedInputStream(tls.getInputStream()), uri, search);
    }
  }

  private static String line(InputStream in) throws IOException {
    StringBuilder s = new StringBuilder();
    for (int i = 0; i < 8192; i++) {
      int b = in.read();
      if (b < 0) break;
      if (b == '\n') return s.toString().trim();
      s.append((char) b);
    }
    throw new IOException();
  }

  private static JSONObject parse(InputStream in, URI uri, boolean search) throws Exception {
    String status = line(in);
    if (!status.matches("HTTP/1\\.[01] 200( .*|)"))
      return error(
          "HTTPS fetch failed. Redirects and challenges cannot be followed automatically.");
    boolean chunked = false;
    String type = "";
    int length = -1;
    for (int count = 0; ; ) {
      String header = line(in).toLowerCase(Locale.ROOT);
      if (header.isEmpty()) break;
      if ((count += header.length()) > 32768) throw new IOException();
      if (header.startsWith("content-type:"))
        type = header.substring(13).trim().split(";", 2)[0].trim();
      if (header.startsWith("content-length:")) {
        length = Integer.parseInt(header.substring(15).trim());
        if (length < 0 || length > MAX_BYTES) throw new IOException();
      }
      if (header.startsWith("transfer-encoding:")) {
        if (!header.substring(18).trim().equals("chunked")) throw new IOException();
        chunked = true;
      }
      if (header.startsWith("content-encoding:") && !header.substring(17).trim().equals("identity"))
        throw new IOException();
    }
    if (!type.matches("text/(html|plain|markdown|xml)|application/(json|xml|xhtml\\+xml)"))
      throw new IOException();
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    for (int chunks = 0; ; chunks++) {
      if (chunks >= 4096) throw new IOException();
      int n = chunked ? Integer.parseInt(line(in).split(";", 2)[0], 16) : length;
      if (chunked && n == 0) break;
      if (chunked && (n < 0 || n > MAX_BYTES - bytes.size())) throw new IOException();
      while (n != 0) {
        int len = in.read(buf, 0, n < 0 ? buf.length : Math.min(n, buf.length));
        if (len < 0) {
          if (n > 0) throw new EOFException();
          break;
        }
        if (bytes.size() + len > MAX_BYTES) throw new IOException();
        bytes.write(buf, 0, len);
        if (n > 0) n -= len;
      }
      if (!chunked) break;
      if (!line(in).isEmpty()) throw new IOException();
    }
    String data = bytes.toString("UTF-8");
    JSONObject result =
        new JSONObject()
            .put("ok", true)
            .put("url", uri.toASCIIString())
            .put("untrusted", true)
            .put("fetchedAt", System.currentTimeMillis())
            .put("cached", false);
    if (search) {
      JSONArray rows = searchResults(data);
      if (rows.length() == 0)
        return error("Search returned no readable results. Try an official documentation URL.");
      return result.put("results", rows);
    }
    if (type.contains("html")) {
      int article = data.indexOf("<article");
      int end = data.indexOf("</article>", Math.max(0, article));
      if (article >= 0 && end > article) data = data.substring(article, end);
      data = plain(data);
    }
    if (data.trim().isEmpty()) throw new IOException();
    return result.put("text", clip(data, MAX_TEXT)).put("truncated", data.length() > MAX_TEXT);
  }

  private static String clip(String s, int limit) {
    if (s.length() <= limit) return s;
    return s.substring(0, Character.isHighSurrogate(s.charAt(limit - 1)) ? limit - 1 : limit);
  }

  // Strip markup in one forward pass. A page full of unterminated script tags
  // must not trigger repeated scans of the entire document.
  private static String plain(String html) {
    StringBuilder text = new StringBuilder();
    String skip = null;
    for (int i = 0; i < html.length(); ) {
      int tag = html.indexOf('<', i);
      if (skip == null) text.append(html, i, tag < 0 ? html.length() : tag).append(' ');
      if (tag < 0) break;
      int end = html.indexOf('>', tag + 1);
      if (end < 0) break;
      String name =
          html.substring(tag + 1, Math.min(tag + 12, end))
              .toLowerCase(Locale.ROOT)
              .split("[\\s/]", 2)[0];
      if (skip != null) {
        if (html.regionMatches(true, tag + 1, skip, 0, skip.length())) skip = null;
      } else if (name.equals("script") || name.equals("style") || name.equals("svg")) {
        if (html.charAt(end - 1) != '/') skip = "/" + name;
      }
      i = end + 1;
    }
    return Html.fromHtml(text.toString(), Html.FROM_HTML_MODE_COMPACT)
        .toString()
        .replaceAll("\\s+", " ")
        .trim();
  }

  private static JSONArray searchResults(String data) throws Exception {
    Matcher links = RESULT.matcher(data);
    JSONArray results = new JSONArray();
    while (links.find() && results.length() < 6) {
      String href = links.group(1).replace("&amp;", "&");
      int start = href.indexOf("uddg=");
      if (start >= 0) href = URLDecoder.decode(href.substring(start + 5).split("&", 2)[0], "UTF-8");
      try {
        destination(href);
      } catch (Exception unsafe) {
        continue;
      }
      Matcher snippet =
          SNIPPET.matcher(data).region(links.end(), Math.min(data.length(), links.end() + 3600));
      results.put(
          new JSONObject()
              .put("title", clip(plain(links.group(2)), 170))
              .put("url", href)
              .put("snippet", snippet.find() ? clip(plain(snippet.group(1)), 480) : ""));
    }
    return results;
  }
}
