package app.vivy.android;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.lang.ref.WeakReference;
import java.net.*;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import org.json.JSONObject;
import static app.vivy.android.ChatGptGrant.*;
import static java.nio.charset.StandardCharsets.*;

/** One in-memory registration. No codes, JWTs or verifier in intents to Vivy, saved state or logs. */
final class ChatGptOAuth implements Application.ActivityLifecycleCallbacks {
  private final Handler main=new Handler(Looper.getMainLooper());
  private final WeakReference<Activity> owner;
  private final Application app;
  private BiConsumer<JSONObject,String> done;
  private volatile boolean ended;
  private boolean paused;
  static final int BROWSER=8491;
  // Fixed names and monotonic durations only. Never log the URL, callback or provider text.
  private final long started=android.os.SystemClock.elapsedRealtime();
  private volatile String stage="listener";
  private synchronized void phase(String next){
    if(ended)return;
    stage=next;
    timing(next,started);
  }
  static void timing(String phase,long start){
    android.util.Log.i("VivySIWC",measurement(phase,start,android.os.SystemClock.elapsedRealtime()));
  }
  static String measurement(String phase,long start,long now){
    return switch(phase){
      case "listener","browser","callback","token","identity","verified","cancelled","timeout",
          "failed","catalog","catalog_failed","catalog_resume","resume","refresh" -> phase;
      default -> "unknown";
    }+" elapsedMs="+Math.max(0L,now-start);
  }
  String stage(){return stage;}
  // Only the activity started for this request may be closed. Never bring
  // another task to the foreground or send the redirect URL to an app.
  private void returned(){
    main.post(()->{
      Activity a=owner.get();
      if(!ended && a!=null && !a.isDestroyed() && !a.isFinishing()){
        try { a.finishActivity(BROWSER); } catch(RuntimeException ignored){}
      }
    });
  }
  private String waitingUrl;
  private volatile ServerSocket listener;
  private volatile Socket peer;
  private volatile HttpURLConnection pending;
  private final Runnable deadline=()->finish(null,"timeout");

  private ChatGptOAuth(Activity activity,BiConsumer<JSONObject,String> callback){
    owner=new WeakReference<>(activity);
    app=activity.getApplication();
    done=callback;
  }
  static ChatGptOAuth start(Activity activity,JSONObject previous,BiConsumer<JSONObject,String> done){
    return start(activity,previous,false,done);
  }
  static ChatGptOAuth start(Activity activity,JSONObject previous,boolean consent,BiConsumer<JSONObject,String> done){
    if(Looper.myLooper()!=Looper.getMainLooper())throw new IllegalStateException("Start sign-in on main thread");
    ChatGptOAuth flow=new ChatGptOAuth(activity,done);
    // Retain only the registration binding. Optional id_token_hint is intentionally not placed in browser history.
    JSONObject saved=null;
    if(previous!=null){
      try {saved=new JSONObject(previous,new String[]{"client_id","subject","issuer"});}
      catch(org.json.JSONException invalid){saved=new JSONObject();}
    }
    final JSONObject registration=saved;
    flow.app.registerActivityLifecycleCallbacks(flow);
    flow.main.postDelayed(flow.deadline,TimeUnit.MINUTES.toMillis(5));
    new Thread(()->flow.run(registration,consent),"Vivy sign-in").start();
    return flow;
  }

