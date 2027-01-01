package app.vivy.android;

import java.util.function.UnaryOperator;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.*;
import org.json.*;

// Public HTTPS only. No browser session, arbitrary headers, provider
// credentials, cookies or file access. The response crosses the bridge as untrusted data.
final class PublicSource {
  private static final int MAX_BYTES = 384 * 1024, MAX_TEXT = 4000;
  private static final Pattern RESULT =
      Pattern.compile(
          "(?is)<a"
              + " [^>]{0,256}?href=[\"']([^\"']{1,3000})[\"'][^>]{0,150}class=[\"']result-link[\"'][^>]*>(.{1,1200}?)</a>");
  private static final Pattern SNIPPET =
      Pattern.compile("(?is)<td class=[\"']result-snippet[\"'][^>]*>(.{1,3000}?)</td>");
  private final UnaryOperator<String> decode;

  PublicSource(UnaryOperator<String> decode) { this.decode = decode; }

  static JSONObject error(String reason, String next) {
    try {
      return new JSONObject().put("ok", false).put("error", next).put("reason", reason);
    } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
  }

  static URI search(String query, String mode) throws Exception {
    if (query.isEmpty() || query.length() > 240 || query.matches("(?s).*[\\p{Cc}\\p{Cf}].*")
        || sensitive(query)) throw new IOException();
    String q = URLEncoder.encode(query, "UTF-8");
    if (mode.isEmpty()) return destination("https://lite.duckduckgo.com/lite/?q=" + q);
    if (!mode.matches("en|zh")) throw new IOException();
    return destination("https://" + mode + ".wikipedia.org/w/rest.php/v1/search/page?limit=12&q=" + q);
  }

  // Owned by one task on the main thread. Store no query text or response body.
  static final class Backoff {
    private static final class Delay {
      final int http;
      final long until;
      Delay(int http, long until) { this.http = http; this.until = until; }
    }

    private final Map<String, Delay> clocks = new LinkedHashMap<>();

    void clear() { clocks.clear(); }

    private static String key(URI uri) {
      return uri.getHost().toLowerCase(Locale.ROOT);
    }

    void record(URI uri, JSONObject result, long now) {
      int http = result.optInt("http");
      if (http != 429 && http != 503) return;
      long seconds = result.optLong("retryAfterSeconds", http == 429 ? 30 : 0);
      if (seconds <= 0) return;
      String host = key(uri);
      clocks.values().removeIf(delay -> delay.until <= now);
      if (clocks.size() >= 16 && !clocks.containsKey(host))
        clocks.remove(clocks.keySet().iterator().next());
      clocks.put(host, new Delay(http, now + Math.min(seconds, 9999999999L) * 1000L));
    }

    JSONObject check(URI uri, long now) {
      Delay delay = clocks.get(key(uri));
      if (delay == null || delay.until <= now) return null;
      long remaining = delay.until - now;
      try {
        return error(delay.http == 429 ? "rate_limit" : "api",
            "No request sent. Keep the task and wait before retrying this host.")
            .put("http", delay.http).put("stage", "backoff")
            .put("retryAfterSeconds", (remaining + 999) / 1000);
      } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }
  }

  static boolean fresh(JSONObject result, long now) {
    long age = now - result.optLong("fetchedAt");
    return age >= 0 && age < result.optLong("ttlMs");
  }

  static JSONObject page(JSONObject source, int offset, boolean cached) {
    if (!source.optBoolean("ok")) return source;
    try {
      JSONObject out = new JSONObject();
      for (String key : new String[]{"ok","url","untrusted","fetchedAt","type"})
        out.put(key, source.opt(key));
      out.put("cached", cached).put("offset", offset);
      JSONArray rows = source.optJSONArray("results");
      if (rows != null) {
        JSONArray items = new JSONArray();
        if (offset < 0 || offset >= rows.length()) return error("invalid", "Use a returned nextOffset.");
        int end = offset;
        do {
          items.put(rows.get(end++));
        } while (end < rows.length() && end - offset < 4 && items.toString().length() < 2400);
        out.put("results", items);
        if (end < rows.length()) out.put("nextOffset", end);
      } else {
        String text = source.getString("text");
        if (offset < 0 || offset >= text.length() || Character.isLowSurrogate(text.charAt(offset)))
          return error("invalid", "Use a returned nextOffset.");
        int end = Math.min(offset + MAX_TEXT, text.length());
        if (Character.isHighSurrogate(text.charAt(end-1))) end--;
        out.put("text", text.substring(offset, end)).put("truncated", end < text.length());
        if (end < text.length()) out.put("nextOffset", end);
      }
      return out;
    } catch (JSONException bad) { return error("invalid", "Unreadable response."); }
  }

