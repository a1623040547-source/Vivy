package app.vivy.android;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Anonymous public GitHub API only. Resolve a mutable name once, then read immutable Git objects. */
public final class SkillRepository {
  interface Fetch { JSONObject get(String path) throws Exception; }
  static JSONObject github(String path) throws Exception {
    HttpURLConnection http=(HttpURLConnection)new URL("https://api.github.com/repos/"+path).openConnection();
    http.setInstanceFollowRedirects(false);
    http.setConnectTimeout(8000);
    http.setReadTimeout(12000);
    http.setRequestProperty("Accept","application/vnd.github+json");
    http.setRequestProperty("User-Agent","Vivy-Skill-Creator");
    try {
      if(http.getResponseCode()!=200)throw new SkillImport.Conflict("repository");
      try(InputStream in=http.getInputStream()){
        return new JSONObject(SkillImport.text(SkillImport.read(in,SkillImport.LIMIT*2)));
      }
    }finally{http.disconnect();}
  }

  private final Fetch fetch;
  private final String repo;
  final String origin;
  private final Map<String,String> blobs=new TreeMap<>();
  final List<String> ids=new ArrayList<>();

  SkillRepository(String address,String ref,Fetch fetch)throws Exception{
    this.fetch=fetch;
    Matcher m=Pattern.compile("https://github[.]com/([A-Za-z0-9_-]{1,39}/[A-Za-z0-9_][A-Za-z0-9_.-]{0,99})/?").matcher(address);
    if(!m.matches() || !ref.matches("[A-Za-z0-9_./-]{0,120}") || ref.contains("..")
        || ref.startsWith("/") || ref.endsWith("/") || ref.equals("."))throw new SkillImport.Conflict("address");
    repo=m.group(1).replaceFirst("[.]git$","");
    JSONObject commit=fetch.get(repo+"/commits/"+(ref.isEmpty()?"HEAD":ref));
    String sha=commit.getString("sha"), tree=commit.getJSONObject("commit").getJSONObject("tree").getString("sha");
    SkillImport.check(sha.matches("[a-f0-9]{40}") && tree.matches("[a-f0-9]{40}"));
    origin=repo+" @ "+sha;
    JSONObject listing=fetch.get(repo+"/git/trees/"+tree+"?recursive=1");
    SkillImport.check(!listing.optBoolean("truncated") && tree.equals(listing.getString("sha")));
    JSONArray entries=listing.getJSONArray("tree");
    for(int i=0;i<entries.length();i++){
      JSONObject entry=entries.getJSONObject(i);
      String path=entry.getString("path");
      if(!SkillDocument.supports(path) && !path.startsWith(SkillImport.ROOT) && !path.matches("dist/"+SkillImport.ID+"[.]patch[.]txt"))continue;
      if(entry.getString("type").equals("tree"))continue;
      SkillImport.check(entry.getString("mode").equals("100644") && entry.getString("type").equals("blob"));
      String hash=entry.getString("sha");
      SkillImport.check(hash.matches("[a-f0-9]{40}") && blobs.put(path,hash)==null);
      String id=SkillAssembly.appId(path);
      if(id!=null)ids.add(id);
      if(SkillDocument.supports(path))ids.add(path);
      SkillImport.check(ids.size()<=256);
    }
    if(ids.isEmpty())throw new SkillImport.Conflict("empty");
  }

  private byte[] blob(String hash) throws Exception {
    JSONObject body=fetch.get(repo+"/git/blobs/"+hash);
    SkillImport.check(hash.equals(body.getString("sha")) && "base64".equals(body.getString("encoding")));
    byte[] bytes=Base64.getDecoder().decode(body.getString("content").replace("\n",""));
    SkillImport.check(bytes.length==body.getInt("size"));
    // GitHub's 40-hex tree entries identify Git objects, not bare file bytes.
    MessageDigest object=MessageDigest.getInstance("SHA-1");
    object.update(("blob "+bytes.length+"\0").getBytes(StandardCharsets.US_ASCII));
    byte[] digest=object.digest(bytes);
    for(int i=0;i<digest.length;i++)
      SkillImport.check((digest[i]&255)==Integer.parseInt(hash.substring(2*i,2*i+2),16));
    return bytes;
  }

  SkillImport prepare(String id,JSONObject live,Path cache,String git)throws Exception {
    SkillImport.check(ids.contains(id));
    if(SkillDocument.supports(id))
      return SkillDocument.prepare(live,origin+" · "+id,blob(blobs.get(id)));
    Map<String,String> files=new TreeMap<>();
    int total=0;
    for(Map.Entry<String,String> entry:blobs.entrySet()){
      String path=entry.getKey();
      if(!path.startsWith(SkillImport.ROOT+id+"/"))continue;
      SkillImport.check(files.size()<63 && SourceTree.editable(path));
      byte[] bytes=blob(entry.getValue());
      total+=bytes.length;
      SkillImport.check(total<=SkillImport.LIMIT && bytes.length<=384000);
      files.put(path,SkillImport.text(bytes));
    }
    String release=blobs.get("dist/"+id+".patch.txt");
    if(release==null)return new SkillImport(live,origin,
        SkillImport.sha(new JSONObject(files).toString().getBytes(StandardCharsets.UTF_8)),files);
    SkillImport result=SkillImport.patch(live,origin,blob(release),cache,git);
    SkillImport.check(result.id.equals(id));
    Map<String,String> bundled=new TreeMap<>();
    for(Map.Entry<String,String> e:result.files.entrySet())
      if(e.getKey().startsWith(SkillImport.ROOT))bundled.put(e.getKey(),e.getValue());
    SkillImport.check(files.equals(bundled));
    return result;
  }
}
