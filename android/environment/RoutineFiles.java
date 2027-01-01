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
  private final Set<String> backups = new HashSet<>();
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

  void addBackup(String file,Read reader)throws IOException {
    add(file,reader);
    if(file.endsWith(".json"))backups.add(file.substring(0,file.length()-5));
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
      if (!key.matches("description|prompt|android|java|jni|output") || doc.has(key)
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
    if(doc.has("output") && !doc.getString("output").matches("image|video|audio|3d"))
      throw new JSONException("Invalid media output");
    if(doc.has("jni")){
      String ref=doc.getString("jni");
      if(doc.has("java") || doc.has("android") || !ref.matches("[a-z][a-z0-9_]{0,30}@[1-9][0-9]{0,18}/"+NAME))
        throw new JSONException("Invalid device Routine");
      doc.put("sourceDigest",Gateway.hash(ref.getBytes(StandardCharsets.UTF_8)));
    }
    if(doc.has("java")){
      String source=doc.getString("java");
      if(doc.has("android") || !StandardCharsets.UTF_8.newEncoder().canEncode(source) ||
          !StandardCharsets.UTF_8.newEncoder().canEncode(raw))throw new JSONException("Invalid Java routine");
      doc.put("sourceDigest",Gateway.hash(source.getBytes(StandardCharsets.UTF_8)));
    }
    // A previous copy can have the same digest as a live file. Only a saved file may run.
    if(backups.contains(name))doc.put("recoveryOnly",true)
        .put("next","Backup only. To restore, use save_routine with this digest and the original document fields. Read again before running.");
    return doc.put("owner",owner).put("name",name).put("digest",Gateway.hash(
        (scope+"\n"+owner+"\n"+name+"\n"+raw).getBytes(StandardCharsets.UTF_8)));
  }

  // Admission binds the data, not the authority to run. SkillGuide rechecks the live turn.
  static final class Invocation {
    final String owner, name, digest, stdin;
    final String javaSource,sourceDigest,jni;
    private final String script;

    private Invocation(JSONObject doc,String stdin) throws JSONException {
      owner=doc.getString("owner");
      name=doc.getString("name");
      digest=doc.getString("digest");
      script=doc.has("android") ? doc.getString("android") : null;
      if(doc.optBoolean("recoveryOnly"))throw new ConcurrentModificationException();
      javaSource=doc.has("java") ? doc.getString("java") : null;
      jni=doc.has("jni") ? doc.getString("jni") : null;
      sourceDigest=doc.has("sourceDigest") ? doc.getString("sourceDigest") : null;
      this.stdin=stdin;
    }

    boolean program() { return javaSource!=null; }

    String command() {
      if (script==null) throw new IllegalArgumentException("No Android command");
      return script;
    }

    JSONObject receipt(JSONObject result) throws Exception {
      return RoutineFiles.receipt("run_routine",result.put("owner",owner)
          .put("name",name).put("digest",digest),stdin);
    }
  }

  Invocation prepare(JSONObject request,String currentOwner) throws Exception {
    Object id=request.opt("owner"), name=request.opt("name"), digest=request.opt("digest");
    if (!(id instanceof String) || !owner.equals("current".equals(id) ? currentOwner : id)
        || !(name instanceof String) || !((String)name).matches(NAME)
        || !(digest instanceof String) || !((String)digest).matches("[a-f0-9]{64}"))
      throw new IllegalArgumentException("Invalid routine identity");
    String stdin="";
    if(request.has("input")) {
      JSONObject input=request.optJSONObject("input");
      if(input==null || input.length()!=1 || !(input.opt("stdin") instanceof String))
        throw new IllegalArgumentException("Expected stdin only");
      stdin=input.getString("stdin");
      // Match NativeProbeService's Binder limit. Reject lossy UTF-8 before proving the input.
      if(stdin.length()>96000 || !StandardCharsets.UTF_8.newEncoder().canEncode(stdin))
        throw new IllegalArgumentException("Invalid stdin");
    }
    JSONObject doc=load((String)name);
    if(!digest.equals(doc.getString("digest"))) throw new ConcurrentModificationException();
    return new Invocation(doc,stdin);
  }

  void requireCurrent(Invocation call)throws Exception{
    if(!owner.equals(call.owner))throw new SecurityException();
    JSONObject live=load(call.name);
    if(live.optBoolean("recoveryOnly") || !call.digest.equals(live.getString("digest")) ||
       !Objects.equals(call.sourceDigest,live.opt("sourceDigest")))throw new ConcurrentModificationException();
  }

  interface Runner {
    String refusal(Invocation call) throws Exception;
    JSONObject execute(Invocation call) throws Exception;
    // Zero-based expanded index. Durable runners reserve unseen slots atomically before
    // returning null. A reserved slot without a completed receipt must throw, never replay.
    default JSONObject resume(String plan,int index) throws Exception { return null; }
    default void checkpoint(String plan,int index,JSONObject reply) throws Exception {}
  }

  private static String hashText(String value)throws Exception{
    return Gateway.hash(value.getBytes(StandardCharsets.UTF_8));
  }

  // Match the executors' input proofs. Installation approval remains a live host check.
  private static String stepProof(Invocation call,JSONObject data)throws Exception{
    String proof=hashText(call.digest+"\n"+call.stdin);
    if(call.program()){
      if(!call.sourceDigest.equals(data.opt("sourceDigest")))throw new IOException("Changed source");
      return hashText("java-v1\n"+call.sourceDigest+"\n"+proof);
    }
    if(call.jni!=null){
      if(!call.jni.equals(data.opt("provider")))throw new IOException("Changed provider");
      return hashText("jni-v1\n"+data.getString("installation")+"\n"+proof);
    }
    return proof;
  }

  // Admit every reference before starting. Only text passes between steps, never command
  // arguments, a different owner, or permission to execute the next saved version.
  JSONObject run(JSONObject request,String currentOwner,Runner runner) throws Exception {
    Invocation first=prepare(request,currentOwner);
    if(!request.has("then")){
      String reason=runner.refusal(first);
      return reason==null ? runner.execute(first) : new JSONObject().put("ok",false).put("code",reason);
    }
    JSONArray then=request.optJSONArray("then");
    if(then==null || then.length()<1 || then.length()>2)throw new IllegalArgumentException("Expected one or two steps");
    List<Invocation> plan=new ArrayList<>();
    plan.add(first);
    final int limit=8;
    String[] guards=new String[limit];
    StringBuilder revisions=new StringBuilder("routine-chain-v1\n").append(first.digest);
    boolean extended=false;
    for(int i=0;i<then.length();i++){
      JSONObject ref=then.getJSONObject(i);
      String guard=null;
      if(ref.has("when")){
        if(!"empty".equals(ref.opt("when")) && !"nonempty".equals(ref.opt("when")))
          throw new IllegalArgumentException("Expected empty or nonempty");
        guard=ref.getString("when");
      }
      int repeat=1;
      if(ref.has("repeat")){
        Object value=ref.opt("repeat");
        if(!(value instanceof Integer || value instanceof Long) || ((Number)value).longValue()<1 ||
            ((Number)value).longValue()>4)throw new IllegalArgumentException("Expected repeat 1 to 4");
        repeat=((Number)value).intValue();
      }
      if(plan.size()+repeat>limit)throw new IllegalArgumentException("At most eight executions");
      if(ref.length()!=2+(guard==null?0:1)+(ref.has("repeat")?1:0) ||
          !(ref.opt("name") instanceof String) || !(ref.opt("digest") instanceof String))
        throw new IllegalArgumentException("Expected name, digest and optional when, repeat");
      Invocation step=prepare(new JSONObject().put("owner",owner).put("name",ref.get("name"))
          .put("digest",ref.get("digest")),currentOwner);
      revisions.append('\n');
      if(guard!=null)revisions.append(guard).append(':');
      if(repeat>1)revisions.append(repeat).append('*');
      revisions.append(step.digest);
      extended|=guard!=null || repeat>1;
      for(int round=0;round<repeat;round++){
        guards[plan.size()]=guard;
        plan.add(step);
      }
    }
    Invocation previous=null;
    for(Invocation step:plan){
      if(step==previous)continue;
      previous=step;
      String reason=runner.refusal(step);
      if(reason!=null)return new JSONObject().put("ok",false).put("code",reason);
    }
    // Each file digest already includes scope, owner, name and revision.
    String planId=hashText("routine-resume-v1\n"+owner+"\n"+hashText(first.stdin)+"\n"+revisions);
    StringBuilder proofs=new StringBuilder("routine-chain-v1");
    if(extended)proofs.append(":conditional:").append(revisions);
    JSONArray steps=new JSONArray();
    JSONObject result=new JSONObject().put("owner",owner).put("steps",steps);
    String text=first.stdin;
    for(int i=0;i<plan.size();i++){
      Invocation step=plan.get(i);
      if(guards[i]!=null && text.isEmpty()!="empty".equals(guards[i])){
        JSONArray skipped=new JSONArray();
        for(Invocation rest:plan.subList(i,plan.size()))
          skipped.put(new JSONObject().put("name",rest.name).put("revision",rest.digest));
        result.put("skipped",skipped).put("unmet",guards[i]);
        break;
      }
      String failure;
      boolean pending=false;
      try {
        Invocation call=step==first ? first : prepare(new JSONObject().put("owner",owner)
            .put("name",step.name).put("digest",step.digest).put("input",new JSONObject().put("stdin",text)),currentOwner);
        requireCurrent(call);
        failure=runner.refusal(call);
        if(failure==null){
          pending=true;
          JSONObject reply=runner.resume(planId,i);
          boolean resumed=reply!=null;
          if(!resumed)reply=runner.execute(call);
          if(Boolean.TRUE.equals(reply.opt("ok"))){
            JSONObject data=reply.getJSONObject("data");
            String proof=reply.getString("proof");
            if(!Boolean.TRUE.equals(reply.opt("verified")) || !"executed".equals(reply.opt("status")) ||
                !call.digest.equals(reply.opt("revision")) || !call.digest.equals(data.opt("digest")) ||
                !"ok".equals(data.opt("status")) || !proof.equals(stepProof(call,data)) ||
                !owner.equals(data.opt("owner")) || !call.name.equals(data.opt("name")) ||
                !(data.opt("output") instanceof String output) || !StandardCharsets.UTF_8.newEncoder().canEncode(output))
              throw new IOException("Unconfirmed step");
            if(!resumed)runner.checkpoint(planId,i,reply);
            JSONObject summary=new JSONObject().put("name",call.name).put("revision",call.digest).put("proof",proof);
            if(resumed)summary.put("resumed",true);
            text=output;
            steps.put(summary);
            proofs.append('\n').append(proof);
            continue;
          }
          failure=resumed?"unconfirmed":reply.optString("code","unconfirmed");
        }
      } catch(Exception e) {
        failure=pending ? "unconfirmed" : e instanceof SecurityException ? "denied" :
            e instanceof ConcurrentModificationException ? "stale" : "unconfirmed";
      }
      return new JSONObject().put("ok",false).put("code",steps.length()==0?failure:"partial")
          .put("data",new JSONObject().put("steps",steps).put("failedStep",steps.length()+1).put("cause",failure));
    }
    return new JSONObject().put("ok",true).put("verified",true).put("status","executed")
        .put("revision",Gateway.hash(revisions.toString().getBytes(StandardCharsets.UTF_8)))
        .put("proof",Gateway.hash(proofs.toString().getBytes(StandardCharsets.UTF_8)))
        .put("data",result.put("output",text));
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
    String query="";
    if(request.has("query")){
      if(!(request.get("query") instanceof String text) || !name.isEmpty() ||
          text.length()>120 || text.trim().isEmpty() || text.matches("(?s).*\\p{Cc}.*"))
        throw new IllegalArgumentException("Expected a short search without a name");
      query=text.trim().toLowerCase(Locale.ROOT);
    }
    if (!name.isEmpty()) {
      if (!name.matches(NAME)) throw new IllegalArgumentException();
      JSONObject doc=load(name);
      if (request.has("digest") && !request.getString("digest").equals(doc.getString("digest")))
        throw new ConcurrentModificationException();
      return doc;
    }
    if (request.has("digest")) throw new IllegalArgumentException();
    String cursor=request.optString("offset","0");
    boolean search=!query.isEmpty();
    // Bind search positions to the ordered names, not the mutable bodies.
    // Exact reads and execution still use the individual file digest.
    String suffix="";
    if(search){
      suffix="."+hashText(new JSONArray().put(scope).put(owner).put(query)
          .put(new JSONArray(files.keySet())).toString());
      if(!cursor.equals("0")){
        if(!cursor.endsWith(suffix))throw new ConcurrentModificationException();
        cursor=cursor.substring(0,cursor.length()-suffix.length());
      }
    }
    int offset=Integer.parseInt(cursor);
    if (offset<0 || offset>files.size()) throw new IllegalArgumentException();
    JSONArray rows=new JSONArray();
    int i=0, scanned=0;
    for (String id : files.keySet()) {
      if (i++ < offset) continue;
      if (rows.length()==12 || scanned==48) break;
      scanned++;
      JSONObject row=new JSONObject().put("name",id);
      String digest=null;
      try {
        JSONObject doc=load(id);
        digest=doc.getString("digest");
        if(doc.has("output"))row.put("output",doc.getString("output"));
        row.put("description",doc.getString("description")).put("script",doc.has("android"));
        if(doc.has("jni"))row.put("jni",doc.getString("jni"));
        if(doc.has("java"))row.put("program",true);
        if(doc.optBoolean("recoveryOnly"))row.put("recoveryOnly",true);
      } catch (JSONException invalid) { row.put("invalid",true); }
      if(search){
        if(!query.equals(row.optString("output")) && !id.contains(query)
            && !row.optString("description").toLowerCase(Locale.ROOT).contains(query))continue;
        if(!row.optBoolean("invalid"))row.put("digest",digest);
      }
      rows.put(row);
    }
    JSONObject page=new JSONObject().put("owner",owner).put("routines",rows);
    if(search)page.put("scanned",scanned);
    int next=offset+scanned;
    if(next<files.size()) {
      if(search)page.put("next",next+suffix);
      else page.put("next",next);
    }
    return page;
  }
}
