package app.vivy.android;

import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

// One ephemeral official core turn per task. No token, project path, environment or
// tool authority crosses the process boundary. Only ChatRequests can dispatch.
final class NativeCodex {
  final String task;
  private final File home, binary;
  private final String route = "/" + UUID.randomUUID() + "/v1";
  private volatile ServerSocket listener;
  private volatile Process child;
  private volatile Socket peer;
  private volatile boolean closed;
  private PrintWriter writer;
  private BufferedReader reader;
  private int step;
  private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
  private ScheduledFuture<?> timeout;

  NativeCodex(Main a, String id) {
    task = id;
    home = new File(a.getCacheDir(), "core-" + UUID.randomUUID());
    binary = new File(a.getApplicationInfo().nativeLibraryDir, "libvivycore.so");
  }

  // No terminal input, host paths, environment or credentials from the model.
  // Only the selected source buffers cross this process boundary.
  private static String run(Main a, String binary, String[] args, String input,
      String before, String after, int limit) throws Exception {
    File dir=Files.createTempDirectory(a.getCacheDir().toPath(),"work-").toFile();
    File result=new File(dir,"out");
    Process p=null;
    try {
      List<String> argv=new ArrayList<>();
      argv.add(new File(a.getApplicationInfo().nativeLibraryDir,binary).getAbsolutePath());
      Collections.addAll(argv,args);
      ProcessBuilder builder=new ProcessBuilder(argv).directory(dir);
      builder.environment().clear();
      builder.environment().put("HOME",dir.getAbsolutePath());
      builder.environment().put("GIT_CONFIG_NOSYSTEM","1");
      builder.environment().put("GIT_CEILING_DIRECTORIES",dir.getParent());
      if (before!=null) {
        Files.write(new File(dir,"before").toPath(),before.getBytes("UTF-8"));
        Files.write(new File(dir,"after").toPath(),after.getBytes("UTF-8"));
      }
      File stdin=new File(dir,"input");
      Files.write(stdin.toPath(),input.getBytes("UTF-8"));
      p=builder.redirectInput(stdin).redirectOutput(result).redirectError(new File("/dev/null")).start();
      if (!p.waitFor(1500,TimeUnit.MILLISECONDS) || (p.exitValue()!=0 &&
          !(before!=null && p.exitValue()==1))) throw new IOException("Native tool failed");
      byte[] bytes=Files.readAllBytes(result.toPath());
      return new String(bytes,0,Math.min(limit,bytes.length),"UTF-8")+(bytes.length>limit?"...":"");
    } finally {
      if (p!=null && p.isAlive()) p.destroyForcibly();
      clean(dir);
    }
  }

  private static JSONObject patchPass(Main a, JSONObject request) throws Exception {
    return new JSONObject(run(a,"libvivycore.so",new String[]{"--workspace-patch"},
        request.toString(),null,null,4000000));
  }

  static JSONObject patch(Main a, JSONObject draft, String input) throws Exception {
    if (input.isEmpty() || input.length()>48000) throw new IOException("Split large patch");
    JSONObject request=new JSONObject().put("input",input);
    JSONObject plan=patchPass(a,request);
    if (plan.has("error")) return plan;
    JSONArray ops=plan.getJSONArray("ops");
    JSONObject files=new JSONObject();
    int size=0;
    for(int i=0;i<ops.length();i++) {
      JSONObject op=ops.getJSONObject(i);
      String path=op.getString("path");
      if (!Versions.editable(path)) throw new IOException("Invalid target");
      if (op.optBoolean("add")==draft.has(path))
        return new JSONObject().put("error",(draft.has(path)?"Already exists: ":"Missing file: ")+path);
      if (op.optBoolean("add") || op.optBoolean("remove")) continue;
      String body=draft.getString(path);
      size+=body.length();
      if(size>550000) throw new IOException("Split large patch");
      files.put(path,body);
    }
    return files.length()==0 ? plan : patchPass(a,request.put("files",files));
  }

  static String grep(Main a,String source,String pattern) throws Exception {
    if (pattern.trim().isEmpty() || pattern.length()>256 || pattern.indexOf(0)>=0 ||
        pattern.contains("\n") || source.length()>256000) throw new IOException();
    return run(a,"libgit.so",new String[]{"grep","--no-index","--no-color","--no-textconv",
        "-n","-F","-e",pattern,"--","after"},"","",source,4096);
  }

  static String diff(Main a,String before,String after) throws Exception {
    return run(a,"libgit.so",new String[]{"diff","--no-index","--no-ext-diff","--no-textconv",
        "--no-color","-U2","--","before","after"},"",before,after,1800);
  }

