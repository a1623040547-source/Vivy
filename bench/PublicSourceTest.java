package app.vivy.android;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

public final class PublicSourceTest {
  static void check(boolean condition) {
    if (!condition) throw new AssertionError();
  }

  static JSONObject parse(String uri, int status, String headers, String text) throws Exception {
    byte[] bytes = ("HTTP/1.1 " + status + " status\r\n" + headers + "\r\n\r\n" + text)
        .getBytes(StandardCharsets.UTF_8);
    return new PublicSource(s -> s.replace("&amp;", "&")).parse(
        new ByteArrayInputStream(bytes), PublicSource.destination(uri), uri.contains("search"));
  }

  static void rejectFrame(String headers, String body) throws Exception {
    try {
      parse("https://example.org/", 200, "Content-Type: application/json\r\n" + headers, body);
      throw new AssertionError("Accepted invalid HTTP framing: " + headers);
    } catch (IOException expected) {}
  }

  public static void main(String[] args) throws Exception {
    for (String address : new String[]{"http://example.org/", "https://user@example.org/",
        "https://127.0.0.1/", "https://printer.local/", "https://example.org:8080/",
        "https://example.org/?api_key=fixture", "https://example.org/?a=b&access_%74oken=fixture"}) {
      try { PublicSource.destination(address); throw new AssertionError(); }
      catch (IOException expected) {}
    }
    try { PublicSource.search("Bearer fixture", ""); throw new AssertionError(); }
    catch (IOException expected) {}
    for (String ip : new String[]{"127.0.0.1","192.168.1.4","10.0.0.1","169.254.169.254",
        "100.64.0.1","::1","fd00::1","fe80::1","2001:db8::1"})
      check(!PublicSource.isPublic(InetAddress.getByName(ip)));
    check(PublicSource.isPublic(InetAddress.getByName("1.1.1.1")));
    InetAddress publicIp = InetAddress.getByName("1.1.1.1");
    check(PublicSource.addressFailure(new InetAddress[]{publicIp}) == null);
    for (String address : new String[]{"198.18.0.0", "198.19.255.255"}) {
      InetAddress reserved = InetAddress.getByName(address);
      check(!PublicSource.isPublic(reserved));
      for (InetAddress[] ips : new InetAddress[][]{{reserved}, {publicIp,reserved}, {reserved,publicIp}}) {
        JSONObject denied = PublicSource.addressFailure(ips);
        check(!denied.getBoolean("ok") && denied.getString("reason").equals("protected")
            && denied.getString("stage").equals("dns")
            && denied.getString("detail").equals("reserved_benchmark_address")
            && !denied.toString().contains(address));
      }
      check(PublicSource.addressFailure(new InetAddress[]{reserved,InetAddress.getByName("127.0.0.1")})
          .getString("detail").equals("non_public_address"));
    }
    String url = "https://example.org/";
    String html = "Content-Type: text/html";
    JSONObject doc = parse(url,200,html + "\r\nCache-Control: max-age=10",
        "nav<article>Title<script>alert(1)</script><style>skip</style>body &amp; text</article>footer");
    check(doc.getString("text").equals("Title body & text"));
    String containers = "<template><template>foo</template><article>hidden</article></template>"
        + "<svg><svg>foo</svg><text>hidden</text></svg><article hidden>hidden</article>"
        + "<div HIDDEN><div>hidden</div>hidden</div><input hidden>"
        + "<article title='not hidden' data-hidden='true'>A</article><article>B</article>";
    check(parse(url,200,html,containers).getString("text").equals("A B"));
    check(parse(url,200,html,"<p hidden>hidden<article>A</article>").getString("text").equals("A"));
    check(parse(url,200,html,"<ul><li hidden>hidden<li>A</ul><article>B</article>").getString("text").equals("B"));
    String listing = "<script>let template='<article>fake</article>'</script>"
        + "<article>First</article><ARTICLE>Second</ARTICLE>";
    check(parse(url,200,html,listing).getString("text").equals("First Second"));
    check(parse(url,200,html,"<article>Outer<article>Inner</article>Tail</article>")
        .getString("text").equals("Outer Inner Tail"));
    check(parse(url,200,html,"<article>First</article><article>Second</article>")
        .getString("text").equals("First Second"));
    check(parse(url+"search",200,html,"<p>No results</p>").getString("reason").equals("not_found"));
    for (String mime : new String[]{"application/rss+xml","application/atom+xml"}) {
      String body = "<feed><title>Example &amp; science</title></feed>";
      JSONObject feed = parse(url,200,"Content-Type: " + mime + "; charset=utf-8",body);
      check(feed.getBoolean("ok") && feed.getBoolean("untrusted") &&
          mime.equals(feed.getString("type")) && body.equals(feed.getString("text")));
    }
    check(parse(url,200,"Content-Type: application/custom+xml","<x/>").getString("reason").equals("unsupported"));
    check(parse(url,200,"Content-Type: application/pdf","%PDF").getString("reason").equals("unsupported"));
    check(parse(url,200,"Content-Type: text/markdown","# Guide").getString("text").equals("# Guide"));
    check(parse(url,200,"Content-Type: application/xml","<x>item</x>").getString("text").equals("<x>item</x>"));
    check(PublicSource.fresh(doc,doc.getLong("fetchedAt")+9999));
    check(!PublicSource.fresh(doc,doc.getLong("fetchedAt")+10000));
    check(parse(url,200,html+"\r\nCache-Control: no-store","title").getLong("ttlMs")==0);
    for (String policy : new String[]{
        "Cache-Control: max-age=\"0\"", "Cache-Control: max-age=abc",
        "Cache-Control: max-age=10, max-age=20", "Cache-Control: max-age=9\r\nCache-Control: max-age=10",
        "Cache-Control: max-age=9\r\nAge: 9", "Age: 20\r\nCache-Control: max-age=10",
        "Age: invalid", "Age: 1\r\nAge: 1", "Cache-Control: no-cache", "Cache-Control: private"})
      check(parse(url,200,html+"\r\n"+policy,"title").getLong("ttlMs")==0);
    check(parse(url,200,html+"\r\nAge: 59\r\nCache-Control: public, max-age=60","title").getLong("ttlMs")==1000);
    check(parse(url,200,html+"\r\nCache-Control: max-age=\"5\"","title").getLong("ttlMs")==5000);
    check(parse(url,200,html+"\r\nCache-Control: max-age=300\r\nAge: 5","title").getLong("ttlMs")==120000);
    String payload = "x".repeat(3999) + "📖正文";
    JSONObject raw = parse(url,200,"Content-Type: text/plain",payload);
    JSONObject first = PublicSource.page(raw,0,false);
    JSONObject rest = PublicSource.page(raw,first.getInt("nextOffset"),true);
    check(rest.getBoolean("cached") && !rest.has("nextOffset"));
    check((first.getString("text")+rest.getString("text")).equals(payload));
    check(!PublicSource.page(raw,4000,true).getBoolean("ok"));
    String json = "Content-Type: application/json";
    check(parse(url,200,json+"\r\nTransfer-Encoding: chunked","2\r\n{}\r\n0\r\n\r\n").getString("text").equals("{}"));
    String chunked = "Transfer-Encoding: chunked";
    String end = "2\r\n{}\r\n0\r\n";
    rejectFrame("Content-Length: 3\r\nContent-Length: 2", "{}");
    rejectFrame("Content-Length: 2\r\nContent-Length: 1", "{}");
    check(parse(url,200,json+"\r\nContent-Length: 2\r\nContent-Length: 2","{}").getBoolean("ok"));
    rejectFrame(chunked + "\r\nContent-Length: 2", end + "\r\n");
    rejectFrame("Content-Length: 2\r\n" + chunked, end + "\r\n");
    rejectFrame(chunked, end);
    rejectFrame(chunked, end + "\n");
    rejectFrame(chunked, end + "X-Info: ok\r\n");
    rejectFrame(chunked, end + "\r");
    rejectFrame(chunked, end + "Content-Length: 2\r\n\r\n");
    rejectFrame(chunked, end + "X: abcdefghijklmnop\r\n".repeat(2048) + "\r\n");
    check(parse(url,200,json+"\r\n"+chunked,end+"X-Info: ok\r\n\r\n").getString("text").equals("{}"));
    check(parse(url,200,json+"\r\nContent-Length: 900000","").getString("reason").equals("too_large"));
    String row = "<a href='https://example.org/' class='result-link'>Example</a><td class='result-snippet'>Read</td>";
    JSONObject hits = parse(url+"search",200,html,row.repeat(6));
    check(PublicSource.page(hits,0,false).getInt("nextOffset")==4);
    check(PublicSource.page(hits,4,true).getJSONArray("results").length()==2);
    JSONObject wiki = parse(PublicSource.search("API","en").toString(),200,json,
        "{\"pages\":[{\"key\":\"API\",\"title\":\"API\",\"excerpt\":\"<span>API</span>\"}]}");
    check(wiki.getJSONArray("results").getJSONObject(0).getString("url").equals("https://en.wikipedia.org/wiki/API"));
    JSONObject throttle = parse(url,429,"Retry-After: 87\r\nX-Private: omit-me", "omit-me");
    check(throttle.getLong("retryAfterSeconds")==87 && !throttle.toString().contains("omit-me"));
    check(parse(url,503,"retry-after: Sun, 06 Nov 1994 08:49:37 GMT","").getLong("retryAfterSeconds")==0);
    check(!parse(url,429,"Retry-After: invalid","").has("retryAfterSeconds"));
    PublicSource.Backoff gate = new PublicSource.Backoff();
    URI firstUri = PublicSource.destination(url);
    URI second = PublicSource.destination("https://EXAMPLE.org:443/page?offset=3");
    gate.record(firstUri,throttle,1000);
    check(gate.check(second,2001).getLong("retryAfterSeconds")==86);
    check(gate.check(PublicSource.destination("https://other.example.org/"),2001)==null);
    check(gate.check(firstUri,87999).getInt("http")==429 && gate.check(second,88000)==null);
    gate.record(firstUri,parse(url,503,"Retry-After: 12",""),90000);
    check(gate.check(second,91000).getInt("http")==503);
    gate.clear();
    check(gate.check(firstUri,91000)==null);
    gate.record(firstUri,parse(url,429,"Retry-After: invalid",""),100000);
    check(gate.check(firstUri,100000).getLong("retryAfterSeconds")==30);
    check(gate.check(firstUri,130000)==null);
    gate.record(firstUri,parse(url,403,html,""),140000);
    check(gate.check(firstUri,140001)==null);
    for (int status : new int[]{202,301,403,404,429,503}) {
      JSONObject failed = parse(url,status,html,"private response");
      check(!failed.getBoolean("ok") && failed.getInt("http")==status && !failed.has("text"));
    }
    System.out.println("PublicSource safeguards, HTML, API, search, continuation, cache and errors passed");
  }
}
