package app.vivy.android;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Local same-mount receipts. Never persist arguments, labels, diagnostics, source or pixels here. */
final class VerificationRuns {
  private static final String ID="[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}";
  private static final long AGE=7L*86400000;
  static String hash(String value) throws Exception {
    return Gateway.hash(value.getBytes(StandardCharsets.UTF_8));
  }
  static String source(JSONObject files) throws Exception {
    TreeSet<String> paths=new TreeSet<>();
    files.keys().forEachRemaining(paths::add);
    StringBuilder input=new StringBuilder();
    for(String path:paths) input.append(path.length()).append(':').append(path).append(hash(files.getString(path)));
    return hash(input.toString());
  }
  private static String scope(JSONObject target) throws Exception {
    if(target.optBoolean("unavailable")) throw new IOException("Unavailable project");
    return hash(target.getString("id")+"\n"+target.getString("path"));
  }
  private static JSONObject numbers(JSONObject values,String keys) throws JSONException {
    JSONObject out=new JSONObject();
    if(values!=null)for(String key:keys.split(" ")) {
      Object v=values.opt(key);
      if(v instanceof Number || v instanceof Boolean) out.put(key,v);
    }
    return out;
  }
  private static File[] newest(File dir) {
    File[] files=dir.listFiles(f->f.getName().matches(ID));
    if(files==null)return new File[0];
    Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
    return files;
  }

  static synchronized JSONObject record(File cacheDir,JSONObject target,String thread,String task,
      String runId,String engine,JSONObject environment,String sourceSha256,JSONObject receipt,long elapsedMs) throws Exception {
    if(!runId.matches(ID)||!engine.matches("[a-z_]{1,24}")||!sourceSha256.matches("[a-f0-9]{64}"))
      throw new IOException("Invalid verification identity");
    String project=scope(target);
    JSONObject data=receipt.optJSONObject("data");
    if(data==null)data=new JSONObject();
    String verdict=receipt.optBoolean("ok")?"passed":receipt.optString("code");
    if(!Arrays.asList("passed","check_failed","inconclusive","invalid","render_failed","stale").contains(verdict))
      verdict="failed";
    if(!receipt.optBoolean("ok") && verdict.equals("passed"))verdict="failed";
    if(receipt.optBoolean("ok") && engine.equals("render")) {
      verdict="rendered";
      JSONArray steps=data.optJSONArray("steps");
      if(steps!=null)for(int i=0;i<steps.length();i++)
        if("expect".equals(steps.getJSONObject(i).optString("action")) && steps.getJSONObject(i).optBoolean("accepted"))
          verdict="asserted";
      JSONObject motion=data.optJSONObject("timeline");
      if(motion!=null && "pass".equals(motion.optString("verdict")))verdict="asserted";
      if(data.optBoolean("settle_timeout"))verdict="inconclusive";
    }
    JSONObject brief=new JSONObject().put("runId",runId).put("engine",engine).put("result",verdict)
        .put("ms",elapsedMs).put("at",System.currentTimeMillis());
    String scenario=environment.optString("scenario");
    if(scenario.matches("[a-zA-Z0-9_-]{1,48}"))brief.put("scenario",scenario);
    JSONObject detail=new JSONObject().put("summary",brief).put("project",project)
        .put("revision",target.getString("revision")).put("sourceSha256",sourceSha256)
        .put("session",hash(thread)).put("task",hash(task))
        .put("environment",numbers(environment,"api build density width height font"))
        .put("metrics",numbers(data,"passed failedStep prepare_ms compile_ms link_ms run_ms render_ms capture_ms width height density font settle_timeout"))
        .put("sample",numbers(data.optJSONObject("sample"),"wallMs cpuMs threadCpuMs heapBytes heapDeltaBytes nativeBytes readBytes writeBytes threads frameIntervals maxFrameGapMs"))
        .put("fixture",numbers(data.optJSONObject("fixture"),"planned consumed matched"))
        .put("baseline",numbers(data.optJSONObject("baseline"),"passed maxWallMs actualMs"))
        .put("motion",numbers(data.optJSONObject("timeline"),
            "count peakJumpDp estimatedMissed peakFrame failureFrame sampleCpuUs sampleWallUs maxSampleUs bitmapBytes indexBytes sheetBytes elapsedMs images"));
    JSONObject motion=data.optJSONObject("timeline");
    if(motion!=null && Arrays.asList("pass","fail","inconclusive").contains(motion.optString("verdict")))
      detail.getJSONObject("motion").put("verdict",motion.getString("verdict"));
    for(String key:new String[]{"caseSha256","inputSha256"})
      if(environment.optString(key).matches("[a-f0-9]{64}"))detail.put(key,environment.getString(key));
    File dir=new File(cacheDir,"verification-runs");
    Files.createDirectories(dir.toPath());
    File dest=new File(dir,runId);
    // Synchronized readers never see a partial write. Ignore incomplete receipts after a crash.
    Files.write(dest.toPath(),detail.toString().getBytes(StandardCharsets.UTF_8),java.nio.file.StandardOpenOption.CREATE_NEW);
    int kept=1;
    for(File f:newest(dir))if(!dest.equals(f)&&(expired(f)||++kept>64))f.delete();
    return brief;
  }
  private static boolean expired(File file) {return file.lastModified()<System.currentTimeMillis()-AGE;}

  // Hash only a requested, surviving artifact. Preview images can be much larger than the receipt.
  private static JSONObject artifact(File file,String path) throws Exception {
    if(!Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS))return null;
    java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
    long size=0;
    try(InputStream in=Files.newInputStream(file.toPath())) {
      byte[] buf=new byte[32768];
      for(int n;(n=in.read(buf))!=-1;) {
        digest.update(buf,0,n);
        size+=n;
      }
    }catch(IOException deleted){return null;}
    StringBuilder hex=new StringBuilder();
    for(byte b:digest.digest())hex.append(String.format(Locale.ROOT,"%02x",b));
    return new JSONObject().put("path",path).put("bytes",size).put("sha256",hex.toString());
  }

  static synchronized JSONObject read(File cacheDir,JSONObject target,String id,int offset) throws Exception {
    String project=scope(target);
    if(!id.isEmpty()&&!id.matches(ID)||offset<0||offset>64)throw new IOException("Invalid run query");
    JSONObject out=new JSONObject();
    JSONArray rows=new JSONArray();
    int count=0;
    for(File file:newest(new File(cacheDir,"verification-runs"))) {
      if(expired(file)){file.delete();continue;}
      if(!id.isEmpty()&&!id.equals(file.getName()))continue;
      JSONObject detail;
      try {
        if(file.length()>16384)continue;
        detail=new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));
      } catch(IOException|JSONException bad){continue;}
      if(!project.equals(detail.optString("project")))continue;
      if(!id.isEmpty()) {
        JSONArray artifacts=new JSONArray();
        if("render".equals(detail.getJSONObject("summary").getString("engine")))
          for(String name:new String[]{"frame.png","timeline.json","timeline.png"}) {
            String path="ui-preview/"+id+"/"+name;
            JSONObject item=artifact(new File(cacheDir,path),path);
            if(item!=null)artifacts.put(item);
          }
        return detail.put("artifacts",artifacts).put("sameRevision",target.getString("revision").equals(detail.getString("revision")));
      }
      if(count++<offset)continue;
      if(rows.length()==5){out.put("next",offset+5);break;}
      rows.put(detail.getJSONObject("summary"));
    }
    if(!id.isEmpty())return null;
    return out.put("runs",rows);
  }
}
