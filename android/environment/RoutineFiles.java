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
      if (!key.matches("description|prompt|android|java|jni") || doc.has(key)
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
    String[] guards=new String[then.length()+1];
    boolean conditional=false;
    for(int i=0;i<then.length();i++){
      JSONObject ref=then.getJSONObject(i);
      if(ref.has("when")){
        if(!"empty".equals(ref.opt("when")) && !"nonempty".equals(ref.opt("when")))
          throw new IllegalArgumentException("Expected empty or nonempty");
        guards[i+1]=ref.getString("when");
        conditional=true;
      }
      if(ref.length()!=(guards[i+1]==null?2:3) || !(ref.opt("name") instanceof String) || !(ref.opt("digest") instanceof String))
        throw new IllegalArgumentException("Expected name, digest and optional when");
      plan.add(prepare(new JSONObject().put("owner",owner).put("name",ref.get("name"))
          .put("digest",ref.get("digest")),currentOwner));
    }
    for(Invocation step:plan){
      String reason=runner.refusal(step);
      if(reason!=null)return new JSONObject().put("ok",false).put("code",reason);
    }
    StringBuilder revisions=new StringBuilder("routine-chain-v1"), proofs=new StringBuilder("routine-chain-v1");
    // Pin the entire conditional plan, including the unexecuted suffix. Preserve legacy hashes.
    for(int i=0;i<plan.size();i++){
      revisions.append('\n');
      if(guards[i]!=null)revisions.append(guards[i]).append(':');
      revisions.append(plan.get(i).digest);
    }
    if(conditional)proofs.append(":conditional:").append(revisions);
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
      try {
        Invocation call=step==first ? first : prepare(new JSONObject().put("owner",owner)
            .put("name",step.name).put("digest",step.digest).put("input",new JSONObject().put("stdin",text)),currentOwner);
        failure=runner.refusal(call);
        if(failure==null){
          JSONObject reply=runner.execute(call);
          if(reply.optBoolean("ok")){
            JSONObject data=reply.getJSONObject("data");
            String proof=reply.getString("proof");
            if(!reply.optBoolean("verified") || !"executed".equals(reply.opt("status")) ||
                !call.digest.equals(reply.opt("revision")) || !proof.matches("[0-9a-f]{64}") ||
                !owner.equals(data.opt("owner")) || !call.name.equals(data.opt("name")) ||
                !(data.opt("output") instanceof String output) || !StandardCharsets.UTF_8.newEncoder().canEncode(output))
              throw new IOException("Unconfirmed step");
            text=output;
            steps.put(new JSONObject().put("name",call.name).put("revision",call.digest).put("proof",proof));
            proofs.append('\n').append(proof);
            continue;
          }
          failure=reply.optString("code","unconfirmed");
        }
      } catch(Exception e) {
        failure=e instanceof SecurityException ? "denied" :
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
        if(doc.has("jni"))row.put("jni",doc.getString("jni"));
        if(doc.has("java"))row.put("program",true);
        if(doc.optBoolean("recoveryOnly"))row.put("recoveryOnly",true);
      } catch (JSONException invalid) { row.put("invalid",true); }
      rows.put(row);
    }
    JSONObject page=new JSONObject().put("owner",owner).put("routines",rows);
    if (offset+rows.length()<files.size()) page.put("next",offset+rows.length());
    return page;
  }
}
