package app.vivy.android;

import java.io.IOException;
import java.util.*;
import org.json.*;

// Inspect an explicit snapshot. No access to history or writes.
final class ProjectInspection {
  private static List<String> paths(JSONObject files) {
    List<String> keys = new ArrayList<>();
    files.keys().forEachRemaining(keys::add);
    Collections.sort(keys);
    return keys;
  }

  static JSONObject info(String project, String revision,String title,JSONObject files) throws Exception {
    return new JSONObject()
        .put("id", project)
        .put("packageId", project)
        .put("type", "android")
        .put("revision", revision)
        .put("name", title)
        .put("files", new JSONArray(paths(files)));
  }

  static String string(JSONObject action, String key) throws Exception {
    if (!(action.opt(key) instanceof String)) throw new IOException("Expected text in " + key);
    return action.getString(key);
  }

  static String load(JSONObject files, String key) throws Exception {
    if (!files.has(key)) throw new IOException("Project file not found. Use the project-root-relative path from project_list.");
    return files.getString(key);
  }

  // A reviewer cannot fetch a second page or recover a partial observation.
  // project_read is a project action: controller.js can append ,"repeat":true.
  static void requireWholeReview(JSONObject row) throws IOException {
    String wire=row.toString();
    if (row.has("next") || row.has("partial") || !(row.opt("body") instanceof String body)
        || body.isBlank() || wire==null || wire.length()>10500-",\"repeat\":true".length()
        || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(wire))
      throw new IOException("Review requires one complete file observation.");
  }

  // Validate all pages against one snapshot before SharedSpace records any evidence.
  static JSONObject group(String revision,JSONObject files,JSONObject q,String root) throws Exception {
    if(!revision.equals(q.opt("revision")) || q.has("offset") || q.has("path"))
      throw new IOException("Use current revision and paths only.");
    JSONArray paths=q.getJSONArray("paths"), rows=new JSONArray();
    if(paths.length()<1 || paths.length()>8)throw new IOException("Expected 1-8 paths.");
    Set<String> seen=new HashSet<>();
    boolean partial=false;
    for(int i=0;i<paths.length();i++){
      if(!(paths.opt(i) instanceof String key) || key.isBlank() || key.length()>400 || !key.startsWith(root))
        throw new IOException("Invalid project path.");
      if(!seen.add(key))continue;
      String body=load(files,key);
      int end=Math.min(body.length(),8192);
      if(end<body.length() && Character.isLowSurrogate(body.charAt(end)))end--;
      JSONObject row=new JSONObject().put("revision",revision).put("path",key).put("body",body.substring(0,end));
      if(end<body.length()){row.put("next",end);partial=true;}
      rows.put(row);
    }
    JSONObject result=new JSONObject().put("files",rows);
    if(partial)result.put("partial",true);
    // packObservation allows 10500 UTF-16 units including a possible repeat flag.
    // Reject before SharedSpace records any reads for the group.
    String wire=result.toString();
    if(wire.length()>10486 || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(wire))throw new IOException("Read fewer files or page one path.");
    return result;
  }

  static JSONObject roomSearch(String revision,JSONObject files,JSONObject q,String root) throws Exception {
    if(!root.isEmpty()){
      JSONObject scoped=new JSONObject();
      for(String path:paths(files))if(path.startsWith(root))scoped.put(path,files.getString(path));
      files=scoped;
    }
    return q.has("also") ? searchGroup(revision,files,q) : inspect("",revision,"",files,q);
  }

