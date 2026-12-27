package app.vivy.android;

import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Single-flight execution for local chat commands and scoped Agent invocations. */
final class PlatformExecutor {
  static final String NAME="space.execute";
  private static final String HELP="/exec <skill> put <key> <text> | get <key> | words/bytes/upper/sort <key> | define <fn> <JS expression using input> | run <fn> <key> | policy ask/private | info | wait 1..15 | status | resume";
  private static final String ZH_HELP="/exec git put note hello 保存文本，/exec git upper note 转大写，/exec git get note 读取。用 define 注册表达式，run 调用。status 查询，resume 重新执行中断的只读任务。命令和结果保留在聊天中，勿输入凭据。";
  private static final Map<String,String> TOOLS=new LinkedHashMap<>();
  static {
    for(String op:new String[]{"words","bytes","upper","sort","wait"}) register(op,"system");
    for(String op:new String[]{"put","get","policy","define","info"}) register(op,"storage");
    register("run","isolate");
  }
  private static void register(String op,String route) {
    if(TOOLS.put(op,route)!=null) throw new IllegalStateException();
  }

  private final Main host;
  private Ticket current;
  PlatformExecutor(Main host) { this.host=host; }

  static boolean requested(String input) {
    return input.trim().equals("/exec") || input.trim().startsWith("/exec ");
  }

  private final class Ticket {
    final boolean agent;
    final int generation=host.generation;
    final String thread=host.thread, task=host.task.optString("taskId");
    final String id=UUID.randomUUID().toString();
    final long start=SystemClock.elapsedRealtime();
    final SystemFilter filter=new SystemFilter();
    Future<?> future;
    volatile boolean cancelled;
    Ticket(boolean agent) { this.agent=agent; }
    boolean live() {
      return current==this && !cancelled && generation==host.generation && host.running
          && thread.equals(host.thread) && !host.isDestroyed();
    }
  }

  void cancel() {
    Ticket t=current;
    current=null;
    if(t==null) return;
    t.cancelled=true;
    t.filter.cancel();
    if(t.future!=null) t.future.cancel(true);
  }

  private static String key(String name) {
    if(!name.matches("[a-zA-Z][a-zA-Z0-9_-]{0,39}")) throw new IllegalArgumentException();
    return name;
  }

  void manual(String command) {
    String[] args=command.trim().split("\\s+",5);
    submit(false,args.length>1?args[1]:"",args.length>2?args[2]:"",args.length>3?args[3]:"",args.length>4?args[4]:"");
  }

  private String recipient(boolean zh) {
    PromptCache profile = host.tasks.cache;
    String model = profile == null ? "" : profile.model;
    if (model.isEmpty() || "custom".equals(model)) {
      try {
        model = Gateway.modelId(host.gateway.config()).replaceAll("[\\p{Cc}\\p{Cf}]", "");
      } catch (Exception unavailable) {
        model = "";
      }
    }
    if (model.isEmpty()) model = zh ? "当前会话模型" : "Current chat model";
    return (zh ? "接收方 · " : "Recipient · ") + model;
  }

  private static String operation(String op, boolean zh) {
    switch (op) {
      case "words": return zh ? "单词数" : "Word count";
      case "bytes": return zh ? "字节数" : "Byte count";
      case "upper": return zh ? "转为大写的全文" : "Full text in uppercase";
      case "sort": return zh ? "逐行排序的全文" : "Full text sorted by line";
      default: throw new IllegalArgumentException();
    }
  }

