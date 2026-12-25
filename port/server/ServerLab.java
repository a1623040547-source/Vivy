package com.termux.terminal;
import android.app.Activity;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import org.json.*;
public class ServerLab extends Activity {
 static void log(String s){Log.i("PortCore",s);}
 volatile int turns=0; volatile boolean gotReply=false;
 static JSONObject obj(String s)throws Exception{return new JSONObject(s);}
 JSONObject task;
 volatile boolean stop;
 volatile int peak,rss;
 long initialized,threadReady;
 void storage(){
  try{
   android.app.usage.StorageStats stats=getSystemService(android.app.usage.StorageStatsManager.class)
    .queryStatsForUid(android.os.storage.StorageManager.UUID_DEFAULT,android.os.Process.myUid());
   log("page="+android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)+" apk="+new File(getApplicationInfo().sourceDir).length()+" elf="+new File(getApplicationInfo().nativeLibraryDir,"libprobe.so").length()+" appBytes="+stats.getAppBytes()+" dataBytes="+stats.getDataBytes()+" cacheBytes="+stats.getCacheBytes());
  }catch(Exception e){log("stats unavailable "+e.getClass().getSimpleName());}
 }
 boolean streaming(){return task!=null&&task.optBoolean("streaming");}
 BufferedReader readerLab; PrintWriter toLab;
 void sample(){
  File[] entries=new File("/proc").listFiles();
  if(entries==null)return;
  for(File dir:entries)try{
   if(!dir.getName().matches("[0-9]+"))continue;
   if(!Files.readSymbolicLink(new File(dir,"exe").toPath()).toString().endsWith("libprobe.so"))continue;
   for(String row:Files.readAllLines(new File(dir,"status").toPath()))if(row.startsWith("VmRSS:"))rss=Integer.parseInt(row.replaceAll("[^0-9]",""));else if(row.startsWith("VmHWM:"))peak=Math.max(peak,Integer.parseInt(row.replaceAll("[^0-9]","")));
  }catch(Exception ignored){}
 }
 void model(ServerSocket ss){
  try{while(!ss.isClosed()&&turns<14){
   try(Socket socket=ss.accept()){
    socket.setSoTimeout(10000);
    DataInputStream in=new DataInputStream(socket.getInputStream());
    String line=in.readLine(); if(line==null)continue;
    int size=0;String header;
    while(!(header=in.readLine()).isEmpty())if(header.toLowerCase().startsWith("content-length:"))size=Integer.parseInt(header.substring(15).trim());
    if(size>2000000)throw new IOException("large");
    byte[] data=new byte[size];in.readFully(data);
    String body=new String(data,"UTF-8");
    boolean post=line.startsWith("POST ")&&line.contains("/responses ");
    log("HTTP "+line.split(" ")[0]+" responses="+post+" bytes="+size+" spec="+body.contains("lab_upper"));
    String type="application/json",payload="{}";
    if(post){
     turns++;
     type="text/event-stream";
     if(turns>1)gotReply=gotReply&&body.contains("function_call_output")&&body.contains("call_"+(turns-1));
     else gotReply=body.contains("lab_upper");
     boolean next=task!=null?!stop&&(streaming()?turns<=12:turns<=task.getJSONArray("actions").length()):turns==1;
     String action="vivy";
     if(task!=null&&next){
      if(streaming()){
       JSONArray history=obj(body).getJSONArray("input");
       JSONArray refs=new JSONArray();
       for(int j=0;j<history.length();j++){
        JSONObject h=history.optJSONObject(j);
        if(h!=null&&"function_call_output".equals(h.optString("type")))refs.put(h.getString("call_id"));
       }
       toLab.println(new JSONObject().put("step",turns).put("outputs",refs).put("registered",body.contains("lab_upper")));
       String row=readerLab.readLine();
       if(row==null||row.length()>32768)throw new IOException("model disconnected");
       action=obj(row).getJSONObject("decision").toString();
      }else action=task.getJSONArray("actions").getJSONObject(turns-1).toString();
     }
     JSONObject item=next?obj("{type:'function_call',name:'lab_upper'}").put("call_id","call_"+turns)
       .put("arguments",new JSONObject().put("text",action).toString()):
      obj("{type:'message',role:'assistant',id:'msg_last',content:[{type:'output_text',text:'done'}]}");
     if(task==null&&turns==2)gotReply=gotReply&&body.contains("VIVY");
     JSONObject rsp=new JSONObject().put("id","response_"+turns);
     payload="data: "+new JSONObject().put("type","response.created").put("response",rsp)+"\n\ndata: "+new JSONObject().put("type","response.output_item.done").put("item",item)+"\n\ndata: "+new JSONObject().put("type","response.completed").put("response",rsp)+"\n\n";
    }
    byte[] bytes=payload.getBytes("UTF-8");
    OutputStream out=socket.getOutputStream();out.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: "+type+"\r\nContent-Length: "+bytes.length+"\r\n\r\n").getBytes("UTF-8"));out.write(bytes);out.flush();
   }
  }}catch(Exception e){if(!ss.isClosed())log("fixture "+e.getClass().getSimpleName());}
 }
 void run()throws Exception{
  storage();
  if(!getIntent().getBooleanExtra("suite",false)){session();return;}
  try(Socket socket=new Socket("127.0.0.1",37645)){
   socket.setSoTimeout(65000);
   readerLab=new BufferedReader(new InputStreamReader(socket.getInputStream(),"UTF-8"));
   toLab=new PrintWriter(socket.getOutputStream(),true);
   for(int i=0;i<24;i++){
    String row=readerLab.readLine();if(row==null||row.equals("end"))return;
    task=obj(row);turns=peak=rss=0;stop=gotReply=false;session();
   }
  }
 }
 void session()throws Exception{
  long t=SystemClock.elapsedRealtime();
  File dir=Files.createTempDirectory(getFilesDir().toPath(),"run").toFile();
  try(ServerSocket ss=new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"))){
   new Thread(()->model(ss)).start();
   File conf=new File(dir,"config.toml");
   String config="model = 'gpt-5.4'\nmodel_provider = 'localfixture'\nsandbox_mode = 'read-only'\napproval_policy = 'never'\ncheck_for_update_on_startup = false\n[analytics]\nenabled = false\n[model_providers.localfixture]\nname = 'Fixture'\nbase_url = 'http://127.0.0.1:"+ss.getLocalPort()+"/v1'\nwire_api = 'responses'\nrequest_max_retries = 0\nstream_max_retries = 0\n";
   Files.write(conf.toPath(),config.getBytes("UTF-8"));
   ProcessBuilder pb=new ProcessBuilder(getApplicationInfo().nativeLibraryDir+"/libprobe.so","--listen","stdio://").directory(dir);
   pb.environment().clear();for(String k:new String[]{"HOME","TMPDIR","CODEX_HOME"})pb.environment().put(k,dir.getPath());
   pb.environment().put("PATH","/system/bin");pb.environment().put("SHELL","/system/bin/sh");
   pb.redirectError(new File(dir,"stderr"));
   java.lang.Process proc=pb.start();
   log("uid="+android.os.Process.myUid()+" target="+getApplicationInfo().targetSdkVersion+" start");
   Thread guard=new Thread(()->{try{Thread.sleep(streaming()?620000:45000);proc.destroyForcibly();}catch(InterruptedException ok){}});guard.start();
   try{
    PrintWriter w=new PrintWriter(proc.getOutputStream(),true);
    BufferedReader reader=new BufferedReader(new InputStreamReader(proc.getInputStream()));
    w.println(obj("{id:1,method:'initialize',params:{clientInfo:{name:'vivylab',version:'1'},capabilities:{experimentalApi:true}}}"));
    int calls=0;boolean done=false;
    for(String line;(line=reader.readLine())!=null;){
     JSONObject m=obj(line);
     String op=m.optString("method","");
     if(m.has("error")){log("rpc error "+(streaming()?"redacted":m.getJSONObject("error").optString("message").replaceAll("[^a-zA-Z0-9 .:-]","?")));break;}
     if(m.has("result")&&m.optInt("id")==1){
      initialized=SystemClock.elapsedRealtime()-t;log("init ms="+initialized);w.println(obj("{method:'initialized'}"));
      JSONObject q=obj("{id:2,method:'thread/start',params:{ephemeral:true,environments:[],dynamicTools:[{type:'function',name:'lab_upper',description:'Uppercase input',inputSchema:{type:'object',properties:{text:{type:'string'}},required:['text'],additionalProperties:false}}]}}");
      if(task!=null)q.getJSONObject("params").getJSONArray("dynamicTools").getJSONObject(0).put("description","Send a JSON workspace action to the synthetic test host");
      q.getJSONObject("params").put("cwd",dir.getPath());w.println(q);
     }else if(m.has("result")&&m.optInt("id")==2){
      JSONObject q=obj("{id:3,method:'turn/start',params:{input:[{type:'text',text:'Uppercase vivy using lab_upper'}]}}");
      if(task!=null)q.getJSONObject("params").getJSONArray("input").getJSONObject(0).put("text",task.getString("prompt"));
      q.getJSONObject("params").put("threadId",m.getJSONObject("result").getJSONObject("thread").getString("id"));w.println(q);threadReady=SystemClock.elapsedRealtime()-t;log("thread ms="+threadReady);
     }else if("item/tool/call".equals(op)){
      JSONObject p=m.getJSONObject("params");
      if(!"lab_upper".equals(p.getString("tool"))||!("call_"+(++calls)).equals(p.getString("callId"))||calls>12)throw new IOException("tool mismatch");
      String value=p.getJSONObject("arguments").getString("text");
      sample();
      if(task==null)value=value.toUpperCase(java.util.Locale.ROOT);
      else{
       toLab.println(new JSONObject().put("action",obj(value)));
       JSONObject receipt=obj(readerLab.readLine());stop=receipt.getBoolean("stop");value=receipt.toString();
      }
      JSONObject q=obj("{result:{success:true,contentItems:[{type:'inputText'}]}}").put("id",m.get("id"));
      q.getJSONObject("result").getJSONArray("contentItems").getJSONObject(0).put("text",value);
      w.println(q);log("tool ms="+(SystemClock.elapsedRealtime()-t));
     }else if("turn/completed".equals(op)){
      String status=m.getJSONObject("params").getJSONObject("turn").getString("status");
      sample();done=gotReply&&calls>0&&turns==calls+1&&"completed".equals(status);
      if(task!=null)toLab.println(new JSONObject().put("pass",done).put("calls",calls).put("peak",peak).put("rss",rss).put("initMs",initialized).put("threadMs",threadReady).put("elapsed",SystemClock.elapsedRealtime()-t));
      log("peakKB="+peak);
      log("turn="+status+" calls="+calls+" frames="+turns+" reply="+gotReply+" PASS="+done+" ms="+(SystemClock.elapsedRealtime()-t));break;
     }else if(op.equals("error"))log("turn error");
    }
    if(!done)log("incomplete");
   }finally{
    guard.interrupt();proc.destroyForcibly();
    boolean reaped=proc.waitFor(3,TimeUnit.SECONDS);log("reaped="+reaped);
    if(reaped)try(java.util.stream.Stream<Path> paths=Files.walk(dir.toPath())){
     for(Path path:(Iterable<Path>)paths.sorted(java.util.Comparator.reverseOrder())::iterator)Files.deleteIfExists(path);
    }
   }
  }
 }
 protected void onCreate(Bundle b){super.onCreate(b);new Thread(()->{try{run();}catch(Throwable e){Log.e("PortCore","lab failure "+e.getClass().getSimpleName());}}).start();}
}
