package app.vivy.android;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;
import java.util.function.BooleanSupplier;
import org.json.*;

/** Resolve a mutable name once, then read immutable Git objects. */
public final class SkillRepository {
  public interface Fetch {
    JSONObject get(String path) throws Exception;
    default JSONObject get(String path,BooleanSupplier current)throws Exception { return get(path); }
  }

  static Fetch guarded(Fetch fetch,BooleanSupplier current) {
    return path -> {
      checkCurrent(current);
      checkPath(path);
      JSONObject result=fetch.get(path,current);
      checkCurrent(current);
      return result;
    };
  }

  static void checkCurrent(BooleanSupplier current)throws SkillImport.Conflict {
    if(Thread.currentThread().isInterrupted() || !current.getAsBoolean())throw new SkillImport.Conflict("stale");
  }

  // Distribution identities are reserved even before a module ships in the host.
  // Reservation grants no capability and says nothing about availability.
  private static final Map<String,String> BUILT_INS = Map.of(
      "archive", "dev.vivy.archive", "reach", "dev.reach",
      "matsumoto", "", "ophelia", "");
  static boolean internalOnly(String id, String packageName) {
    return BUILT_INS.containsKey(id.toLowerCase(Locale.ROOT)) ||
        (!packageName.isEmpty() && BUILT_INS.containsValue(packageName));
  }
  static boolean externalRow(String id, String candidatePackage, String savedKey) {
    int slash=savedKey.indexOf('/');
    String pinned=slash<0 ? savedKey : savedKey.substring(0,slash);
    return !internalOnly(id,candidatePackage) && !internalOnly(id,pinned);
  }
  private static boolean internalRepository(String name) {
    String prefix="a1623040547-source/vivy-";
    String repo=name.toLowerCase(Locale.ROOT);
    return repo.startsWith(prefix) && internalOnly(repo.substring(prefix.length()), "");
  }
  private static final String REPO="[A-Za-z0-9_-]{1,39}/[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}";
  private static final Pattern READ=Pattern.compile(REPO+
      "/(?:commits/[A-Za-z0-9_./-]{1,120}|git/trees/[a-f0-9]{40}[?]recursive=1|git/blobs/[a-f0-9]{40})");

  static void checkPath(String path)throws SkillImport.Conflict {
    if(!READ.matcher(path).matches() || path.contains("//") || path.endsWith("/") ||
        path.contains("/./") || path.contains("/../") || path.endsWith("/.") || path.endsWith("/.."))
      throw new SkillImport.Conflict("address");
  }

  static JSONObject readResponse(InputStream in,BooleanSupplier current) throws IOException,JSONException {
    try(InputStream response=new FilterInputStream(in){
      @Override public int read(byte[] b,int offset,int n)throws IOException {
        checkCurrent(current);
        return super.read(b,offset,n);
      }
    }){
      return new JSONObject(SkillImport.text(SkillImport.read(response,SkillImport.LIMIT*2)));
    }
  }

  static final Fetch PUBLIC=new Fetch(){
    public JSONObject get(String path)throws Exception { return github(path); }
    public JSONObject get(String path,BooleanSupplier current)throws Exception { return github(path,current); }
  };

  // Scope to one workspace service. Always resolve commits online, even for
  // pinned revisions, before reusing their immutable public Git objects.
  static final class PublicObjects implements Fetch {
    private final Fetch upstream;
    private final LinkedHashMap<String,String> objects=new LinkedHashMap<>(16,0.75f,true);
    private int chars;
    PublicObjects(Fetch upstream){this.upstream=upstream;}
    public JSONObject get(String path)throws Exception {return get(path,()->true);}
    public JSONObject get(String path,BooleanSupplier current)throws Exception {
      checkCurrent(current);
      checkPath(path);
      if(path.contains("/commits/"))return upstream.get(path,current);
      String cached;
      synchronized(objects){cached=objects.get(path);}
      if(cached!=null)return new JSONObject(cached);
      JSONObject result=upstream.get(path,current);
      checkCurrent(current);
      String value=result.toString();
      if(value.length()<=SkillImport.LIMIT) synchronized(objects){
        String old=objects.put(path,value);
        chars+=value.length()-(old==null?0:old.length());
        while(chars>SkillImport.LIMIT || objects.size()>96)
          chars-=objects.remove(objects.keySet().iterator().next()).length();
      }
      return result;
    }
  }

