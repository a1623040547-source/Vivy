package app.vivy.android;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.json.*;

public final class ApiPageTest {
  static final String URL="https://example.org/data";
  static final PublicSource READER=new PublicSource(s -> s);
  static void check(boolean good,String where) {
    if(!good)throw new AssertionError(where);
  }
  static JSONObject parse(String body) throws Exception {
    byte[] data=("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.test+json\r\n\r\n"+body)
        .getBytes(StandardCharsets.UTF_8);
    return READER.parse(new ByteArrayInputStream(data),PublicSource.destination(URL),false);
  }
  static ApiPage select(String pointer) throws Exception {
    return new ApiPage(new JSONObject().put("action","fetch").put("pointer",pointer));
  }
  static void reject(JSONObject query) throws Exception {
    try { new ApiPage(query); throw new AssertionError("Invalid selector accepted"); }
    catch(IOException expected){}
  }
  public static void main(String[] args) throws Exception {
    String hidden="not-for-context";
    JSONArray rows=new JSONArray();
    for(int i=0;i<78;i++)rows.put(new JSONObject().put("id",i).put("name","🔎记录 "+i));
    String raw="{\"discard\":\""+hidden+"\",\"a/b\":{\"~x\":"+rows+"}}";
    JSONObject source=parse(raw);
    String path="/a~1b/~0x";
    JSONObject req=new JSONObject().put("action","fetch").put("pointer",path);
    int seen=0, pages=0;
    for(;;){
      JSONObject page=new ApiPage(req).read(source,seen>0);
      check(page.optBoolean("ok") && page.getBoolean("cached")== (seen>0),page.toString());
      check(page.getBoolean("untrusted") && URL.equals(page.getString("url")),"provenance");
      check(page.getInt("totalItems")==78 && !page.toString().contains(hidden),"projection");
      JSONArray items=new JSONArray(page.getString("text"));
      check(items.length()>0 && items.length()<=32,"page bounds");
      for(int i=0;i<items.length();i++)check(items.getJSONObject(i).getInt("id")==seen++,"order");
      pages++;
      if(!page.has("nextOffset"))break;
      check(page.getInt("nextOffset")==seen,"resume");
      req.put("snapshot",page.getString("snapshot")).put("offset",seen);
    }
    check(pages==3 && seen==78,"coverage");
    check("source_changed".equals(new ApiPage(req).read(parse(raw+" "),false).optString("reason")),"stale");
    check("\"🔎记录 77\"".equals(select(path+"/77/name").read(source,true).optString("text")),"leaf");
    check("missing_pointer".equals(select(path+"/01").read(source,true).optString("reason")),"index");
    check("[]".equals(select("").read(parse("[]"),false).optString("text")),"empty");
    check("null".equals(select("/").read(parse("{\"\":null}"),false).optString("text")),"null");
    String number="123456789012345678901234567890";
    check(number.equals(select("/0").read(parse("["+number+"]"),false).optString("text")),"exact");
    String longValue="x".repeat(3997);
    JSONObject large=parse("[true,\""+longValue+"\"]");
    check(select("").read(large,false).getInt("nextOffset")==1,"whole items");
    check("value_too_large".equals(select("").read(parse("[\""+longValue+"\"]"),false).optString("reason")),"oversize");
    check("invalid_json".equals(select("/a").read(parse("{\"a\":1,\"a\":2}"),false).optString("reason")),"duplicate");
    check("invalid_json".equals(select("").read(parse("[".repeat(55)+"]".repeat(55)),false).optString("reason")),"depth");
    check("invalid_json".equals(select("").read(parse("[1] [2]"),false).optString("reason")),"trailing");
    reject(new JSONObject().put("action","fetch").put("pointer","/bad~x"));
    for (String bad : new String[]{"[TRUE]","[nUll]","[truE]","[falsE]","[\"\\q\"]","[\"\\u+++1\"]","[\"line\nbreak\"]"})
      check("invalid_json".equals(select("").read(parse(bad),false).optString("reason")),"malformed literal");
    check("1".equals(select("/a ").read(parse("{\"a\":0,\"a \":1}"),false).getString("text")),"exact name");
    check("[1E+3]".equals(select("").read(parse("[1E+3]"),false).optString("text")),"valid exponent");
    byte[] corrupt="HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n[\"x\"]"
        .getBytes(StandardCharsets.UTF_8);
    corrupt[corrupt.length-3]=(byte)0xff;
    check("invalid_encoding".equals(READER.parse(new ByteArrayInputStream(corrupt),PublicSource.destination(URL),false)
        .optString("reason")),"malformed UTF-8");
    reject(new JSONObject().put("action","search").put("pointer","/key"));
    reject(new JSONObject().put("action","fetch").put("pointer","/rows").put("offset",32));
    check("rate_limit".equals(select("").read(PublicSource.error("rate_limit","Wait"),false).optString("reason")),"limit");
    check(raw.equals(new ApiPage(new JSONObject()).read(source,false).getString("text")),"legacy");
    check("not_json".equals(select("").read(source.put("type","text/html"),false).optString("reason")),"mime");
    System.out.println("PASS 78 rows, 3 pages, pointer, cache, revision, limits, errors, exact numbers and legacy text");
    if(args.length==1 && args[0].equals("live")){
      try(Socket sock=new Socket()){
        JSONObject live=READER.fetch(sock,PublicSource.destination("https://api.github.com/repos/a1623040547-source/Vivy"),false);
        JSONObject page=select("/full_name").read(live,false);
        System.out.println("Public HTTPS ok="+page.optBoolean("ok")+" reason="+page.optString("reason")+" detail="+page.optString("detail"));
        check("\"a1623040547-source/Vivy\"".equals(page.optString("text").replace("\\/","/")),"live repo");
      }
    }
  }
}
