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
  private static final Set<String> kinds=new HashSet<>(Arrays.asList("startup","crash","turn","model","tool","build","recovery","retry","install","export","checkpoint","cancel","platform"));
  private static final java.util.regex.Pattern safeCode=java.util.regex.Pattern.compile(
      "(?:rg|find|grep|sed|cat|ls|git|pwd|head|tail|javac|diff|patch)(?:[+](?:rg|find|grep|sed|cat|ls|git|pwd|head|tail|javac|diff|patch)){0,3}"
      +"|apply_patch|session_log|check_build|export_apk|install_update|selected_app|app_operation|dynamic|completed|failed|paused|cancelled|waiting|interrupted|provider_failed"
      +"|(?:continuation|tool_pair|tool_format|protocol|incomplete_stream|refusal|configuration|context_limit|auth|timeout|rate_limit|unavailable|service|response_limit|core_start|core_event|core_request|core_receipt|core_response|core_timeout|core_closed|reasoning_only|network|io|changed|tls|truncated|empty|unsupported_tool)(?:/(?:invalid_request_error|invalid_request|invalid_parameter|invalid_api_key|context_length_exceeded|rate_limit_exceeded|insufficient_quota|server_error|authentication_error|bad_request))?");
  static synchronized void start(File base) {
    if(dir!=null)return;
    dir=new File(base,"diagnostics");
    writer.execute(()->{
      try {
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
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
    global.event("startup","ok","","",0,0,0,0);
    Thread.UncaughtExceptionHandler handler=Thread.getDefaultUncaughtExceptionHandler();
    if(handler!=null)Thread.setDefaultUncaughtExceptionHandler((t,e)->{
      try {
        global.event("crash","error","","",0,0,0,0);
        if(!t.getName().equals("VivyTrace")) writer.submit(SessionLog::flush).get(180,TimeUnit.MILLISECONDS);
      }catch(Throwable ignored){}finally{handler.uncaughtException(t,e);}
    });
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
  private static String id(String value) {
    return value==null||value.isEmpty()?"":UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString();
  }
  SessionLog(String project,String chat,String turn) {
    this.project=id(project);this.chat=id(chat);this.turn=id(turn);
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
    return new SessionLog(t.optString("projectId"),a.thread,t.optString("taskId"));
  }
  static String span(){return UUID.randomUUID().toString();}
  static String operation(String command) {
    StringJoiner labels=new StringJoiner("+");
    java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?:^|[\\s'|;])((?:rg|find|grep|sed|cat|ls|git|pwd|head|tail|javac|diff|patch))(?=\\s|$)").matcher(command);
    for(int i=0;i<4 && m.find();i++)labels.add(m.group(1));
    return labels.toString();
  }
  void event(String kind,String status,String span,String code,int http,int count,int size,long ms) {
    if(dir==null || !kinds.contains(kind) ||
        !states.contains(status))return;
    if(!capacity.tryAcquire()){dropped.incrementAndGet();return;}
    long at=System.currentTimeMillis(),mono=System.nanoTime();
    writer.execute(()->{
      try{
        if(out==null||bytes>=SEGMENT)open(new File(dir,String.format(Locale.ROOT,"%019d.jsonl",seq+1)));
        JSONObject row=new JSONObject().put("seq",++seq).put("at",at).put("monoNs",mono)
            .put("project",project).put("session",chat).put("turn",turn).put("kind",kind)
            .put("span",kind.equals("turn")?turn:span.isEmpty()?span():id(span))
            .put("parent",kind.equals("turn")?chat:turn).put("status",status)
            .put("code",safeCode.matcher(code).matches()?code:"").put("http",http).put("bytes",size).put("ms",ms);
        String field=switch(kind){
          case "model" -> status.equals("start")?"inputItems":status.equals("ok")?"availableTools":"retryIndex";
          case "tool" -> code.equals("session_log")?"records":"exitCode";
          default -> "count";
        };
        if(!kind.equals("tool")||!status.equals("start"))row.put(field,count);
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
  private Map<File,Long> snapshot() throws Exception {
    if(dir==null)throw new IOException();
    return writer.submit(()->{
      flush(); Map<File,Long> result=new LinkedHashMap<>();
      for(File part:segments())result.put(part,part.length());
      return result;
    }).get(5,TimeUnit.SECONDS);
  }
  String previousFailure() throws Exception {
    List<Map.Entry<File,Long>> files=new ArrayList<>(snapshot().entrySet());
    Collections.reverse(files);
    for(Map.Entry<File,Long> part:files) {
      JSONObject last=null;
      try(BufferedReader r=new BufferedReader(new FileReader(part.getKey()))) {
        long left=part.getValue();
        while(left>0){
          String line=r.readLine(); if(line==null)break;
          left-=line.length()+1;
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
  JSONObject query(JSONObject args,OutputStream export) throws Exception {
    long after=args.optLong("after",0), single=args.optLong("seq",-1);
    int limit=Math.max(1,Math.min(32,args.optInt("limit",12)));
    String kind=args.optString("kind"),subtree=args.optString("subtree");
    JSONArray rows=new JSONArray();long cursor=after;int total=0;
    for(Map.Entry<File,Long> part:snapshot().entrySet()) {
      try(BufferedReader r=new BufferedReader(new InputStreamReader(new FileInputStream(part.getKey()),StandardCharsets.UTF_8))) {
        long left=part.getValue();
        while(left>0){
          String line=r.readLine();if(line==null)break;
          left-=line.length()+1;
          if(!line.contains("\"session\":\""+chat+"\"")||!line.contains("\"project\":\""+project+"\""))continue;
          JSONObject row=new JSONObject(line);
          long n=row.getLong("seq");
          if(n<=after || (single>=0 && n!=single) || !kind.isEmpty()&&!kind.equals(row.getString("kind")))continue;
          if(!subtree.isEmpty()&&!subtree.equals(row.getString("turn"))&&!subtree.equals(row.getString("span"))&&!subtree.equals(chat))continue;
          if(export!=null)export.write((line+"\n").getBytes(StandardCharsets.UTF_8));
          else if(rows.length()>=limit)return new JSONObject().put("rows",rows).put("next",cursor);
          else rows.put(row);
          total++;cursor=n;
        }
      }
    }
    return new JSONObject().put("rows",rows).put("count",total);
  }
}