  void invoke(JSONObject args) {
    if(args==null) args=new JSONObject();
    if ("android_shell".equals(args.optString("tool"))) {
      if (current!=null || host.busy || !host.authorized || host.task.optBoolean("manual")) throw new SecurityException();
      String cmd=args.optString("cmd","");
      String path=args.optString("stdin_path","");
      if (!path.isEmpty() && (!Versions.editable(path) || !host.versions.draft.has(path)))
        throw new IllegalArgumentException("Missing project input");
      String stdin=path.isEmpty() ? "" : host.versions.draft.optString(path);
      if (stdin.length()>96000) throw new IllegalArgumentException("Input too large");
      if (cmd.trim().isEmpty() || cmd.length()>1024 || cmd.matches("(?s).*[\\p{Cf}\\p{Cc}].*"))
        throw new IllegalArgumentException();
      Ticket t=current=new Ticket(true);
      host.busy=true;
      boolean zh = host.outcomes.chinese();
      host.access.review(zh ? "允许执行命令？" : "Run Android command?",
          recipient(zh) + "\n\n" + cmd + (path.isEmpty() ? "" : (zh ? "\n输入文件 · " : "\nInput file · ") + path)
              + (zh ? "\n\n项目列表读取草稿信息，其他命令隔离运行。本次输出将发给模型，可能含有敏感信息。"
                  : "\n\nProject listings use draft metadata. Other commands run in isolation. This output goes to the model and may contain sensitive information."),
          ()->{
            if (!t.live()) return;
            // /vivy is a virtual draft. Only pass simple listings to its actual owner.
            java.util.regex.Matcher listing = java.util.regex.Pattern.compile(
                "ls(?: +-[alh1]+)*(?: +--)?(?: +([a-zA-Z0-9_./@+-]+))?").matcher(cmd.trim());
            if (path.isEmpty() && listing.matches() && (listing.group(1)==null || !listing.group(1).startsWith("/")
                || listing.group(1).matches("/vivy(?:/.*)?"))) {
              try {
                String name = listing.group(1)==null ? "" : listing.group(1)
                    .replaceFirst("^/vivy(?:/|$)|^\\./","").replaceFirst("/$","");
                Versions v=host.versions;
                if (name.equals(".")) name="";
                if (v.draft.has(name)) {
                  complete(t,"ok",Commands.paths(v,new JSONArray().put(name)).toString());
                } else {
                  String prefix=name.isEmpty() ? "" : name+"/";
                  TreeSet<String> entries=new TreeSet<>();
                  for (Iterator<String> it=v.draft.keys();it.hasNext();) {
                    String key=it.next();
                    if (!key.startsWith(prefix)) continue;
                    int slash=key.indexOf('/',prefix.length());
                    entries.add(slash<0 ? key : key.substring(0,slash+1));
                  }
                  String value=String.join("\n",entries);
                  complete(t,entries.isEmpty() ? "missing" : value.length()>4096 ? "quota" : "ok",
                      value.substring(0,Math.min(value.length(),4096)));
                }
              } catch (Exception invalid) { complete(t,"invalid",""); }
              return;
            }
            if (cmd.contains("/vivy/") || cmd.endsWith("/vivy")) {
              complete(t,"virtual_path","Use read_source or search_source for virtual project paths.");
              return;
            }
            t.future=host.io.submit(()->{
              try {
                JSONObject result=new JSONObject(NativeProbe.shell(host,cmd,stdin));
                String output=result.getString("output");
                String status=result.getString("status");
                host.runOnUiThread(()->complete(t,status,output));
              } catch(Exception failure) {
                host.runOnUiThread(()->complete(t,code(failure),""));
              }
            });
          },()->complete(t,"denied",""));
      return;
    }
    submit(true,args.optString("skill"),args.optString("tool"),args.optString("key"),"");
  }

  private void submit(boolean agent,String skill,String op,String arg,String value) {
    if(current!=null || host.busy) throw new IllegalStateException();
    Ticket t=current=new Ticket(agent);
    host.busy=true;
    try {
      JSONObject bindings=host.skills.getLibrary().bindings();
      if(!agent && skill.isEmpty()) {
        complete(t,"ok",bindings.names()+"\n"+(host.outcomes.chinese()?ZH_HELP:HELP+"\nChat history is retained. Do not enter credentials."));
        return;
      }
      String pin=bindings.optString(skill);
      if(pin.isEmpty() || !pin.equals(host.task.getJSONObject("skillBindings").optString(skill)))
        throw new SecurityException();
      ExecutionStore store=new ExecutionStore(host.getNoBackupFilesDir(),skill,pin,t.thread);
      if(agent) {
        String name = host.skills.getLibrary().forTurn().stream()
            .filter(item -> item.getId().equals(skill)).map(item -> item.getName()).findFirst().orElse(null);
        if(!ToolPolicy.canAsk(op,host.authorized,name != null,
            !host.task.optBoolean("planMode") && !host.task.optBoolean("readOnly"),store.ask()))
          throw new SecurityException();
        key(arg);
        boolean zh = host.outcomes.chinese();
        host.dialog(zh ? "把这次结果发给模型？" : "Share this result with the model?",
            recipient(zh) + "\n\n" + name + (zh ? " 中的笔记「" + arg + "」" : " · Note “" + arg + "”")
                + "\n" + operation(op, zh)
                + (zh ? "\n\n结果可能包含笔记全文，请确认可以分享。" : "\n\nThe result may contain the entire note. Share only if safe."),
            zh ? "仅发送这次" : "Share once",
            ()->{if(t.live()) dispatch(t,store,op,arg,value);},
            ()->{if(t.live()) complete(t,"denied","");});
      } else dispatch(t,store,op,arg,value);
    } catch(Exception error) { complete(t,code(error),""); }
  }

  private void dispatch(Ticket t,ExecutionStore store,String op,String arg,String value) {
    t.future=host.io.submit(()->{
      String state="ok", result="";
      try { result=execute(t,store,op,arg,value); }
      catch(Exception err) { state=code(err); }
      String status=state, output=result;
      host.runOnUiThread(()->complete(t,status,output));
    });
  }

