package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.json.*;

// Only typed metadata crosses the writer queue. TurnStore owns all task state.
final class SessionLog {
  static final int SEGMENT=1024*1024, KEEP=16;
  private static final ScheduledExecutorService writer=Executors.newSingleThreadScheduledExecutor(r->{
    Thread t=new Thread(r,"VivyTrace"); t.setDaemon(true);return t;
  });
  private static final Semaphore capacity=new Semaphore(8192);
  private static final AtomicLong dropped=new AtomicLong();
  private static File dir;
  private static FileOutputStream file;
  private static BufferedOutputStream out;
  private static long seq,bytes;
  private static boolean dirty;
  private static final Set<String> states=new HashSet<>(Arrays.asList("start","ok","error","cancelled","waiting","end"));
  private static final Set<String> kinds=new HashSet<>(Arrays.asList("usage","read","discovery","assessment","feedback","startup","dispatch","crash","turn","model","tool","build","recovery","retry","install","export","checkpoint","cancel","platform"));
  private static final java.util.regex.Pattern safeCode=java.util.regex.Pattern.compile(
      "(?:rg|find|grep|sed|cat|ls|git|pwd|head|tail|javac|diff|patch)(?:[+](?:rg|find|grep|sed|cat|ls|git|pwd|head|tail|javac|diff|patch)){0,3}"
      +"|no_match|missing_member|filtered_member|empty_page"
      +"|crash_(?:linkage|memory|stack|permission|state|argument|io|null|runtime|other)"
      +"|layout_(?:live|probe|visit)_(?:private|window|paused)"
      +"|room_(?:snapshot|pool|prepare|lease|spawn|initialized|thread|text|choice|multiple|event|option|question|routed|visible|context|handoff|submit|dispatch|wire|schema|first)"
      +"|location_(?:fix|timeout|stale|stale_or_inaccurate|invalid_time|invalid_accuracy|invalid_max_age|location_disabled|scope_changed|no_location_service|foreground_required|no_eligible_provider|provider_rejected|provider_restricted|permission_changed|system_restricted|interrupted|pending|first_request|retry_allowed|denied|dismissed_or_blocked|settings_required|already_requested|no_fix)|launch_(?:versions|scheduler|attachments|session|workspace|builder|mount|layout|worker|screen|presented)|schedule_registered|schedule_unconfirmed|schedule_triggered|notification_blocked|notification_posted|notification_failed|notification_opened|notification_navigation_requested|context_compaction|local_delivery|media_interrupted|superseded|child_exit|rpc_eof|rpc_invalid|rpc_rejected|rpc_unknown|rpc_connect|rpc_stream_connect|rpc_stream_lost|rpc_stream_exhausted|turn_failed|turn_interrupted|turn_invalid|turn_empty|rpc_json|empty_session|rpc_io|rpc_binding|reply_reused|list|read|search|patch|write|android_shell|project_list|project_read|project_search|project_edit|core_info|response_limit/(?:transport|json|payload|event|tool_name|tool_args)|source_permission_required|source_permission_not_granted|android_confirmation|input|output|repeat|search|load|verified|pending|active|apply_patch|disk_usage|disk_cleanup|schedule|session_log|session_history|task_delegate|task_status|task_review|workspace_list|workspace_read|vivy_application|workspace_open|workspace_create_android|project_export|project_install|agent_test|verify_live|check_build|export_apk|install_update|skill_call|app_operation|dynamic|completed|failed|paused|cancelled|waiting|interrupted|provider_failed"
      +"|tools_unsupported(?:/unsupported_parameter)?"
      +"|(?:image_input_unsupported|model_unavailable|effort_unavailable|continuation|tool_pair|tool_format|protocol|incomplete_stream|refusal|configuration|context_limit|auth|timeout|plan_limit|plan_background|plan_unavailable|quota|rate_limit|unavailable|service|response_limit|core_start|core_event|core_request|core_receipt|core_response|core_timeout|core_closed|reasoning_only|network|io|changed|tls|truncated|empty|empty_plan|unsupported_tool)(?:/(?:invalid_request_error|invalid_request|invalid_parameter|invalid_api_key|context_length_exceeded|rate_limit_exceeded|insufficient_quota|server_error|authentication_error|bad_request))?");
  static void start(File base) { start(base,""); }
  static void start(File base,String packageName) { start(base,packageName,()->0L); }
  private static long runningBuild;
  static synchronized void start(File base,String packageName,java.util.concurrent.Callable<Long> version) {
    if(dir!=null)return;
    dir=new File(base,"diagnostics");
    writer.execute(()->{
      try {
        try { runningBuild=version.call(); } catch(Exception unavailable) { runningBuild=0; }
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
        // A killed process may leave a staged replacement. Never promote it on restart.
        File[] abandoned=dir.listFiles((d,n)->n.matches("log-trim-[0-9]+[.]tmp"));
        if(abandoned!=null)for(File temp:abandoned)temp.delete();
        File[] files=segments();
        if(files.length>0) {
          File last=files[files.length-1];
          try(RandomAccessFile f=new RandomAccessFile(last,"rw")) {
            seq=Long.parseLong(last.getName().substring(0,19))-1;
            long valid=0;
            String line;
            while((line=f.readLine())!=null) {
              try {
                if(!line.endsWith("}"))break;
                seq=Math.max(seq,new JSONObject(line).getLong("seq"));
                valid=f.getFilePointer();
              }catch(JSONException invalid){break;}
            }
            f.setLength(valid);
            if(valid>0){f.seek(valid-1);if(f.read()!='\n')f.write('\n');}
          }
          open(last);
        }
      }catch(Exception ignored){dropped.incrementAndGet();}
    });
    writer.scheduleWithFixedDelay(SessionLog::flush,200,200,TimeUnit.MILLISECONDS);
    SessionLog global=new SessionLog("","","");
    global.app=id(packageName);
    global.event("startup","start","","",0,0,0,0);
    Thread.UncaughtExceptionHandler handler=Thread.getDefaultUncaughtExceptionHandler();
    if(handler!=null)Thread.setDefaultUncaughtExceptionHandler((t,e)->{
      try {
        global.event("crash","error","",crashCategory(e),0,0,0,0);
        if(!t.getName().equals("VivyTrace")) writer.submit(SessionLog::flush).get(180,TimeUnit.MILLISECONDS);
      }catch(Throwable ignored){}finally{handler.uncaughtException(t,e);}
    });
  }
  // Never include exception messages, class names, stack frames or source paths.
  static String crashCategory(Throwable error) {
    String category="crash_other";
    for(int i=0;i<8 && error!=null;i++,error=error.getCause()) {
      if(error instanceof OutOfMemoryError)return "crash_memory";
      if(error instanceof StackOverflowError)return "crash_stack";
      if(error instanceof LinkageError || error instanceof ClassNotFoundException)return "crash_linkage";
      if(error instanceof SecurityException)return "crash_permission";
      if(error instanceof IOException)return "crash_io";
      if(error instanceof IllegalStateException)category="crash_state";
      else if(error instanceof IllegalArgumentException)category="crash_argument";
      else if(error instanceof NullPointerException)category="crash_null";
      else if(error instanceof RuntimeException && i==0)category="crash_runtime";
    }
    return category;
  }
  private static File[] segments() {
    File[] all=dir.listFiles((d,n)->n.matches("[0-9]{19}[.]jsonl"));
    if(all==null)return new File[0];
    Arrays.sort(all);return all;
  }
  private static void open(File f)throws IOException {
    if(out!=null)out.close();
    file=new FileOutputStream(f,true);
    out=new BufferedOutputStream(file,65536);
    bytes=f.length();
    File[] parts=segments();
    for(int i=0;i<parts.length-KEEP;i++)if(!parts[i].delete())throw new IOException();
  }
  private static void flush() {
    if(!dirty)return;
    try {out.flush();file.getFD().sync();dirty=false;}
    catch(Exception e){dropped.incrementAndGet();}
  }
  final String project,chat,turn;
  private static final String RUN=span();
  private long build;
  private String task="",handoff="";
  private String app="",skill="";
  SessionLog skill(String namespace) {
    SessionLog tagged=new SessionLog(this);
    tagged.skill=id(namespace);
    return tagged;
  }
  private SessionLog(SessionLog source) {
    task=source.task;handoff=source.handoff;chat=source.chat;turn=source.turn;project=source.project;build=source.build;app=source.app;
  }
  static String id(String value) {
    return value==null||value.isEmpty()?"":UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString();
  }
  SessionLog(String project,String chat,String turn) {
    this.project=id(project);this.chat=id(chat);this.turn=id(turn);this.task=this.turn;
  }
  private SessionLog(String scope,String thread) {
    project=scope; chat=id(thread); turn="";
  }
  static SessionLog session(String scope,String thread) {
    if(thread==null||thread.isEmpty()||!scope.matches("[0-9a-f-]{36}|"))throw new IllegalArgumentException();
    return new SessionLog(scope,thread);
  }
  static SessionLog of(Main a) {
    JSONObject t=a.task==null?new JSONObject():a.task;
    return forTask(a,a.thread,t);
  }
  static SessionLog forTask(Main a,String thread,JSONObject t){
    SessionLog scope=new SessionLog(t.optString("projectId"),thread,t.optString("taskId"));
    scope.task=id(t.optString("originTaskId",t.optString("taskId")));
    JSONObject transfer=t.optJSONObject("transfer"), receipt=t.optJSONObject("installedReceipt");
    scope.handoff=id(transfer!=null?transfer.optString("id"):receipt!=null?receipt.optString("transaction"):"");
    scope.app=id(a.getPackageName());
    scope.build=a.versions==null?0:a.versions.code;
    return scope;
  }
  void scheduled(String status,String code,int rule) {
    if(rule>0)event("platform",status,"schedule/"+rule,code,0,0,0,0);
  }
  static void startup(String name,long build,String span,String phase,String status,boolean window,long elapsed) {
    layout(name,build,span,"launch_"+phase,status,window?1:0,elapsed);
  }
  static void layout(String name,long build,String span,String code,String status,int count,long elapsed) {
    SessionLog log=new SessionLog("","","");
    log.app=id(name);
    log.build=build;
    log.event("startup",status,span,code,0,count,0,elapsed);
  }
  // The generated source UUID links the room outbox to the host turn. It
  // never becomes a session identity, and is never retained as plaintext.
  private static boolean sourceId(String id) {
    try { return UUID.fromString(id).toString().equals(id); }
    catch(IllegalArgumentException invalid){return false;}
  }
  static void roomSubmit(Main host,String source,int goalChars,int guidanceChars){
    if(!sourceId(source))return;
    forTask(host,"",new JSONObject()).event("feedback","start",source,"room_submit",0,goalChars,0,0,-1,guidanceChars);
  }
  void roomDispatch(JSONObject task){
    String source=task.optString("roomOrigin");
    if(task.optBoolean("roomForeground") && sourceId(source))
      event("feedback","start",source,"room_dispatch",0,0,0,0);
  }