  private static synchronized String hostId(Application app) throws IOException {
    SharedPreferences prefs=app.getSharedPreferences("chatgpt.host",0);
    String value=prefs.getString("installation",null);
    if(value!=null)return value;
    value="urn:uuid:"+UUID.randomUUID();
    check(prefs.edit().putString("installation",value).commit(),"unavailable");
    return value;
  }
  private void run(JSONObject previous,boolean consent){
    try {
      Attempt attempt=null;
      Code code=null;
      ChatGptGrant grant=new ChatGptGrant((url,body)->{
        if(!TOKEN.equals(url))phase("identity");
        return ChatGptGrant.request(url,body,c->{
        pending=c;
        if(ended)throw new Failure("cancelled");
      });});
      for(int n=0;n<2 && !ended;n++){
        phase("listener");
        try(ServerSocket socket=listen()){
          listener=socket;
          if(ended)return;
          attempt=n==0?new Attempt(socket.getLocalPort(),hostId(app),previous)
              :new Attempt(socket.getLocalPort(),attempt,code);
          String url=attempt.authorization(consent);
          phase("browser");
          main.post(()->open(url));
          try {code=receive(socket,attempt);}
          catch(Failure f){if(!ended)returned();throw f;}
          phase("token");
          returned();
        }
        if(ended)return;
        try {
          JSONObject record=grant.exchange(attempt,code);
          main.post(()->finish(record,""));
          return;
        } catch(Failure failure){
          if(n!=0 || !"reauth_required".equals(failure.getMessage()))throw failure;
        } finally { pending=null; }
      }
    } catch(Exception error){
      String safe=reason(error);
      main.post(()->finish(null,safe));
    } finally { listener=null; peer=null; pending=null; }
  }
  static ServerSocket listen() throws IOException {
    return new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"));
  }
  private Code receive(ServerSocket server,Attempt attempt) throws IOException {
    while(!ended){
      try(Socket socket=server.accept()){
        peer=socket;
        if(ended)break;
        socket.setSoTimeout(2500);
        Code code=handle(socket,attempt);
        if(code!=null)return code;
      } catch(Failure failure){throw failure;}
        catch(IOException ignored){if(server.isClosed() || peer==null)throw ignored;}
        finally {peer=null;}
    }
    throw new Failure("cancelled");
  }

  private void open(String url){
    if(ended)return;
    if(paused){waitingUrl=url;return;}
    Activity activity=owner.get();
    if(activity==null || activity.isFinishing() || activity.isDestroyed()){cancel();return;}
    try {
      // Chrome Custom Tabs protocol. Browsers without support handle the same HTTPS VIEW intent.
      Intent view=new Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
      Bundle extras=new Bundle();
      extras.putBinder("android.support.customtabs.extra.SESSION",null);
      view.putExtras(extras);
      phase("callback");
      activity.startActivityForResult(view,BROWSER);
    }catch(RuntimeException missing){finish(null,"browser");}
  }

  static Code handle(Socket socket,Attempt attempt) throws IOException {
    if(!socket.getInetAddress().isLoopbackAddress())return null;
    BufferedInputStream in=new BufferedInputStream(socket.getInputStream());
    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
    int last=0;
    while(last!=0x0d0a0d0a){
      int b=in.read();
      if(b<0 || b>127 || bytes.size()>=16384)return null;
      bytes.write(b);
      last=(last<<8)|b;
    }
    String[] lines=bytes.toString("US-ASCII").split("\r\n");
    if(lines.length==0)return null;
    String[] request=lines[0].split(" ",-1);
    boolean valid=request.length==3 && "GET".equals(request[0]) && request[2].matches("HTTP/1[.][01]");
    int hosts=0;
    for(int i=1;i<lines.length;i++){
      int colon=lines[i].indexOf(':');
      if(colon<=0)return null;
      String name=lines[i].substring(0,colon);
      if(name.equalsIgnoreCase("Host")){
        hosts++;
        valid &= lines[i].substring(colon+1).trim().equals("127.0.0.1:"+socket.getLocalPort());
      }
    }
    Code code;
    try { code=valid && hosts==1?attempt.callback(request[1]):null; }
    catch(Failure e){respond(socket,false);throw e;}
    respond(socket,code!=null);
    return code;
  }
  private static void respond(Socket socket,boolean ok){
    // Never echo a callback field, including error_description. No third-party
    // assets, script, referrer or credentials in the optional return link.
    boolean zh="zh".equals(java.util.Locale.getDefault().getLanguage());
    String title=zh?(ok?"已收到授权回调":"登录未完成"):(ok?"Response received":"Sign-in incomplete");
    String text=zh?(ok?"回到 Vivy 查看登录结果。":"请返回 Vivy 检查登录状态。"):
        (ok?"Return to Vivy to check your connection.":"Return to Vivy to check the sign-in status.");
    String html="<!doctype html><html lang='"+(zh?"zh":"en")+"'><meta charset=utf-8>"+
        "<meta name=viewport content='width=device-width,initial-scale=1'><title>Vivy</title>"+
        "<style>body{font:16px/1.5 system-ui;color:#171717;margin:0}main{max-width:27rem;margin:16vh auto;padding:24px}"+
        "b{font-size:20px;letter-spacing:-.6px}h1{font-size:25px;margin:32px 0 4px}p{color:#555;margin:0 0 28px}"+
        "a{display:block;background:#171717;color:white;border-radius:28px;text-align:center;padding:13px;text-decoration:none}"+
        "small{display:block;text-align:center;color:#666;margin-top:14px}</style><main><b>vivy</b><h1>"+title+"</h1><p>"+text+
        "</p><a href='vivy-return://connection/close'>"+(zh?"返回 Vivy":"Return to Vivy")+
        "</a><small>"+(zh?"也可以使用系统返回键":"You can also use Back")+"</small></main></html>";
    byte[] bytes=html.getBytes(UTF_8);
    String header="HTTP/1.1 "+(ok?"200 OK":"400 Bad Request")+"\r\nContent-Type: text/html; charset=utf-8\r\n"
        +"Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n"
        +"Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'\r\n"
        +"Connection: close\r\nContent-Length: "+bytes.length+"\r\n\r\n";
    try {OutputStream out=socket.getOutputStream();out.write(header.getBytes(US_ASCII));out.write(bytes);out.flush();}
    catch(IOException ignored){}
  }