  private static String code(Exception e) {
    if(e instanceof InterruptedException || e instanceof CancellationException) return "cancelled";
    if(e instanceof TimeoutException) return "timeout";
    if(e instanceof FileNotFoundException) return "missing";
    if(e instanceof SecurityException) return "denied";
    if(e instanceof UnsupportedOperationException) return "unavailable";
    if(e instanceof IllegalArgumentException) return "quota".equals(e.getMessage())?"quota":"invalid";
    if(e instanceof IOException) return "process".equals(e.getMessage())?"process":"io";
    return "failed";
  }

  private String execute(Ticket t,ExecutionStore store,String op,String arg,String value) throws Exception {
    JSONObject job=store.last();
    if(op.equals("status") || op.equals("resume")) {
      if(job.length()==0) throw new FileNotFoundException();
      if(job.optString("status").equals("running")) store.checkpoint(job,"interrupted",0);
      if(op.equals("status")) return job.optString("tool")+" · "+job.optString("status")
          +" · "+job.optLong("durationMs")+" ms · "+job.optString("id");
      if(!ToolPolicy.canReplay(job.optString("tool"),job.optBoolean("replay"),
          job.optString("status"),store.binding,job.optString("binding"))) throw new SecurityException();
      op=job.getString("tool");
      arg=job.getString("key");
      value=job.optString("inputKey");
    } else {
      if(!TOOLS.containsKey(op)) throw new IllegalArgumentException();
      job=new JSONObject().put("id",t.id).put("tool",op).put("binding",store.binding)
          .put("task",t.task).put("key",keyOrEmpty(arg))
          .put("replay",!t.agent && op.matches("get|words|bytes|upper|sort|run|wait"));
      if(op.equals("run")) job.put("inputKey",key(value));
    }
    String input="",script="";
    String status="ok";
    try {
      if(op.matches("get|words|bytes|upper|sort|run")) {
        input=store.get("data",key(op.equals("run") ? value : arg));
        if(op.equals("run")) script=store.get("tools",key(arg));
        String digest=EnvironmentStore.hash(new JSONArray().put(input).put(script).toString());
        if(job.has("digest") && !digest.equals(job.getString("digest"))) throw new SecurityException();
        job.put("digest",digest);
      }
      if(t.cancelled) throw new InterruptedException();
      store.checkpoint(job.put("attempt",job.optInt("attempt")+1),"running",0);
      String result;
      switch(TOOLS.get(op)) {
        case "system": result=t.filter.execute(op,op.equals("wait")?arg:input); break;
        case "isolate":
          if(!host.local.available()) throw new UnsupportedOperationException();
          result=host.local.evaluate("(()=>{'use strict'; const input="+JSONObject.quote(input)
              +"; return String(("+script+"\n));})()");
          break;
        default:
          switch(op) {
            case "get": result=input; break;
            case "put": case "define":
              if(value.isEmpty() || value.getBytes(StandardCharsets.UTF_8).length>3072)
                throw new IllegalArgumentException("quota");
              store.put(op.equals("put")?"data":"tools",key(arg),value);
              result="saved "+arg; break;
            case "policy":
              if(!arg.matches("ask|private")) throw new IllegalArgumentException();
              store.policy(arg.equals("ask")); result=arg; break;
            case "info":
              result="policy="+(store.ask()?"ask":"private")+" · JS="+host.local.available()
                  +" · "+TOOLS.keySet()+" · functions="+store.tools();
              break;
            default: throw new IllegalArgumentException();
          }
      }
      if(t.cancelled) throw new InterruptedException();
      if(result==null || result.length()>4096) throw new IllegalArgumentException("quota");
      return result;
    } catch(Exception e) {
      status=code(e);
      throw e;
    } finally {
      store.checkpoint(job,t.cancelled?"cancelled":status,SystemClock.elapsedRealtime()-t.start);
    }
  }

  private static String keyOrEmpty(String k) {
    if(k.isEmpty() || k.matches("[0-9]{1,2}")) return k;
    return key(k);
  }

  private void complete(Ticket t,String status,String result) {
    if(!t.live()) return;
    current=null;
    host.busy=false;
    long time=SystemClock.elapsedRealtime()-t.start;
    if(t.agent) {
      try {
        host.agent.event("invoke",new JSONObject().put("ok",status.equals("ok"))
            .put("code",status).put("output",result).put("durationMs",time));
      } catch(JSONException invalid) { host.agent.event("operationError","Invalid result"); }
      return;
    }
    boolean zh=host.outcomes.chinese();
    if(status.equals("invalid")) result=zh?ZH_HELP:HELP;
    if(status.equals("missing")) result=zh?"当前 Skill 中没有该条目。":"No such entry in this skill.";
    if(status.equals("denied")) result=zh?"请核对已安装的 Skill、授权或中断状态。":"Check the installed skill, authorization or interrupted session.";
    if(status.equals("timeout")) result=zh?"执行超时，已停止。":"Execution timed out and stopped.";
    String text=status+" · "+time+" ms\n"+result;
    host.evidence=text;
    host.tasks.finishTask("Answered");
    host.live.event("status",text);
  }
}