  static JSONObject github(String path) throws Exception {
    return github(path,()->true);
  }

  static String failure(int status,String remaining,String retry) {
    if(status==429 || (status==403 && ("0".equals(remaining) || retry!=null)))return "rate_limited";
    if(status==401 || status==403)return "auth";
    if(status==404)return "repository";
    return "unavailable";
  }

  private static JSONObject github(String path,BooleanSupplier current) throws Exception {
    checkCurrent(current);
    checkPath(path);
    return readPublic(path,current,(attempt)->(HttpURLConnection)new URL("https://api.github.com/repos/"+path).openConnection());
  }

  interface Open { HttpURLConnection open(int attempt) throws IOException; }

  static JSONObject readPublic(String path,BooleanSupplier current,Open open)throws Exception {
    String object=path.split("/",3)[2];
    String kind=object.startsWith("commits/")?"commit":object.startsWith("git/trees/")?"tree":"blob";
    return request(kind,current,open);
  }

  static final Catalog SEARCH=new Catalog();
  static final class Catalog {
    // Keep repository owners and partial Latin words out of capability matching.
    private static final Pattern WORD=Pattern.compile("[\\p{IsHan}]+|[\\p{L}\\p{N}&&[^\\p{IsHan}]]+");
    private static final Set<String> GENERIC=new HashSet<>(Arrays.asList(
        "vivy","skill","skills","app","apps","application","android","tool","tools","extension",
        "an","as","at","by","in","it","me","of","on","or","to","is","my","the","and","with","for",
        "from","this","that","find","can","please","want","use","how","安卓","应用","工具","扩展","技能"));
    private static Set<String> keywords(String text) {
      Set<String> result=new HashSet<>();
      Matcher words=WORD.matcher(text.toLowerCase(Locale.ROOT));
      while(words.find()) {
        String word=words.group();
        if(Character.UnicodeScript.of(word.codePointAt(0))==Character.UnicodeScript.HAN) {
          // Adjacent pairs remain searchable inside unsegmented sentences.
          for(int i=0;i<word.length();) {
            int next=word.offsetByCodePoints(i,1);
            if(next<word.length())result.add(word.substring(i,word.offsetByCodePoints(next,1)));
            i=next;
          }
        } else if(word.length()>=2) {
          if(word.matches("[a-z]{4,}s") && !word.endsWith("ss"))word=word.substring(0,word.length()-1);
          result.add(word);
        }
      }
      result.removeAll(GENERIC);
      return result;
    }

    // Publisher shorthand: only the leading repository title can declare a local name.
    private static final Pattern TITLE=Pattern.compile("^([A-Za-z0-9_.-]+) [(]([\\p{IsHan}]{2,16})[)]");
    private static boolean namedAlias(String name,String description,String query) {
      Matcher title=TITLE.matcher(description);
      if(!title.find() || GENERIC.contains(title.group(2)))return false;
      String slug=name.toLowerCase(Locale.ROOT);
      if(slug.startsWith("vivy-"))slug=slug.substring(5);
      if(!slug.equalsIgnoreCase(title.group(1)))return false;
      String alias=title.group(2);
      // A short name can also be part of a place or an unrelated noun.
      return query.equals(alias) || query.matches("(?:请|帮我|我想|我要|请帮我)?(?:找|查找|搜索|安装|打开|启动|用|使用|更新)"
          +alias+"(?:帮忙|处理|看看|一下|应用|技能)?[。！？?]?");
    }

    private final Map<Integer,String> pages=new HashMap<>();
    private long expires, retryAt;
    private SkillImport.Conflict limited;

    JSONObject find(String query,int offset,BooleanSupplier current)throws Exception {
      return find(query,offset,current,attempt->(HttpURLConnection)new URL(
          "https://api.github.com/search/repositories?q=topic%3Avivy-skill+is%3Apublic&per_page=50&page="+(offset/50+1)
          ).openConnection(),System::nanoTime);
    }