  synchronized void close() {
    if (timeout != null) timeout.cancel(false);
    closed = true;
    try { if (listener != null) listener.close(); } catch (IOException ignored) {}
    try { if (peer != null) peer.close(); } catch (IOException ignored) {}
    Process p = child;
    if (p != null) {
      child = null;
      p.destroyForcibly();
      timer.execute(() -> {
        try { p.waitFor(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        clean(home);
      });
    } else if (home.exists()) timer.execute(() -> clean(home));
  }

  private static void clean(File dir) {
    File[] files = Files.isSymbolicLink(dir.toPath()) ? null : dir.listFiles();
    if (files != null) for (File f : files) clean(f);
    dir.delete();
  }

  private static void check(boolean valid) throws IOException {
    if (!valid) throw new IOException();
  }

  private synchronized void arm() throws Exception {
    check(!closed);
    if (timeout != null) timeout.cancel(false);
    timeout = timer.schedule(this::close, 180, TimeUnit.SECONDS);
  }

  private JSONObject event() throws Exception {
    String line = reader.readLine();
    if (line == null) throw new EOFException();
    check(line.length() <= 524288);
    return new JSONObject(line);
  }

  private void start(String requirement) throws Exception {
    check(binary.canExecute() && home.mkdir());
    listener = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"));
    listener.setSoTimeout(15000);
    String config="model = 'gpt-5.4'\nmodel_provider = 'vivy'\nsandbox_mode = 'read-only'\napproval_policy = 'never'\ncheck_for_update_on_startup = false\n[analytics]\nenabled = false\n[model_providers.vivy]\nname = 'Vivy'\nbase_url = 'http://127.0.0.1:"+listener.getLocalPort()+route+"'\nwire_api = 'responses'\nrequest_max_retries = 0\nstream_max_retries = 0\n";
    Files.write(new File(home,"config.toml").toPath(), config.getBytes("UTF-8"));
    ProcessBuilder pb = new ProcessBuilder(binary.getPath()).directory(home);
    pb.environment().clear();
    for (String k : new String[]{"HOME","TMPDIR","CODEX_HOME"}) pb.environment().put(k,home.getPath());
    pb.environment().put("PATH","/system/bin");
    pb.environment().put("SHELL","/system/bin/sh");
    pb.redirectError(new File("/dev/null"));
    child = pb.start();
    check(!closed);
    writer = new PrintWriter(child.getOutputStream(),true);
    reader = new BufferedReader(new InputStreamReader(child.getInputStream(),"UTF-8"));
    writer.println(new JSONObject("{id:1,method:'initialize'}"));
    check(event().getInt("id")==1);
    writer.println(new JSONObject("{method:'initialized'}"));
    JSONObject start = new JSONObject("{id:2,method:'thread/start',params:{environments:[]}}");
    start.getJSONObject("params").put("dynamicTools",ModelAdapter.Tool.specs(true));
    writer.println(start);
    String id = event().getJSONObject("result").getJSONObject("thread").getString("id");
    JSONObject turn = new JSONObject("{id:3,method:'turn/start',params:{input:[{type:'text'}]}}");
    turn.getJSONObject("params").put("threadId",id).getJSONArray("input").getJSONObject(0).put("text",requirement);
    writer.println(turn);
    check(event().getInt("id")==3);
  }

  interface Provider { Gateway.Reply request(String observation) throws Exception; }

  private String request(Socket s) throws Exception {
    s.setSoTimeout(5000);
    InputStream in = new BufferedInputStream(s.getInputStream());
    StringBuilder header = new StringBuilder();
    int tail = 0;
    while (tail != 0x0d0a0d0a) {
      int b = in.read();
      check(b >= 0 && header.length() < 16384);
      header.append((char)b);
      tail = (tail << 8) | b;
    }
    check(header.toString().startsWith("POST "+route+"/responses HTTP/1.1\r\n"));
    int size = 0;
    for (String h : header.toString().split("\r\n"))
      if (h.toLowerCase(Locale.ROOT).startsWith("content-length:")) size = Integer.parseInt(h.substring(15).trim());
    check(size > 0 && size <= 4194304);
    byte[] bytes = new byte[size];
    new DataInputStream(in).readFully(bytes);
    JSONObject req = new JSONObject(new String(bytes,"UTF-8"));
    JSONArray tools = req.getJSONArray("tools");
    boolean found = false;
    for (int i=0;i<tools.length();i++) found |= "vivy_action".equals(tools.getJSONObject(i).optString("name"));
    check(found);
    if (step > 0) {
      JSONArray items = req.getJSONArray("input");
      JSONObject last = items.getJSONObject(items.length()-1);
      check("function_call_output".equals(last.optString("type")) && ("call_"+step).equals(last.optString("call_id")));
      Object output = last.get("output");
      if (output instanceof JSONArray blocks) return blocks.getJSONObject(0).getString("text");
      return last.getString("output");
    }
    return "";
  }

  // serde_json may reorder object keys. Never execute a substituted argument.
  private static boolean same(Object left, Object right) throws JSONException {
    if (left instanceof JSONObject a && right instanceof JSONObject b) {
      if (a.length()!=b.length()) return false;
      for (java.util.Iterator<String> it=a.keys();it.hasNext();) {
        String k=it.next();
        if (!b.has(k) || !same(a.get(k), b.get(k))) return false;
      }
      return true;
    }
    if (left instanceof JSONArray a && right instanceof JSONArray b) {
      if (a.length()!=b.length()) return false;
      for (int i=0;i<a.length();i++) if (!same(a.get(i),b.get(i))) return false;
      return true;
    }
    return left.equals(right);
  }

  private static String frame(String type,String key,JSONObject value) throws JSONException {
    return "data: "+new JSONObject().put("type",type).put(key,value)+"\n\n";
  }

  Gateway.Reply decide(String goal, String receipt, Provider model, java.util.function.Consumer<String> progress) throws Exception {
    boolean invoking = false;
    try {
      arm();
      if (step == 0) start(goal);
      else {
        String text = receipt;
        JSONObject result = new JSONObject("{success:true,contentItems:[{type:'inputText'}]}");
        Object value = new JSONTokener(receipt).nextValue();
        if (value instanceof JSONObject observation)
          result.put("success", !observation.has("error") && observation.optBoolean("ok",true)
              && (observation.optBoolean("passed",true) || observation.optJSONObject("compilation")!=null));
        result.getJSONArray("contentItems").getJSONObject(0).put("text",text);
        writer.println(new JSONObject().put("id",10+step).put("result",result));
      }
      try (Socket s = listener.accept()) {
        peer = s;
        String observation = request(s);
        check(!closed);
        invoking = true;
        // The core can abbreviate text in the middle of a JSON string. request()
        // already matched the outstanding call ID. Forward that call's bounded
        // original result intact when its textual rendering has changed.
        if (step > 0 && !receipt.equals(observation)) observation = receipt;
        Gateway.Reply reply = model.request(step == 0 ? receipt : observation);
        invoking = false;
        check(!closed);
        JSONObject args = new JSONObject(reply.action.toString());
        String op = reply.action.getString("op");
        ModelAdapter.Tool tool = ModelAdapter.Tool.forOperation(op);
        if (tool.op != null) args.remove("op");
        boolean done = op.matches("answer|chat|clarify|blocked")
            && !reply.action.optString("blocked".equals(op) ? "reason" : "text").trim().isEmpty();
        step++;
        JSONObject item = new JSONObject();
        if (done) {
          item = new JSONObject("{type:'message',role:'assistant',id:'msg_last',content:[{type:'output_text'}]}");
          item.getJSONArray("content").getJSONObject(0).put("text",reply.action.getString("blocked".equals(op) ? "reason" : "text"));
        } else item.put("type","function_call").put("name",tool.name()).put("call_id","call_"+step)
            .put("arguments",args.toString());
        JSONObject rsp = new JSONObject().put("id","response_"+step);
        String payload = frame("response.created","response",rsp);
        if (!done && !reply.commentary.isEmpty()) {
          JSONObject update = new JSONObject("{type:'message',role:'assistant',phase:'commentary',content:[{type:'output_text'}]}");
          update.put("id","progress_"+step).getJSONArray("content").getJSONObject(0).put("text",reply.commentary.substring(0,reply.commentary.offsetByCodePoints(0,
              Math.min(1024, reply.commentary.codePointCount(0,reply.commentary.length())))));
          payload += frame("response.output_item.done","item",update);
        }
        payload += frame("response.output_item.done","item",item) + frame("response.completed","response",rsp);
        byte[] bytes = payload.getBytes("UTF-8");
        OutputStream out = s.getOutputStream();
        out.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: text/event-stream\r\nContent-Length: "+bytes.length+"\r\n\r\n").getBytes("UTF-8"));
        out.write(bytes);
        out.flush();
        JSONObject e = event();
        while ("item/completed".equals(e.optString("method"))) {
          progress.accept(e.getJSONObject("params").getString("summary"));
          e=event();
        }
        if (done) {
          check("turn/completed".equals(e.getString("method")));
          close();
        } else {
          JSONObject p = e.getJSONObject("params");
          check(e.getInt("id")==10+step && "item/tool/call".equals(e.getString("method"))
              && tool.name().equals(p.getString("tool")) && ("call_"+step).equals(p.getString("callId"))
              && same(args,p.getJSONObject("arguments")));
          arm();
        }
        return reply;
      }
    } catch (Exception error) {
      close();
      if (invoking) throw error;
      if (error instanceof SocketTimeoutException) throw new ModelFailure("core_timeout");
      if (error instanceof EOFException || error instanceof SocketException) throw new ModelFailure("core_closed");
      throw new ModelFailure("native_core");
    }
  }

  boolean active() { return !closed; }
}