  // One per root transport attempt. A completed write is not proof of
  // acceptance. The model terminal event and public turn receipt remain separate.
  final class RoomAttempt {
    private final String request;
    private final long start;
    private boolean first;
    RoomAttempt(String request,long start){this.request=request;this.start=start;}
    void sent(int payloadBytes,int items,int tools,int toolBytes){
      event("feedback","ok",request,"room_wire",0,items,payloadBytes,(System.nanoTime()-start)/1000000);
      event("feedback","ok",request,"room_schema",0,tools,toolBytes,0);
    }
    void output(String text){
      if(first || text==null || text.isBlank())return;
      first=true;
      event("feedback","ok",request,"room_first",0,text.length(),0,(System.nanoTime()-start)/1000000);
    }
  }
  static String span(){return UUID.randomUUID().toString();}
  static String operation(String command) {
    StringJoiner labels=new StringJoiner("+");
    java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?:^|[\\s'|;])((?:rg|find|grep|sed|cat|ls|git|pwd|head|tail|javac|diff|patch))(?=\\s|$)").matcher(command);
    for(int i=0;i<4 && m.find();i++)labels.add(m.group(1));
    return labels.toString();
  }
  void event(String kind,String status,String span,String code,int http,int count,int size,long ms) {
    event(kind,status,span,code,http,count,size,ms,-1,-1);
  }
  void event(String kind,String status,String span,String code,int http,int count,int size,long ms,int received,int retained) {
    event(kind,status,span,code,http,count,size,ms,received,retained,null);
  }
  void event(String kind,String status,String span,String code,int http,int count,int size,long ms,int received,int retained,JSONObject diagnostic) {
    if(dir==null || !kinds.contains(kind) ||
        !states.contains(status))return;
    if(!capacity.tryAcquire()){dropped.incrementAndGet();return;}
    long at=System.currentTimeMillis(),mono=System.nanoTime();
    writer.execute(()->{
      try{
        if(out==null||bytes>=SEGMENT)open(new File(dir,String.format(Locale.ROOT,"%019d.jsonl",seq+1)));
        JSONObject row=new JSONObject().put("seq",++seq).put("at",at).put("monoNs",mono)
            .put("schema",2).put("run",RUN).put("eventId",RUN+"/"+seq).put("task",task).put("handoff",handoff)
            .put("app",app).put("build",build>0?build:runningBuild).put("skill",skill)
            .put("project",project).put("session",chat).put("turn",turn).put("kind",kind)
            .put("span",kind.equals("turn")?turn:span.isEmpty()?span():id(span))
            .put("parent",kind.equals("turn")?chat:turn).put("status",status)
            .put("code",safeCode.matcher(code).matches()?code:"").put("http",http).put("bytes",size).put("ms",ms);
        String field=switch(kind){
          case "model" -> status.equals("start")?"inputItems":status.equals("ok")?"availableTools":"retryIndex";
          case "recovery" -> code.equals("child_exit")?"exitCode":"count";
          case "tool" -> code.equals("session_log")?"records":"exitCode";
          default -> "count";
        };
        if(!kind.equals("tool")||!status.equals("start"))row.put(field,count);
        if(diagnostic!=null && kind.equals("turn") && diagnostic.has("answeredOnly"))
          row.put("answeredOnly",diagnostic.optBoolean("answeredOnly"));
        if(diagnostic!=null && kind.equals("model") && status.equals("error"))row.put("requestDiagnostic",diagnostic);
        if(code.equals("room_submit") && retained>=0)row.put("guidanceChars",retained);
        if(received>=0)row.put("receivedBytes",received).put("retainedChars",retained);
        long loss=dropped.getAndSet(0);
        if(loss>0)row.put("lost",loss);
        byte[] line=(row+"\n").getBytes(StandardCharsets.UTF_8);
        out.write(line);bytes+=line.length;dirty=true;
        if(status.equals("error")||kind.equals("turn")&&!status.equals("start"))flush();
      }catch(Exception ignored){dropped.incrementAndGet();}
      finally{capacity.release();}
    });
  }

  // A flush barrier fixes both the file list and read lengths. Scans run on callers' workers.
  static long watermark() throws Exception {
    return writer.submit(()->{flush();return seq;}).get(5,TimeUnit.SECONDS);
  }
  // Open retained files before rotation can unlink them. At most KEEP handles,
  // no buffered rows or locks held by the writer while a slow reader consumes them.
  private static final class Inputs implements Closeable {
    private final Map<File,FileInputStream> files=new HashMap<>();
    private boolean closed;
    synchronized void pin(File part) throws IOException {
      if(closed)throw new IOException("Log snapshot expired");
      files.put(part,new FileInputStream(part));
    }
    FileInputStream take(File part) throws IOException {
      FileInputStream stream=files.remove(part);
      return stream!=null?stream:new FileInputStream(part);
    }
    @Override public synchronized void close() {
      closed=true; // The flush barrier could still be queued after a timeout.
      for(FileInputStream f:files.values())try{f.close();}catch(IOException ignored){}
    }
  }
  private Map<File,Long> snapshot(Inputs inputs) throws Exception {
    if(dir==null)throw new IOException();
    return writer.submit(()->{
      flush(); Map<File,Long> result=new LinkedHashMap<>();
      for(File part:segments()){
        if(inputs!=null)inputs.pin(part);
        result.put(part,part.length());
      }
      return result;
    }).get(5,TimeUnit.SECONDS);
  }
  // Scans and staging stay off the append lane. Only sealed-file swaps run on it.
  private static final Object retentionLock=new Object();
  JSONObject trim(long before,Set<String> completed,String preview,java.util.function.BooleanSupplier current)throws Exception {
    synchronized(retentionLock){
      try(LogRetention plan=new LogRetention(project,before)){
        plan.prepare(snapshot(null),completed,preview!=null);
        if(preview==null)return plan.finish(null);
        Future<JSONObject> swap=writer.submit(()->current.getAsBoolean()?plan.finish(preview):
            new JSONObject().put("error","log_scope_changed"));
        boolean interrupted=false;
        try {
          for(;;)try{return swap.get();}catch(InterruptedException e){interrupted=true;}
        } finally {if(interrupted)Thread.currentThread().interrupt();}
      }
    }
  }

  String previousFailure() throws Exception {
    try(Inputs inputs=new Inputs()){
      return previousFailure(inputs);
    }
  }
  private String previousFailure(Inputs inputs) throws Exception {
    List<Map.Entry<File,Long>> files=new ArrayList<>(snapshot(inputs).entrySet());
    Collections.reverse(files);
    for(Map.Entry<File,Long> part:files) {
      JSONObject last=null;
      try(BufferedReader r=new BufferedReader(new InputStreamReader(inputs.take(part.getKey()),StandardCharsets.UTF_8))) {
        long left=part.getValue();
        while(left>0){
          String line=r.readLine(); if(line==null)break;
          left-=line.getBytes(StandardCharsets.UTF_8).length+1; if(left<0)break;
          if(!line.contains("\"session\":\""+chat+"\"")||!line.contains("\"project\":\""+project+"\"")
              ||!line.contains("\"kind\":\"model\""))continue;
          JSONObject event=new JSONObject(line);
          if(!turn.equals(event.optString("turn"))&&!event.optString("status").equals("start"))last=event;
        }
      }
      if(last!=null)return last.optString("status").equals("error")?
          "model request HTTP "+last.optInt("http")+" "+last.optString("code")+" seq "+last.optLong("seq")+" turn "+last.optString("turn"):"";
    }
    return "";
  }
  // Aggregate the same filtered retained records without returning raw rows to the model.
  // An attempt ending is distinct from a verified installation or user acceptance.
  private static final class Metrics {
    final Map<String,String[]> endings=new LinkedHashMap<>();
    final Map<String,JSONObject> lastFailure=new HashMap<>();
    final Map<String,int[]> bySkill=new TreeMap<>();
    // One span per transport attempt. Retention may leave either endpoint alone.
    final Set<String> modelStarts=new HashSet<>(),modelEnds=new HashSet<>();
    int events,errors,cancelledModels,modelResponses,toolResults,completed,installed;
    long modelMs,first,last,lost,firstFeedbackMs;
    long inTokens,outTokens,loadedBytes;
    int inputs,outputs,reads,repeatedReads,toolSuccess;
    long longestGap;
    final Map<String,Long> workClock=new HashMap<>();
    final Set<String> completedTools=new HashSet<>();
    int http,http400,noResponse,feedbackSamples,repeat,discovery;
    final Map<String,String> assessments=new HashMap<>();
    private static final class First {
      final String run;
      final long time;
      First(JSONObject row){run=row.optString("run");time=row.optLong("monoNs");}
    }
    final Map<String,First> starts=new HashMap<>();
    void add(JSONObject row) {
      events++;
      String kind=row.optString("kind"),status=row.optString("status");
      if(first==0)first=row.optLong("at");
      last=row.optLong("at");
      lost+=row.optLong("lost");
      String task=row.optString("task"),code=row.optString("code");
      String identity=row.optString("session")+"/"+row.optString("turn");
      String cycle=row.optString("run")+"/"+identity;
      if(kind.equals("assessment")&&!task.isEmpty())assessments.put(task,code);
      // A turn survives process replacement. A null value means its first
      // feedback was already seen, even if retention removed the start.
      if(kind.equals("turn")&&status.equals("start")&&!starts.containsKey(identity))
        starts.put(identity,new First(row));
      if(kind.equals("feedback") && !code.startsWith("room_")){
        First start=starts.put(identity,null);
        long now=row.optLong("monoNs");
        if(start!=null && start.run.equals(row.optString("run")) && now>=start.time){
          feedbackSamples++;firstFeedbackMs+=(now-start.time)/1000000;
        }
      }
      if(kind.equals("usage")&&code.equals("input")){inputs++;inTokens+=row.optLong("count");}
      if(kind.equals("usage")&&code.equals("output")){outputs++;outTokens+=row.optLong("count");}
      if(kind.equals("read")){reads++;if(code.equals("repeat"))repeatedReads++;}
      if(kind.equals("turn")&&status.equals("start"))workClock.put(cycle,row.optLong("monoNs"));
      if(workClock.containsKey(cycle)) {
        long now=row.optLong("monoNs");
        longestGap=Math.max(longestGap,(now-workClock.get(cycle))/1000000);
        if(kind.equals("turn")&&!status.equals("start"))workClock.remove(cycle);
        else if((kind.equals("tool")&&status.equals("ok")&&code.equals("apply_patch"))||
                (kind.equals("build")&&status.equals("ok"))||
                (kind.equals("read")&&code.isEmpty()))workClock.put(cycle,now);
      }
      if(kind.equals("discovery")){loadedBytes+=row.optLong("bytes");discovery++;if(code.equals("repeat"))repeat++;}
      if(status.equals("error"))errors++;
      if(kind.equals("turn")&&row.optString("code").equals("completed"))completed++;
      if(kind.equals("turn") && !row.optString("turn").isEmpty() &&
          (status.equals("error") || status.equals("cancelled") || status.equals("end")&&code.equals("completed"))){
        String day=java.time.Instant.ofEpochMilli(row.optLong("at")).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString();
        endings.put(identity,new String[]{day,status});
      }
      if(kind.equals("install")&&status.equals("ok"))installed++;
      if(kind.equals("model")){
        String span=row.optString("span");
        String key=cycle+"/"+row.optString("project")+"/"+(span.isEmpty()?"seq:"+row.optLong("seq"):span);
        if(status.equals("start"))modelStarts.add(key);
        if(status.equals("ok")||status.equals("error")||status.equals("cancelled")){
          if(!modelEnds.add(key))return;
          modelMs+=row.optLong("ms");
          if(status.equals("cancelled"))cancelledModels++;
          else {
            modelResponses++;
            if(row.optInt("http")>0){http++;if(row.optInt("http")==400)http400++;}else noResponse++;
          }
        }
        return;
      }
      if(!status.equals("ok")&&!status.equals("error"))return;
      if(kind.equals("tool")&&completedTools.add(cycle+"/"+row.optString("span"))){
        toolResults++;
        String skill=row.optString("skill");
        if(!skill.isEmpty()){
          int[] stats=bySkill.computeIfAbsent(skill,k->new int[2]);
          stats[1]++;
          if(status.equals("ok"))stats[0]++; else lastFailure.put(skill,row);
        }
        if(status.equals("ok"))toolSuccess++;
      }
    }
    JSONObject result() throws JSONException {
      int verified=Collections.frequency(assessments.values(),"verified");
      int failed=Collections.frequency(assessments.values(),"failed");
      int pending=Collections.frequency(assessments.values(),"pending");
      int n=verified+failed+pending;
      JSONObject evaluation=new JSONObject().put("verified",verified).put("failed",failed).put("pending",pending)
          .put("active",Collections.frequency(assessments.values(),"active"))
          .put("cancelled",Collections.frequency(assessments.values(),"cancelled"))
          .put("sample",n).put("verifiedRate",n==0?JSONObject.NULL:verified/(double)n)
          .put("coverage",n==0?JSONObject.NULL:(verified+failed)/(double)n);
      Map<String,int[]> days=new TreeMap<>();
      int[] totals=new int[3];
      for(String[] event:endings.values()){
        int i=event[1].equals("end")?0:event[1].equals("error")?1:2;
        days.computeIfAbsent(event[0],k->new int[3])[i]++; totals[i]++;
      }
      JSONArray buckets=new JSONArray(),skills=new JSONArray();
      for(Map.Entry<String,int[]> entry:days.entrySet()){
        int[] nDay=entry.getValue();
        buckets.put(new JSONObject().put("day",entry.getKey()).put("completed",nDay[0]).put("failed",nDay[1]).put("cancelled",nDay[2]));
      }
      for(Map.Entry<String,int[]> entry:bySkill.entrySet())skills.put(new JSONObject().put("id",entry.getKey())
          .put("latestFailedTurn",lastFailure.containsKey(entry.getKey())?lastFailure.get(entry.getKey()).optString("turn"):null)
          .put("latestFailedSession",lastFailure.containsKey(entry.getKey())?lastFailure.get(entry.getKey()).optString("session"):null)
          .put("toolsOk",entry.getValue()[0]).put("toolsN",entry.getValue()[1]));
      int unresolved=0;
      for(String key:modelStarts)if(!modelEnds.contains(key))unresolved++;
      return new JSONObject().put("definition",1)
          .put("finishedTurns",totals[0]+totals[1]).put("failedTurns",totals[1]).put("cancelledTurns",totals[2])
          .put("buckets",buckets).put("skills",skills).put("missing",lost).put("firstMs",first).put("lastMs",last).put("lost",lost)
          .put("smallSample",events<30).put("evaluation",evaluation).put("httpResponses",http)
          .put("http400",http400).put("http400Rate",http==0?JSONObject.NULL:http400/(double)http)
          .put("withoutResponse",noResponse).put("lookups",discovery).put("repeated",repeat)
          .put("firstPublicSamples",feedbackSamples).put("firstPublicMeanMs",feedbackSamples==0?JSONObject.NULL:firstFeedbackMs/(double)feedbackSamples)
          .put("lookupBytes",loadedBytes).put("readSamples",reads).put("sameReadResults",repeatedReads)
          .put("inputTokens",inputs==0?JSONObject.NULL:inTokens).put("inputSamples",inputs)
          .put("outputTokens",outputs==0?JSONObject.NULL:outTokens).put("outputSamples",outputs)
          .put("events",events).put("errorEvents",errors)
          .put("modelStarts",modelStarts.size()).put("unresolvedModels",unresolved)
          .put("modelRequests",modelEnds.size()+unresolved).put("cancelledModels",cancelledModels)
          .put("modelResponses",modelResponses).put("modelMsTotal",modelMs)
          .put("maxGapBetweenObservedStepsMs",longestGap).put("uniqueToolSuccess",toolSuccess).put("toolResults",toolResults).put("completedTurnEvents",completed).put("installedEvents",installed);
    }
  }
  // The UI can aggregate across the installed application. No model argument can select this scope.
  JSONObject appMetrics() throws Exception {
    if(app.isEmpty())throw new IOException("Application scope unavailable");
    return scan(new JSONObject().put("metrics",true),null,true);
  }
  JSONObject exportAll(OutputStream export) throws Exception {
    if(app.isEmpty() || export==null)throw new IOException("Application scope unavailable");
    JSONObject info=scan(new JSONObject().put("metrics",true),export,true);
    JSONObject footer=new JSONObject().put("record","retained_summary").put("metrics",info.getJSONObject("metrics"))
        .put("records",info.getInt("count"));
    export.write((footer.toString()+"\n").getBytes(StandardCharsets.UTF_8));
    return info;
  }
  JSONObject query(JSONObject args,OutputStream export) throws Exception {
    return scan(args,export,false);
  }
  private JSONObject scan(JSONObject args,OutputStream export,boolean aggregate) throws Exception {
    try(Inputs inputs=new Inputs()){
      return scan(args,export,aggregate,inputs,null,null);
    }
  }
  // Only the already-authorized, frozen link may request this projection.
  JSONObject repairSummary(String job,long through) throws Exception {
    if(job.isEmpty() || through<=0)throw new IllegalArgumentException();
    try(Inputs inputs=new Inputs()){
      JSONObject filter=new JSONObject().put("_through",through).put("subtree",job);
      return scan(filter,null,false,inputs,job,new FailureWindow());
    }
  }

  // A linked chat may page through a single execution, never a matching span of another turn.
  JSONObject repairPage(String job,long through,JSONObject filters) throws Exception {
    if(job.isEmpty() || through<=0)throw new IllegalArgumentException();
    try(Inputs inputs=new Inputs()){
      JSONObject args=new JSONObject(filters.toString()).put("_through",through).put("subtree",job);
      return scan(args,null,false,inputs,job,null);
    }
  }

  private static final class FailureWindow {
    final ArrayDeque<JSONObject> errors=new ArrayDeque<>();
    JSONObject latest;
    int count;

    void accept(JSONObject row) throws Exception {
      latest=row;
      if(!"error".equals(row.optString("status")))return;
      count++;
      if(errors.size()==3)errors.removeFirst();
      errors.addLast(row);
    }

    JSONObject finish(int retained,boolean rolled) throws Exception {
      JSONArray rows=new JSONArray();
      if(latest!=null && latest!=errors.peekLast())errors.addLast(latest);
      for(JSONObject event:errors){
        JSONObject item=new JSONObject();
        for(String key:new String[]{"seq","build","kind","status","code","http","exitCode","ms"}){
          if(!event.has(key))continue;
          if("http".equals(key) && event.optInt(key)==0)continue;
          item.put(key,event.get(key));
        }
        rows.put(item);
      }
      JSONObject result=new JSONObject().put("rows",rows).put("view","recent_errors_and_last_event")
          .put("retainedEvents",retained).put("retainedErrors",count).put("segmentsExpired",rolled);
      if(retained==0)result.put("error","no_retained_events");
      return result;
    }
  }

  private JSONObject scan(JSONObject args,OutputStream export,boolean aggregate,Inputs inputs,String linkedTurn,FailureWindow failure) throws Exception {
    Metrics metrics=args.optBoolean("metrics")?new Metrics():null;
    String selected=args.optString("skill");
    long buildFilter=args.optLong("build",-1);
    long ceiling=args.optLong("_through",Long.MAX_VALUE);
    long after=args.optLong("after",0), single=args.optLong("seq",-1);
    int limit=Math.max(1,Math.min(32,args.optInt("limit",12)));
    String kind=args.optString("kind"),subtree=args.optString("subtree");
    // Turn/span keys are ASCII UUIDs. Reject unrelated lines before parsing,
    // retaining the exact field checks below for matches and escaped input.
    boolean scopedId=!subtree.equals(chat) && subtree.matches("[0-9a-f-]{36}");
    JSONArray rows=new JSONArray();long cursor=after;int total=0;
    Map<File,Long> retained=snapshot(inputs);
    boolean rolled=!retained.isEmpty()&&!retained.keySet().iterator().next().getName().equals("0000000000000000001.jsonl");
    // File names encode the first sequence in each retained segment.
    long floor=Math.max(after == Long.MAX_VALUE ? after : after+1, single);
    File start=null;
    for(File file:retained.keySet()) {
      if(Long.parseLong(file.getName().substring(0,19))>floor)break;
      start=file;
    }
    for(Map.Entry<File,Long> part:retained.entrySet()) {
      if(start!=null && part.getKey().compareTo(start)<0)continue;
      try(BufferedReader r=new BufferedReader(new InputStreamReader(inputs.take(part.getKey()),StandardCharsets.UTF_8))) {
        long left=part.getValue();
        while(left>0){
          String line=r.readLine();if(line==null)break;
          left-=line.getBytes(StandardCharsets.UTF_8).length+1; if(left<0)break;
          if(scopedId && !line.contains(subtree) && !line.contains("\\u"))continue;
          if(aggregate) {
            if(!line.contains("\"app\":\""+app+"\""))continue;
          }else if(!line.contains("\"session\":\""+chat+"\"")||!line.contains("\"project\":\""+project+"\""))continue;
          JSONObject row=new JSONObject(line);
          if(metrics!=null&&row.optInt("schema")!=2)continue;
          if(args.has("status")&&!args.optString("status").equals(row.optString("status")))continue;
          long n=row.getLong("seq");
          if(n>ceiling || n<=after || (single>=0 && n!=single) || !kind.isEmpty()&&!kind.equals(row.getString("kind")))continue;
          if(linkedTurn!=null && !linkedTurn.equals(row.getString("turn")))continue;
          if(!subtree.isEmpty()&&!subtree.equals(row.getString("turn"))&&!subtree.equals(row.getString("span"))&&!subtree.equals(chat))continue;
          if(!selected.isEmpty()&&!selected.equals(row.optString("skill")))continue;
          if(buildFilter>=0&&buildFilter!=row.optLong("build",-1))continue;
          if(failure!=null){
            failure.accept(row);total++;
            continue;
          }
          if(metrics!=null)metrics.add(row);
          if(export!=null)export.write((line+"\n").getBytes(StandardCharsets.UTF_8));
          else if(metrics!=null){total++;cursor=n;continue;}
          else if(rows.length()>=limit)return new JSONObject().put("rows",rows).put("next",cursor);
          else rows.put(row);
          total++;cursor=n;
        }
      }
    }
    if(failure!=null)return failure.finish(total,rolled);
    return new JSONObject().put("rows",rows).put("count",total).put("metrics",metrics==null?null:metrics.result().put("segmentsExpired",rolled));
  }
}