  // Preserve single-query matching and limits. Share identical cited lines across literals.
  static JSONObject searchGroup(String revision,JSONObject files,JSONObject q) throws Exception {
    JSONArray extra=q.optJSONArray("also");
    if(!revision.equals(q.opt("revision")) || extra==null || extra.length()<1 || extra.length()>7)
      throw new IOException("Use current revision and 1-7 additional literals.");
    Set<String> terms=new LinkedHashSet<>();
    for(int i=-1;i<extra.length();i++){
      Object item=i<0?q.opt("query"):extra.opt(i);
      if(!(item instanceof String term) || term.isBlank() || term.length()>150)
        throw new IOException("Expected short literal terms.");
      terms.add(term);
    }
    JSONArray rows=new JSONArray(),misses=new JSONArray(),names=new JSONArray();
    JSONObject result=new JSONObject().put("revision",revision).put("matches",rows).put("misses",misses);
    boolean filenameOnly=false;
    Map<List<Object>,JSONArray> citations=new LinkedHashMap<>();
    for(String term:terms){
      JSONObject part=inspect("",revision,"",files,new JSONObject().put("action","search").put("query",term));
      if(part.has("more") || part.has("morePaths"))throw new IOException("Narrow the search or query one term.");
      if(part.has("paths"))names.put(new JSONObject().put("term",term).put("paths",part.getJSONArray("paths")));
      JSONArray hits=part.getJSONArray("matches");
      if(hits.length()==0){
        if(part.has("paths"))filenameOnly=true;
        else misses.put(term);
      }
      for(int i=0;i<hits.length();i++){
        JSONObject hit=hits.getJSONObject(i);
        List<Object> key=List.of(hit.get("path"),hit.get("line"),hit.get("text"));
        JSONArray found=citations.get(key);
        if(found==null){
          found=new JSONArray();
          citations.put(key,found);
          rows.put(hit.put("terms",found));
        }
        found.put(term);
      }
    }
    if(names.length()>0)result.put("filenameHints",names);
    if(filenameOnly || misses.length()>0){
      String paths=filenameOnly ? "For filename-only terms, inspect filenameHints paths with project_read." : "";
      String missing=misses.length()>0 ? "For misses, try shorter terms or project_list." : "";
      result.put("hint",(paths+" "+missing).trim());
      if(result.toString().length()>10486)result.remove("hint");
    }
    String wire=result.toString();
    if(wire.length()>10486 || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(wire))
      throw new IOException("Use fewer or narrower search terms.");
    return result;
  }

  static JSONObject inspect(String project,String revision,String title,JSONObject files,JSONObject q) throws Exception {
    JSONObject out=new JSONObject().put("revision", revision);
    switch (q.getString("action")) {
      case "list":
        return info(project,revision,title,files);
      case "read":
        {
          String key = q.getString("path"), text = load(files, key);
          int start = q.optInt("offset", 0);
          if (start < 0
              || start > text.length()
              || start < text.length() && Character.isLowSurrogate(text.charAt(start)))
            throw new IOException("Invalid read offset.");
          int end = Math.min(start + 48000, text.length());
          if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end--;
          if (end < text.length()) out.put("next", end);
          return out.put("path", key).put("body", text.substring(start, end));
        }
      case "search":
        {
          String query = string(q, "query");
          if (query.isEmpty() || query.length() > 150)
            throw new IOException("Use a short literal search query.");
          // Filename hits are navigation hints, never evidence of file contents.
          List<String> keys = paths(files);
          JSONArray names = new JSONArray();
          for (String key : keys) {
            if (!key.contains(query)) continue;
            if (names.length() == 30) {
              out.put("morePaths", true);
              break;
            }
            names.put(key);
          }
          if (names.length() > 0) out.put("paths", names);
          JSONArray hits = new JSONArray();
          outer:
          for (String key : keys) {
            String[] lines = files.getString(key).split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
              int at = lines[i].indexOf(query);
              if (at < 0) continue;
              if (hits.length() == 30) {
                out.put("more", true);
                break outer;
              }
              int from = Math.max(at - 100, 0);
              hits.put(
                  new JSONObject()
                      .put("path", key)
                      .put("line", i + 1)
                      .put(
                          "text",
                          lines[i].substring(from, Math.min(lines[i].length(), from + 400))));
            }
          }
          if (hits.length() == 0) {
            out.put("hint", names.length() == 0
                ? "No literal match. Try one shorter term or inspect project_list."
                : "Only filenames matched. Inspect the paths with project_read.");
          }
          return out.put("matches", hits);
        }
      default: throw new IOException("Unsupported inspection.");
    }
  }
}