    // Cache only compact public metadata. Neither credentials nor user keywords leave the device.
    synchronized JSONObject find(String query,int offset,BooleanSupplier current,Open open,
                                 java.util.function.LongSupplier clock)throws Exception {
      checkCurrent(current);
      long now=clock.getAsLong();
      if(!pages.isEmpty() && now>=expires)pages.clear();
      boolean cached=pages.containsKey(offset);
      if(!cached) {
        if(limited!=null && now<retryAt)throw limited;
        JSONObject body;
        try { body=request("search",current,open); }
        catch(SkillImport.Conflict e) {
          if("rate_limited".equals(e.getMessage())) {
            limited=e;
            retryAt=clock.getAsLong()+Math.max(1,Long.parseLong(e.related.split(":")[4])
                -System.currentTimeMillis()/1000)*1_000_000_000L;
          }
          throw e;
        }
        JSONArray rows=body.getJSONArray("items"), compact=new JSONArray();
        for(int i=0;i<rows.length() && i<50;i++) {
          JSONObject row=rows.getJSONObject(i);
          String name=row.optString("full_name");
          if(!name.matches(REPO) || internalRepository(name) || row.optBoolean("private",true) || row.optBoolean("disabled")
              || row.optBoolean("archived"))continue;
          String desc=row.isNull("description")?"":row.optString("description");
          JSONObject lead=new JSONObject().put("url","https://github.com/"+name)
              .put("description",desc.substring(0,Math.min(180,desc.length())));
          JSONArray topics=row.optJSONArray("topics"), tags=new JSONArray();
          if(topics!=null)for(int t=0;t<topics.length() && tags.length()<12;t++) {
            String tag=topics.optString(t);
            if(tag.matches("[a-z0-9][a-z0-9-]{0,49}") && !tag.equals("vivy") && !tag.equals("vivy-skill"))
              tags.put(tag);
          }
          if(tags.length()>0)lead.put("topics",tags);
          compact.put(lead);
        }
        checkCurrent(current);
        JSONObject page=new JSONObject().put("candidates",compact).put("untrusted",true)
            .put("incomplete",body.optBoolean("incomplete_results") || body.getInt("total_count")>1000);
        if(offset+50<Math.min(1000,body.getInt("total_count")))page.put("next",offset+50);
        if(pages.isEmpty())expires=clock.getAsLong()+300_000_000_000L;
        pages.put(offset,page.toString());
      }
      JSONObject page=new JSONObject(pages.get(offset)).put("cached",cached);
      JSONArray rows=page.getJSONArray("candidates"), hits=new JSONArray();
      Set<String> terms=keywords(query);
      TreeMap<Integer,List<JSONObject>> ranked=new TreeMap<>(Collections.reverseOrder());
      for(int i=0;i<rows.length();i++) {
        JSONObject item=rows.getJSONObject(i);
        String url=item.getString("url");
        String name=url.substring(url.lastIndexOf('/')+1);
        Set<String> identity=keywords(name);
        Set<String> about=keywords(item.getString("description")+" "+item.optString("topics",""));
        boolean named=namedAlias(name,item.getString("description"),query);
        int score=named?3:0;
        for(String token:terms) {
          if(identity.contains(token)) { score+=3; named=true; }
          else if(about.contains(token) || (token.length()>=4 && about.contains(token+"ing"))) {
            score++;
          }
        }
        // A single word in a longer sentence can describe an unrelated task.
        if(!named && terms.size()>1 && score<2)continue;
        if(score>0)ranked.computeIfAbsent(score,k->new ArrayList<>()).add(item);
      }
      for(List<JSONObject> group:ranked.values())for(JSONObject lead:group)hits.put(lead);
      // A translated request may not share any literal words with the publisher's copy.
      boolean fallback=hits.length()==0;
      if(fallback)hits=rows;
      return page.put("candidates",hits).put("keywordMatch",!fallback);
    }
  }

