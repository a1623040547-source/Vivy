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
 volatile int peak;
 BufferedReader readerLab; PrintWriter toLab;
 void sample(){
  File[] entries=new File("/proc").listFiles();
  if(entries==null)return;
  for(File dir:entries)try{
   if(!dir.getName().matches("[0-9]+"))continue;
   if(!Files.readSymbolicLink(new File(dir,"exe").toPath()).toString().endsWith("libprobe.so"))continue;
   for(String row:Files.readAllLines(new File(dir,"status").toPath()))if(row.startsWith("VmHWM:"))peak=Math.max(peak,Integer.parseInt(row.replaceAll("[^0-9]","")));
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
     boolean next=task!=null?!stop&&turns<=task.getJSONArray("actions").length():turns==1;
     JSONObject item=next?obj("{type:'function_call',name:'lab_upper'}").put("call_id","call_"+turns)
       .put("arguments",new JSONObject().put("text",task==null?"vivy":task.getJSONArray("actions").getJSONObject(turns-1).toString()).toString()):
      obj("{type:'message',role:'assistant',id:'msg_last',content:[{type:'output_text',text:'done'}]}");
     if(task==null&&turns==2)gotReply=gotReply&&body.contains("VIVY");
     JSONObject rsp=new JSONObject().put("id","response_"+turns);
     payload="data: "+new JSONObject().put("type","response.created").put("response",rsp)+"\n\ndata: "+new JSONObject().put("type","response.output_item.done").put("item",item)+"\n\ndata: "+new JSONObject().put("type","response.completed").put("response",rsp)+"\n\n";
    }
    byte[] bytes=payload.getBytes("UTF-8");
    OutputStream out=socket.getOutputStream();out.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: "+type+"\r\nContent-Length: "+bytes.length+"\r\n\r\n").getBytes("UTF-8"));out.write(bytes);out.flush();
   }
  }}catch(Exception e){if(!ss.isClosed())log("fixture "+e);}
 }
 void run()throws Exception{
  if(!getIntent().getBooleanExtra("suite",false)){session();return;}
  try(Socket socket=new Socket("127.0.0.1",37645)){
   socket.setSoTimeout(15000);
   readerLab=new BufferedReader(new InputStreamReader(socket.getInputStream(),"UTF-8"));
   toLab=new PrintWriter(socket.getOutputStream(),true);
   for(int i=0;i<24;i++){
    String row=readerLab.readLine();if(row==null||row.equals("end"))return;
    task=obj(row);turns=peak=0;stop=gotReply=false;session();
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
   Thread guard=new Thread(()->{try{Thread.sleep(45000);proc.destroyForcibly();}catch(InterruptedException ok){}});guard.start();
   try{
    PrintWriter w=new PrintWriter(proc.getOutputStream(),true);
    BufferedReader reader=new BufferedReader(new InputStreamReader(proc.getInputStream()));
    w.println(obj("{id:1,method:'initialize',params:{clientInfo:{name:'vivylab',version:'1'},capabilities:{experimentalApi:true}}}"));
    int calls=0;boolean done=false;
    for(String line;(line=reader.readLine())!=null;){
     JSONObject m=obj(line);
     String op=m.optString("method","");
     if(m.has("error")){log("rpc "+m.getJSONObject("error").optString("message").substring(0,Math.min(320,m.getJSONObject("error").optString("message").length())));break;}
     if(m.has("result")&&m.optInt("id")==1){
      log("init ms="+(SystemClock.elapsedRealtime()-t));w.println(obj("{method:'initialized'}"));
      JSONObject q=obj("{id:2,method:'thread/start',params:{ephemeral:true,environments:[],dynamicTools:[{type:'function',name:'lab_upper',description:'Uppercase input',inputSchema:{type:'object',properties:{text:{type:'string'}},required:['text'],additionalProperties:false}}]}}");
      if(task!=null)q.getJSONObject("params").getJSONArray("dynamicTools").getJSONObject(0).put("description","Send a JSON workspace action to the synthetic test host");
      q.getJSONObject("params").put("cwd",dir.getPath());w.println(q);
     }else if(m.has("result")&&m.optInt("id")==2){
      JSONObject q=obj("{id:3,method:'turn/start',params:{input:[{type:'text',text:'Uppercase vivy using lab_upper'}]}}");
      if(task!=null)q.getJSONObject("params").getJSONArray("input").getJSONObject(0).put("text",task.getString("prompt"));
      q.getJSONObject("params").put("threadId",m.getJSONObject("result").getJSONObject("thread").getString("id"));w.println(q);log("thread ms="+(SystemClock.elapsedRealtime()-t));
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
      if(task!=null)toLab.println(new JSONObject().put("pass",done).put("calls",calls).put("peak",peak).put("elapsed",SystemClock.elapsedRealtime()-t));
      log("peakKB="+peak);
      log("turn="+status+" calls="+calls+" frames="+turns+" reply="+gotReply+" PASS="+done+" ms="+(SystemClock.elapsedRealtime()-t));break;
     }else if(op.equals("error"))log("error "+line.substring(0,Math.min(400,line.length())));
    }
    if(!done)log("incomplete");
   }finally{
    guard.interrupt();proc.destroyForcibly();log("reaped="+proc.waitFor(3,TimeUnit.SECONDS));
   }
  }
 }
 protected void onCreate(Bundle b){super.onCreate(b);new Thread(()->{try{run();}catch(Throwable e){Log.e("PortCore","lab failure",e);}}).start();}
}
