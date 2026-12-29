package app.vivy.android;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** One explicit owner, with lazy reads. No implicit fallback, script evaluation or dependency loading. */
final class RoutineFiles {
  static final int LIMIT = 16 * 1024;
  static final String NAME = "[a-z][a-z0-9_-]{0,47}";
  interface Read { String text() throws Exception; }
  private final Map<String, Read> files = new TreeMap<>();
  final String owner;
  private final String scope;

  RoutineFiles(String owner, String scope) {
    this.owner = owner;
    this.scope = scope;
  }

  void add(String file, Read reader) throws IOException {
    if (!file.matches(NAME + "[.]json")) return;
    if (files.put(file.substring(0,file.length()-5), reader) != null)
      throw new IOException("Duplicate routine");
  }

  // Only a flat string record is allowed, never a desktop Skill or a shell launch request.
  private JSONObject load(String name) throws Exception {
    Read reader = files.get(name);
    if (reader == null) throw new IOException("Routine missing");
    String raw = reader.text();
    if (raw.getBytes(StandardCharsets.UTF_8).length > LIMIT) throw new JSONException("Size");
    JSONTokener in = new JSONTokener(raw);
    JSONObject doc = new JSONObject();
    if (in.nextClean() != '{') throw new JSONException("Record");
    char next;
    do {
      if (in.nextClean() != '"') throw new JSONException("Key");
      String key = in.nextString('"');
      if (!key.matches("description|prompt|android") || doc.has(key)
          || in.nextClean() != ':' || in.nextClean() != '"') throw new JSONException("Field");
      String value = in.nextString('"');
      if (value.trim().isEmpty() || value.indexOf(0)>=0) throw new JSONException("Empty field");
      doc.put(key,value);
      next = in.nextClean();
    } while (next == ',');
    if (next != '}' || in.more() && in.nextClean()!=0 || raw.indexOf(0)>=0 ||
        !doc.has("prompt") || doc.getString("description").length()>180 ||
        doc.optString("android").length()>1024 || doc.optString("android").matches("(?s).*[\\p{Cf}\\p{Cc}].*"))
      throw new JSONException("Invalid routine");
    return doc.put("owner",owner).put("name",name).put("digest",Gateway.hash(
        (scope+"\n"+owner+"\n"+name+"\n"+raw).getBytes(StandardCharsets.UTF_8)));
  }

  // Same revision and input count as one check, even when the command prints a timestamp.
  // An execution receipt confirms exit status only. Assess the output against the task separately.
  static JSONObject receipt(String action, JSONObject data, String stdin) throws Exception {
    JSONObject reply=new JSONObject().put("data",data);
    if (action.equals("run_routine")) {
      String status=data.getString("status");
      if (!status.equals("ok")) {
        String code=status.equals("timeout") ? "timeout" : status.equals("quota") ? "too_large" : "check_failed";
        return reply.put("ok",false).put("code",code);
      }
      if (!(data.opt("output") instanceof String)) throw new JSONException("Missing command output");
      String version=data.getString("digest");
      reply.put("status","executed").put("verified",true).put("proof",
          Gateway.hash((version+"\n"+stdin).getBytes(StandardCharsets.UTF_8)));
    }
    if (data.has("digest")) reply.put("revision",data.getString("digest"));
    return reply.put("ok",true);
  }

  // Publishing a change never also runs its script.
  static String candidate(JSONObject request) throws Exception {
    String name=request.getString("name");
    String text=request.getJSONObject("document").toString();
    RoutineFiles check=new RoutineFiles("validation","");
    check.add(name+".json",()->text);
    check.load(name);
    return text;
  }

  boolean contains(String name) { return files.containsKey(name); }

  void expect(String name,String digest) throws Exception {
    if (!name.matches(NAME)) throw new IllegalArgumentException();
    if (digest.equals("new") ? files.containsKey(name) :
        !files.containsKey(name) || !load(name).getString("digest").equals(digest))
      throw new ConcurrentModificationException();
  }

  JSONObject inspect(JSONObject request) throws Exception {
    String name=request.optString("name");
    if (!name.isEmpty()) {
      if (!name.matches(NAME)) throw new IllegalArgumentException();
      JSONObject doc=load(name);
      if (request.has("digest") && !request.getString("digest").equals(doc.getString("digest")))
        throw new ConcurrentModificationException();
      return doc;
    }
    if (request.has("digest")) throw new IllegalArgumentException();
    int offset=Integer.parseInt(request.optString("offset","0"));
    if (offset<0 || offset>files.size()) throw new IllegalArgumentException();
    JSONArray rows=new JSONArray();
    int i=0;
    for (String id : files.keySet()) {
      if (i++ < offset) continue;
      if (rows.length()==12) break;
      JSONObject row=new JSONObject().put("name",id);
      try {
        JSONObject doc=load(id);
        row.put("description",doc.getString("description")).put("script",doc.has("android"));
      } catch (JSONException invalid) { row.put("invalid",true); }
      rows.put(row);
    }
    JSONObject page=new JSONObject().put("owner",owner).put("routines",rows);
    if (offset+rows.length()<files.size()) page.put("next",offset+rows.length());
    return page;
  }
}