  void cancel(){
    if(Looper.myLooper()==Looper.getMainLooper())finish(null,"cancelled");
    else main.post(()->finish(null,"cancelled"));
  }
  // Exchange may have succeeded just as the owner cancelled or was destroyed.
  // Only the callback takes ownership of a live grant.
  private static void discard(JSONObject result){
    if(result!=null&&!result.optString("refresh_token").isEmpty())
      new Thread(()->revoke(result),"Vivy discard sign-in").start();
  }
  private void finish(JSONObject result,String reason){
    if(ended){discard(result);return;}
    ended=true;
    timing(result!=null?"verified":("timeout".equals(reason)||"cancelled".equals(reason)?reason:"failed"),started);
    main.removeCallbacks(deadline);
    app.unregisterActivityLifecycleCallbacks(this);
    Activity activity=owner.get();
    owner.clear();
    waitingUrl=null;
    BiConsumer<JSONObject,String> callback=done;
    done=null;
    try {if(listener!=null)listener.close();}catch(Exception ignored){}
    try {if(peer!=null)peer.close();}catch(Exception ignored){}
    HttpURLConnection http=pending;
    if(http!=null)new Thread(http::disconnect,"Vivy end sign-in").start();
    if(callback!=null && activity!=null && !activity.isDestroyed() && !activity.isFinishing())
      callback.accept(result,reason);
    else discard(result);
  }
  @Override public void onActivityDestroyed(Activity a){if(a==owner.get()){done=null;cancel();}}
  @Override public void onActivityCreated(Activity a,Bundle state){}
  @Override public void onActivityStarted(Activity a){}
  @Override public void onActivityResumed(Activity a){
    if(a!=owner.get())return;
    if(!ended)timing("resume",started);
    paused=false;
    if(waitingUrl!=null){
      String url=waitingUrl;
      waitingUrl=null;
      open(url);
    }
  }
  @Override public void onActivityPaused(Activity a){if(a==owner.get())paused=true;}
  @Override public void onActivityStopped(Activity a){}
  @Override public void onActivitySaveInstanceState(Activity a,Bundle state){}

  static boolean canUsePlan(JSONObject record){return ChatGptGrant.canUsePlan(record);}
  // The credential owner serializes read -> refresh -> atomic replacement for each registration.
  static JSONObject refresh(JSONObject record) throws IOException {
    long start=android.os.SystemClock.elapsedRealtime();
    try {return new ChatGptGrant(ChatGptGrant::request).refresh(record);}
    catch(Exception error){throw new IOException(reason(error));}
    finally {timing("refresh",start);}
  }
  static boolean revoke(JSONObject record){
    for(int i=0;i<2;i++){
      try {
        synchronized(record){new ChatGptGrant(ChatGptGrant::request).revoke(record);}
        return true;
      } catch(Exception e){
        if(i!=0 || !reason(e).matches("network|unavailable"))return false;
        try {Thread.sleep(500);}catch(InterruptedException stop){Thread.currentThread().interrupt();return false;}
      }
    }
    return false;
  }
}