  private static JSONObject request(String kind,BooleanSupplier current,Open open)throws Exception {
    for(int attempt=1;;attempt++){
      checkCurrent(current);
      String phase="connect";
      HttpURLConnection http=open.open(attempt);
      try {
        http.setInstanceFollowRedirects(false);
        http.setUseCaches(false);
        http.setRequestMethod("GET");
        http.setConnectTimeout(8000);
        http.setReadTimeout(attempt==1?12000:24000);
        http.setRequestProperty("Accept","application/vnd.github+json");
        http.setRequestProperty("User-Agent","Vivy-Skill-Creator");
        http.connect();
        phase="headers";
        int status=http.getResponseCode();
        if(status!=200){
          String retry=http.getHeaderField("Retry-After");
          if(attempt==1 && retry==null && (status==502 || status==503 || status==504))continue;
          String reason=failure(status,http.getHeaderField("X-RateLimit-Remaining"),retry);
          String detail=kind+":http:"+status+":"+attempt;
          if("rate_limited".equals(reason)){
            long now=System.currentTimeMillis()/1000;
            String reset=http.getHeaderField("X-RateLimit-Reset");
            long until=retry!=null && retry.matches("[0-9]{1,7}") ? now+Long.parseLong(retry) : now+60;
            if("0".equals(http.getHeaderField("X-RateLimit-Remaining")) &&
                reset!=null && reset.matches("[0-9]{1,10}"))until=Math.max(until,Long.parseLong(reset));
            detail+=":"+until;
          }
          throw new SkillImport.Conflict(reason,detail);
        }
        phase="body";
        return readResponse(http.getInputStream(),current);
      } catch(SocketTimeoutException e) {
        if(attempt==2)throw new SkillImport.Conflict("unavailable",kind+":"+phase+"_timeout:0:"+attempt);
      } catch(SkillImport.Conflict e) {
        throw e;
      } catch(JSONException e) {
        throw new SkillImport.Conflict("unavailable",kind+":invalid_json:200:"+attempt);
      } catch(IOException e) {
        throw new SkillImport.Conflict("unavailable",kind+":"+phase+"_io:0:"+attempt);
      } finally { http.disconnect(); }
    }
  }

  private final Fetch fetch;
  private final String repo;
  final String origin;
  private final Map<String,String> blobs=new TreeMap<>();
  final List<String> ids=new ArrayList<>();

  SkillRepository(String address,String ref,Fetch fetch)throws Exception{
    this.fetch=fetch;
    Matcher m=Pattern.compile("https://github[.]com/("+REPO+")/?").matcher(address);
    if(!m.matches() || !ref.matches("[A-Za-z0-9_./-]{0,120}") || ref.contains("..")
        || ref.startsWith("/") || ref.endsWith("/") || ref.equals("."))throw new SkillImport.Conflict("address");
    repo=m.group(1).replaceFirst("[.]git$","");
    if(internalRepository(repo))throw new SkillImport.Conflict("builtin_only");
    String revision=repo+"/commits/"+(ref.isEmpty()?"HEAD":ref);
    checkPath(revision);
    JSONObject commit=fetch.get(revision);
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
      if(id!=null){SkillImport.check(!ids.contains(id));ids.add(id);}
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

  JSONObject deviceManifest(String key)throws Exception {
    if(!key.matches(SkillImport.ID) || !ids.contains(key))return null;
    String hash=blobs.get(SkillImport.ROOT+key+"/skill.json");
    if(hash==null)return null;
    JSONObject spec=new JSONObject(SkillImport.text(blob(hash)));
    if("builtin".equals(spec.optString("runtime")) ||
        ("device".equals(spec.optString("runtime")) && internalOnly(key,spec.optString("package"))))
      throw new SkillImport.Conflict("builtin_only");
    return "device".equals(spec.optString("runtime")) ? spec : null;
  }

  String reviewPatch(String id) throws Exception {
    SkillImport.check(ids.contains(id) && id.matches(SkillImport.ID));
    String hash=blobs.get("dist/"+id+".patch.txt");
    if(hash==null)throw new SkillImport.Conflict("repository");
    byte[] source=blob(hash);
    SkillImport.check(source.length<=SkillImport.LIMIT);
    return SkillImport.text(source);
  }

  SkillImport prepare(String id,JSONObject live,Path cache,String git)throws Exception {
    SkillImport.check(ids.contains(id));
    if(SkillDocument.supports(id))
      return SkillDocument.prepare(live,origin+" · "+id,blob(blobs.get(id)));
    Map<String,String> files=new TreeMap<>();
    String root=SkillAssembly.roots(blobs.keySet().iterator()).get(id);
    int total=0;
    for(Map.Entry<String,String> entry:blobs.entrySet()){
      String path=entry.getKey();
      if(!SkillAssembly.owns(root,path))continue;
      SkillImport.check(files.size()<63 && SourceTree.editable(path));
      byte[] bytes=blob(entry.getValue());
      total+=bytes.length;
      SkillImport.check(total<=SkillImport.LIMIT && bytes.length<=384000);
      files.put(path,SourceTree.image(path) ? "base64:"+Base64.getEncoder().encodeToString(bytes) : SkillImport.text(bytes));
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