  private static boolean sensitive(String value) {
    return Pattern.compile("(?i)(?:^|[?&;\\s/])(?:[a-z0-9_-]*(?:token|key|secret|password|passwd|signature|credential|auth)|code|sig)\\s*[:=]|\\bbearer\\s+\\S+|\\bsk-[a-z0-9_-]{16,}")
        .matcher(value).find();
  }

  static URI destination(String value) throws Exception {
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
    if (sensitive(uri.getPath()) || uri.getQuery() != null && sensitive(uri.getQuery()))
      throw new IOException();
    if (uri.toASCIIString().length() > 2048) throw new IOException();
    return new URI(uri.toASCIIString());
  }

  static boolean isPublic(InetAddress ip) {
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

  // Reserved answers can also come from synthetic DNS. They never prove that
  // the upstream is public. Do not switch resolvers, follow links or try a proxy.
  static JSONObject addressFailure(InetAddress[] ips) throws JSONException {
    boolean reserved = false;
    for (InetAddress ip : ips) {
      if (isPublic(ip)) continue;
      byte[] b = ip.getAddress();
      if (b.length == 4 && (b[0] & 255) == 198 && (b[1] & 254) == 18) {
        reserved = true;
        continue;
      }
      return error("protected", "DNS returned a non-public address. No request was sent.")
          .put("stage", "dns").put("detail", "non_public_address");
    }
    if (reserved)
      return error("protected", "DNS returned a reserved address. No request was sent. "
          + "Keep the original task. Retry only after public resolution is available.")
          .put("stage", "dns").put("detail", "reserved_benchmark_address");
    return null;
  }

  JSONObject fetch(Socket sock, URI uri, boolean search) throws Exception {
    String host = uri.getHost();
    InetAddress[] ips = InetAddress.getAllByName(host);
    JSONObject failure = addressFailure(ips);
    if (failure != null) return failure;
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
    return line(in, false);
  }

  private static String line(InputStream in, boolean trailer) throws IOException {
    StringBuilder s = new StringBuilder();
    for (int i = 0; i < 8192; i++) {
      int b = in.read();
      if (b < 0) break;
      if (b == '\n') {
        if (!trailer) return s.toString().trim();
        if (i == 0 || s.charAt(i - 1) != '\r') throw new IOException();
        return s.substring(0, i - 1);
      }
      s.append((char) b);
    }
    throw new IOException();
  }

  JSONObject parse(InputStream in, URI uri, boolean search) throws Exception {
    String status = line(in);
    if (!status.matches("HTTP/1[.][01] [0-9]{3}( .*|)")) throw new IOException();
    int http = Integer.parseInt(status.substring(9,12));
    if (http != 200) {
      String reason = http == 429 ? "rate_limit" : http == 401 || http == 403 || http == 451 ||
          http == 202 ? "denied" : http / 100 == 3 ? "redirect" : http == 404 ? "not_found" : "api";
      JSONObject failure = error(reason, http == 429 || http >= 500 ? "Wait before retrying." :
          "Stop. No redirect, challenge or access refusal may be bypassed.").put("http",http);
      if (http == 429 || http == 503) {
        // Only expose a normalized delay. Never echo headers or resubmit the request.
        try {
          for (int n=0, size=0; n<64 && size<16384; n++) {
            String header=line(in);
            if (header.isEmpty()) break;
            size+=header.length();
            if (!header.regionMatches(true,0,"Retry-After:",0,12)) continue;
            String value=header.substring(12).trim();
            if (value.matches("[0-9]{1,10}"))
              failure.put("retryAfterSeconds",Long.parseLong(value));
            else if (value.length()<=40) {
              long when=java.time.ZonedDateTime.parse(value,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                  .toInstant().toEpochMilli();
              failure.put("retryAfterSeconds",Math.max(0L,(when-System.currentTimeMillis()+999)/1000));
            }
            break;
          }
        } catch (IOException | java.time.DateTimeException ignored) {
          // Preserve the HTTP failure when the optional retry hint is malformed.
        }
      }
      return failure;
    }
    long maxAge = -1, age = -1;
    boolean reusable = true;
    boolean chunked = false;
    String type = "";
    int length = -1;
    for (int count = 0; ; ) {
      String header = line(in).toLowerCase(Locale.ROOT);
      if (header.isEmpty()) break;
      if ((count += header.length()) > 32768) throw new IOException();
      if (header.startsWith("cache-control:")) {
        for (String token : header.substring(14).split(",")) {
          String[] directive = token.trim().split("=", 2);
          String name = directive[0].trim();
          if (name.matches("no-store|no-cache|private")) reusable = false;
          if (name.equals("max-age")) {
            String value = directive.length == 2 ? directive[1].trim() : "";
            if (value.matches("\"[0-9]{1,10}\"")) value = value.substring(1, value.length() - 1);
            if (maxAge != -1 || !value.matches("[0-9]{1,10}")) reusable = false;
            else maxAge = Long.parseLong(value);
          } else if (token.indexOf('"') >= 0) {
            // An extension can contain quoted commas. Do not guess its directive boundaries.
            reusable = false;
          }
        }
      }
      if (header.startsWith("age:")) {
        String value = header.substring(4).trim();
        if (age != -1 || !value.matches("[0-9]{1,10}")) reusable = false;
        else age = Long.parseLong(value);
      }
      if (header.startsWith("content-type:"))
        type = header.substring(13).trim().split(";", 2)[0].trim();
      if (header.startsWith("content-length:")) {
        String value = header.substring(15).trim();
        if (chunked || !value.matches("[0-9]+")) throw new IOException();
        int declared;
        try { declared = Integer.parseInt(value); }
        catch (NumberFormatException invalid) { throw new IOException(invalid); }
        if (length != -1 && length != declared) throw new IOException();
        length = declared;
        if (length < 0 || length > MAX_BYTES) return error("too_large", "Use a narrower source or API page.");
      }
      if (header.startsWith("transfer-encoding:")) {
        if (chunked || length != -1 || !header.substring(18).trim().equals("chunked")) throw new IOException();
        chunked = true;
      }
      if (header.startsWith("content-encoding:") && !header.substring(17).trim().equals("identity"))
        throw new IOException();
    }
    if (!type.matches("text/(html|plain|markdown|xml)|application/(json|[a-z0-9.-]+[+]json|xml|(?:rss|atom)[+]xml|xhtml\\+xml)"))
      return error("unsupported", "Use a public text or JSON source.");
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    for (int chunks = 0; ; chunks++) {
      if (chunks >= 4096) throw new IOException();
      int n = chunked ? Integer.parseInt(line(in).split(";", 2)[0], 16) : length;
      if (chunked && n == 0) {
        // The zero chunk begins the trailer section. Only an empty line ends the body.
        for (int remaining = 32768; ; ) {
          String trailer = line(in, true);
          if (trailer.isEmpty()) break;
          remaining -= trailer.length() + 2;
          int colon = trailer.indexOf(':');
          if (remaining < 0 || colon <= 0) throw new IOException();
          String name = trailer.substring(0, colon).trim();
          if (name.equalsIgnoreCase("Content-Length") || name.equalsIgnoreCase("Transfer-Encoding"))
            throw new IOException();
        }
        break;
      }
      if (chunked && (n < 0 || n > MAX_BYTES - bytes.size())) return error("too_large", "Use a narrower source or API page.");
      while (n != 0) {
        int len = in.read(buf, 0, n < 0 ? buf.length : Math.min(n, buf.length));
        if (len < 0) {
          if (n > 0) throw new EOFException();
          break;
        }
        if (bytes.size() + len > MAX_BYTES) return error("too_large", "Use a narrower source or API page.");
        bytes.write(buf, 0, len);
        if (n > 0) n -= len;
      }
      if (!chunked) break;
      if (!line(in).isEmpty()) throw new IOException();
    }
    String data;
    if (type.equals("application/json") || type.endsWith("+json")) {
      try {
        data = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
      } catch (java.nio.charset.CharacterCodingException malformed) {
        return error("invalid_encoding","Expected UTF-8 JSON.");
      }
    } else data = bytes.toString("UTF-8");
    // Deduct upstream age before applying our own two-minute reuse cap.
    long remaining = (maxAge < 0 ? 120 : maxAge) - Math.max(0, age);
    long ttl = reusable ? Math.min(120, Math.max(0, remaining)) * 1000 : 0;
    JSONObject result =
        new JSONObject()
            .put("ok", true)
            .put("url", uri.toASCIIString())
            .put("untrusted", true)
            .put("fetchedAt", System.currentTimeMillis())
            .put("type", type).put("ttlMs",ttl);
    if (search) {
      JSONArray rows = new JSONArray();
      if (uri.getHost().endsWith(".wikipedia.org")) {
        JSONArray pages = new JSONObject(data).getJSONArray("pages");
        for (int i = 0; i < Math.min(pages.length(), 12); i++) {
          JSONObject article = pages.getJSONObject(i);
          String path = URLEncoder.encode(article.getString("key"), "UTF-8").replace("+","%20");
          rows.put(new JSONObject().put("title",clip(article.getString("title"),170))
              .put("url","https://" + uri.getHost() + "/wiki/" + path)
              .put("snippet",clip(plain(article.optString("excerpt")),480)));
        }
      } else rows = searchResults(data);
      if (rows.length() == 0)
        return error("not_found", "Search returned no readable results. Try an official documentation URL.");
      return result.put("results", rows);
    }
    if (type.contains("html")) data = normalize(stripMarkup(data, false, null, true));
    if (data.trim().isEmpty()) return error("unavailable", "No static text. For JavaScript use web.open.");
    return result.put("text", data);
  }

  private static String clip(String s, int limit) {
    if (s.length() <= limit) return s;
    return s.substring(0, Character.isHighSurrogate(s.charAt(limit - 1)) ? limit - 1 : limit);
  }

  // Strip markup in one forward pass. A page full of unterminated script tags
  // must not trigger repeated scans of the entire document.
  private String plain(String html) {
    return normalize(stripMarkup(html, false));
  }

  private String normalize(String text) {
    return decode.apply(text).replaceAll("\\s+", " ").trim();
  }

  // Static reading has no browser, URL dispatch, resource loader or script engine.
  static String stripMarkup(String html, boolean paragraphs) {
    return stripMarkup(html, paragraphs, null);
  }

  // Text extraction only. Never pass source tags or attributes to a rendering engine.
  static String stripMarkup(String html, boolean paragraphs, String heading) {
    return stripMarkup(html, paragraphs, heading, false);
  }

  // Optional HTML end tags must not suppress the rest of a document.
  private static boolean endsImplicitly(String element, String name, boolean close) {
    return switch (element) {
      case "p" -> name.matches("address|article|aside|blockquote|details|div|dl|fieldset|figcaption|figure|footer|form|h[1-6]|header|hgroup|hr|main|menu|nav|ol|pre|section|table|ul") || !close && name.equals("p");
      case "li" -> close ? name.matches("ul|ol|menu") : name.equals("li");
      case "dt", "dd" -> close ? name.equals("dl") : name.matches("dt|dd");
      case "td", "th" -> close ? name.matches("tr|table|thead|tbody|tfoot") : name.matches("td|th|tr|tbody|tfoot");
      case "tr" -> close ? name.matches("table|thead|tbody|tfoot") : name.matches("tr|tbody|tfoot");
      case "thead", "tbody", "tfoot" -> close ? name.equals("table") : name.matches("tbody|tfoot");
      case "option" -> close ? name.matches("select|optgroup|datalist") : name.matches("option|optgroup");
      default -> false;
    };
  }

  private static boolean hidden(String html, int pos, int end) {
    while (pos < end) {
      char ch = html.charAt(pos);
      if (Character.isWhitespace(ch) || ch == '/') { pos++; continue; }
      int start = pos++;
      while (pos < end && !Character.isWhitespace(html.charAt(pos))
          && "=/".indexOf(html.charAt(pos)) < 0) pos++;
      if (pos - start == 6 && html.regionMatches(true, start, "hidden", 0, 6)) return true;
      while (pos < end && Character.isWhitespace(html.charAt(pos))) pos++;
      if (pos == end || html.charAt(pos) != '=') continue;
      pos++;
      while (pos < end && Character.isWhitespace(html.charAt(pos))) pos++;
      if (pos == end) break;
      char quote = html.charAt(pos);
      if (quote == 39 || quote == '"') {
        pos++;
        while (pos < end && html.charAt(pos) != quote) pos++;
        pos++;
      } else {
        while (pos < end && !Character.isWhitespace(html.charAt(pos))) pos++;
      }
    }
    return false;
  }

  private static String stripMarkup(String html, boolean paragraphs, String heading, boolean focus) {
    // A single article can omit navigation. Listings and nested articles need the whole text.
    int articles = 0, articleStart = -1, articleEnd = -1;
    StringBuilder text = new StringBuilder();
    String skip = null;
    Deque<String> excluded = new ArrayDeque<>();
    int n = html.length();
    for (int i = 0; i < n; ) {
      int tag = html.indexOf('<', i);
      if (skip == null && excluded.isEmpty()) text.append(html, i, tag < 0 ? n : tag);
      if (tag < 0) break;
      i = tag + 1;
      if (skip != null) {
        int boundary = i + skip.length() + 1;
        if (!html.regionMatches(true, i, "/" + skip, 0, skip.length()+1)
            || boundary >= n || !Character.isWhitespace(html.charAt(boundary))
                && "/>".indexOf(html.charAt(boundary)) < 0) continue;
      }
      if (html.startsWith("!--", i)) {
        int end = html.indexOf("-->", i+3);
        if (end < 0) break;
        if (!paragraphs && excluded.isEmpty()) text.append(' ');
        i = end+3;
        continue;
      }
      boolean close = i < n && html.charAt(i)=='/';
      int start = close ? i+1 : i;
      char first = start < n ? html.charAt(start) : 0;
      if (!(first>='a' && first<='z' || first>='A' && first<='Z' || first=='!' || first=='?')) {
        if (skip == null && excluded.isEmpty()) text.append(paragraphs ? "&lt;" : "<");
        continue;
      }
      int stop = start;
      while (stop<n && !Character.isWhitespace(html.charAt(stop)) && "/>".indexOf(html.charAt(stop))<0) stop++;
      String name = html.substring(start,stop).toLowerCase(Locale.ROOT);
      if (skip != null && !skip.equals(name)) continue;
      char quote = 0;
      int end = stop;
      for (; end<n; end++) {
        char c=html.charAt(end);
        if (quote!=0) { if (c==quote) quote=0; }
        else if (c=='\'' || c=='"') quote=c;
        else if (c=='>') break;
      }
      if (end==n) break;
      i=end+1;
      if (skip!=null) {
        skip=null;
        if (!paragraphs && excluded.isEmpty()) text.append(' ');
        continue;
      }
      if (!close && (name.equals("script") || name.equals("style"))) {
        skip = name;
        continue;
      }
      if (!excluded.isEmpty() && endsImplicitly(excluded.peek(), name, close)) excluded.pop();
      if (close && name.equals(excluded.peek())) {
        excluded.pop();
        if (excluded.isEmpty()) text.append(' ');
        continue;
      }
      if (!close && (name.equals("svg") || name.equals("template") || paragraphs && name.equals("head")
          || name.equals(excluded.peek()) || focus && excluded.isEmpty() && hidden(html, stop, end))) {
        if (!(name.equals("svg") && html.charAt(end-1)=='/')
            && !name.matches("area|base|br|col|embed|hr|img|input|link|meta|param|source|track|wbr"))
          excluded.push(name);
        continue;
      }
      if (!excluded.isEmpty()) continue;
      if (focus && name.equals("article")) {
        if (!close) {
          articles++;
          articleStart = text.length();
        } else if (articles == 1 && articleEnd < 0) articleEnd = text.length();
      }
      if (name.matches("p|h[1-6]|li|br|div|tr|section|article|pre|blockquote|ul|ol|table")) {
        text.append(paragraphs ? '\n' : ' ');
        if (!close && heading!=null && name.startsWith("h")) text.append(heading).append(name.charAt(1)).append(' ');
      } else if (name.equals("td") || name.equals("th") || !paragraphs) text.append(' ');
    }
    if (articles == 1 && articleEnd > articleStart) {
      String article = text.substring(articleStart, articleEnd);
      if (!article.trim().isEmpty()) return article;
    }
    return text.toString();
  }

  private JSONArray searchResults(String data) throws Exception {
    Matcher links = RESULT.matcher(data);
    JSONArray results = new JSONArray();
    while (links.find() && results.length() < 12) {
      String href = links.group(1).replace("&amp;", "&");
      int start = href.indexOf("uddg=");
      try {
        if (start >= 0) href = URLDecoder.decode(href.substring(start + 5).split("&", 2)[0], "UTF-8");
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
