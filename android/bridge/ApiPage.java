package app.vivy.android;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import org.json.JSONObject;

/** Local JSON selection. No selector or revision is sent to the source. */
final class ApiPage {
  private static final int LIMIT = 4000;
  private final String pointer, snapshot;
  private final String[] path;
  private final int offset;

  ApiPage(JSONObject request) throws IOException {
    String value = request.optString("pointer");
    offset = request.has("offset") ? Integer.parseInt(request.optString("offset")) : 0;
    snapshot = request.optString("snapshot");
    if (offset < 0 || request.has("pointer") && (!(request.opt("pointer") instanceof String)
        || !"fetch".equals(request.optString("action")) || value.length() > 512
        || !value.isEmpty() && !value.startsWith("/") || value.matches("(?s).*~(?:[^01]|$).*")
        || value.matches("(?s).*\\p{Cc}.*"))) throw new IOException();
    pointer = request.has("pointer") ? value : null;
    if (request.has("snapshot") && (pointer == null || !(request.opt("snapshot") instanceof String)
        || !snapshot.matches("[a-f0-9]{64}")) || pointer != null && offset > 0 && snapshot.isEmpty())
      throw new IOException();
    path = value.isEmpty() ? new String[0] : value.substring(1).split("/", -1);
    if (path.length > 32) throw new IOException();
    for (int i=0; i<path.length; i++) path[i]=path[i].replace("~1","/").replace("~0","~");
  }

  JSONObject read(JSONObject source, boolean cached) {
    if (pointer == null || !source.optBoolean("ok")) return PublicSource.page(source,offset,cached);
    try {
      String type = source.getString("type");
      if (!type.equals("application/json") && !type.endsWith("+json"))
        return failure(source,"not_json","Omit pointer to read this source as text.");
      String raw = source.getString("text");
      String version = Gateway.hash((source.getString("url")+"\n"+raw).getBytes(StandardCharsets.UTF_8));
      if (!snapshot.isEmpty() && !snapshot.equals(version))
        return failure(source,"source_changed","Restart at offset 0 without snapshot. Discard earlier pages.");
      checkTokens(raw);
      Selection selection = new Selection();
      try (JsonReader in = new JsonReader(new StringReader("[" + raw + "]"))) {
        in.beginArray();
        selection.visit(in,0,true,null);
        in.endArray();
        if (in.peek()!=JsonToken.END_DOCUMENT) throw new IOException();
      }
      if (selection.kind == null)
        return failure(source,"missing_pointer","Inspect the parent or check array indexes and escaped keys.");
      if (offset > 0 && offset >= selection.count)
        return failure(source,"invalid","Use the returned nextOffset and snapshot for this pointer.");
      if (selection.next==offset && selection.full)
        return failure(source,"value_too_large","Select a smaller field or read text without pointer.");
      JSONObject out = new JSONObject();
      for (String key : new String[]{"ok","url","untrusted","fetchedAt","type"}) out.put(key,source.opt(key));
      out.put("cached",cached).put("pointer",pointer).put("snapshot",version)
          .put("kind",selection.kind).put("offset",offset).put("text",selection.data.toString())
          .put("truncated",selection.full);
      if (selection.kind.equals("array")) out.put("totalItems",selection.count);
      if (selection.full) out.put("nextOffset",selection.next);
      return out;
    } catch (Exception invalid) {
      return failure(source,"invalid_json","Invalid or overly complex JSON. Read as text without pointer.");
    }
  }

  private static JSONObject failure(JSONObject src,String reason,String message) {
    JSONObject error=PublicSource.error(reason,message);
    try { error.put("url",src.optString("url")).put("untrusted",true); }
    catch (Exception ignored) {}
    return error;
  }

  // Android's JsonReader accepts unknown escapes and case-insensitive literals even in strict mode.
  private static void checkTokens(String raw) throws IOException {
    boolean string=false;
    for (int i=0;i<raw.length();i++) {
      char c=raw.charAt(i);
      if (c=='"') string=!string;
      else if (string) {
        if (c<32) throw new IOException();
        if (c=='\\') {
          if (++i>=raw.length() || "\"\\/bfnrtu".indexOf(raw.charAt(i))<0) throw new IOException();
          if (raw.charAt(i)=='u') {
            for (int n=0;n<4;n++)
              if (++i>=raw.length() || "0123456789abcdefABCDEF".indexOf(raw.charAt(i))<0)
                throw new IOException();
          }
        }
      } else if (c>='A' && c<='Z' &&
          !(c=='E' && i>0 && raw.charAt(i-1)>='0' && raw.charAt(i-1)<='9')) throw new IOException();
    }
    if (string) throw new IOException();
  }

  // Validate the entire document including unselected branches, retaining only one bounded page.
  private final class Selection {
    final StringBuilder data = new StringBuilder();
    String kind;
    int count, nodes, next=offset;
    boolean full;

    void visit(JsonReader in,int depth,boolean match,StringBuilder out) throws IOException {
      if (depth>48 || ++nodes>60000) throw new IOException();
      boolean selected=match && depth==path.length;
      String token=match && !selected ? path[depth] : null;
      JsonToken type=in.peek();
      if (selected) {
        out=data;
        kind=type.name().toLowerCase(java.util.Locale.ROOT).replace("begin_","");
      }
      if (type==JsonToken.BEGIN_ARRAY) {
        in.beginArray();
        if (out!=null) out.append('[');
        int index=0;
        while (in.hasNext()) {
          if (selected) {
            boolean include=index>=offset && !full;
            StringBuilder item=include ? new StringBuilder() : null;
            visit(in,depth+1,false,item);
            if (include) {
              if (next-offset>=32 || data.length()+item.length()+(next>offset?2:1)>LIMIT) full=true;
              else {
                if (next>offset) data.append(',');
                data.append(item);
                next++;
              }
            }
          } else {
            if (out!=null && index>0) out.append(',');
            visit(in,depth+1,token!=null && Integer.toString(index).equals(token),out);
          }
          index++;
        }
        if (selected) count=index;
        in.endArray();
        if (out!=null) out.append(']');
      } else if (type==JsonToken.BEGIN_OBJECT) {
        in.beginObject();
        if (out!=null) out.append('{');
        HashSet<String> keys=new HashSet<>();
        while (in.hasNext()) {
          String key=in.nextName();
          if (!keys.add(key)) throw new IOException();
          if (out!=null) {
            if (keys.size()>1) out.append(',');
            out.append(JSONObject.quote(key)).append(':');
          }
          visit(in,depth+1,key.equals(token),out);
        }
        in.endObject();
        if (out!=null) out.append('}');
      } else if (type==JsonToken.NULL) {
        in.nextNull();
        if (out!=null) out.append("null");
      } else if (type==JsonToken.BOOLEAN) {
        boolean value=in.nextBoolean();
        if (out!=null) out.append(value);
      } else {
        String value=in.nextString();
        if (out!=null) out.append(type==JsonToken.STRING ? JSONObject.quote(value) : value);
      }
      if (selected && data.length()>LIMIT) full=true;
    }
  }
}
