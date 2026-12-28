package local.qa.vivy.oauth;

import android.app.Instrumentation;
import android.content.*;
import android.os.*;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.security.cert.Certificate;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Disposable emulator only. Isolated preferences and a process-local transport, no browser or Internet. */
public final class Replay extends Instrumentation {
  private Bundle args;
  private Object gateway;
  private boolean foreground=true;
  private static int refreshes,calls;
  private static volatile int revocations;
  private static boolean revokeOffline;
  private static int refreshStatus=200,responseStatus=200;
  private static String access="first",error="";
  private static final String ISSUER="https://auth.openai.com",BASE="https://api.openai.com/v1";
  private static final String REVOKE=ISSUER+"/api/accounts/oauth/revoke";
  private static final String MODEL="fixture-first";
  private static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
  public void onCreate(Bundle args){this.args=args;start();}

  private static final class Reply extends HttpsURLConnection {
    private final ByteArrayOutputStream body=new ByteArrayOutputStream();
    private String data="";
    private int status;
    Reply(URL url){super(url);}
    public void connect(){}
    public boolean usingProxy(){return false;}
    public void disconnect(){}
    public String getCipherSuite(){throw new AssertionError();}
    public Certificate[] getLocalCertificates(){return null;}
    public Certificate[] getServerCertificates(){return null;}
    public OutputStream getOutputStream(){return body;}
    public InputStream getInputStream(){return new ByteArrayInputStream(data.getBytes(UTF_8));}
    public InputStream getErrorStream(){return getInputStream();}
    public String getContentType(){return url.getPath().endsWith("responses")?"text/event-stream":"application/json";}
    public String getHeaderField(String key){return null;}
    public synchronized int getResponseCode()throws IOException{
      if(status!=0)return status;
      calls++;
      check(!getInstanceFollowRedirects()&&!getUseCaches(),"redirect/cache");
      String endpoint=url.toString(),sent=body.toString("UTF-8");
      if(endpoint.startsWith(BASE+"/")) {
        check(("Bearer "+access).equals(getRequestProperty("Authorization")),"wrong subscription");
      }else check(getRequestProperty("Authorization")==null,"credential outside inference");
      if(endpoint.equals(ISSUER+"/.well-known/openid-configuration")){
        data="{\"issuer\":\""+ISSUER+"\",\"revocation_endpoint\":\""+REVOKE+"\"}";
      }else if(endpoint.equals(REVOKE)){
        check(method.equals("POST")&&sent.contains("token_type_hint=refresh_token")&&sent.contains("client_id=oaiapp_"),"revoke");
        if(revocations==0)check(sent.contains("token=replacement&")&&sent.endsWith("client_id=oaiapp_two"),
            "wrong renewable session");
        revocations++;
        if(revokeOffline)return status=503;
      }else if(endpoint.equals(ISSUER+"/api/accounts/oauth/token")){
        check(method.equals("POST")&&sent.contains("grant_type=refresh_token")&&!sent.contains("scope=")
            &&sent.contains("refresh_token=old")&&sent.contains("resource=https%3A%2F%2Fapi.openai.com%2Fv1"),"rotation");
        refreshes++;
        if(refreshStatus!=200){data="{\"error\":\"invalid_grant\"}";return status=refreshStatus;}
        access="second";
        data="{\"expires_in\":3600,\"access_token\":\"second\",\"refresh_token\":\"replacement\",\"token_type\":\"Bearer\"}";
      }else if(endpoint.equals(BASE+"/models")){
        check(method.equals("GET")&&sent.isEmpty(),"model list");
        data="{\"models\":[{\"visibility\":\"hide\",\"base_instructions\":\"" + "x".repeat(740000) + "\"},"
            +"{\"slug\":\"fixture-first\",\"display_name\":\"First\",\"visibility\":\"list\"},"
            +"{\"slug\":\"fixture-last\",\"display_name\":\"Last\",\"visibility\":\"list\"}]}";
      }else if(endpoint.equals(BASE+"/responses")){
        check(method.equals("POST")&&"application/json".equals(getRequestProperty("Content-Type")),"response method");
        try {
          JSONObject input=new JSONObject(sent);
          check(!input.getBoolean("store")&&input.getBoolean("stream")&&input.getString("model").equals(MODEL)
              &&input.getJSONArray("input").getJSONObject(0).getString("content").equals("Ping"),"Responses shape");
          if(input.has("instructions")){
            JSONArray history=input.getJSONArray("input");
            check(!input.has("client_metadata")&&!history.getJSONObject(0).has("id")
                &&!input.has("previous_response_id")&&!input.has("metadata")
                &&"developer".equals(history.getJSONObject(0).getString("role"))
                &&"developer".equals(history.getJSONObject(1).optString("role"))
                &&"additional_tools".equals(history.getJSONObject(1).getString("type"))
                &&history.getJSONObject(1).getJSONArray("tools").getJSONObject(0).getString("name").equals("browse"),
                "Codex history and tools");
          }
        }catch(JSONException e){throw new AssertionError("malformed request");}
        if(responseStatus!=200){
          data="{\"error\":{\"code\":\""+error+"\"}}";
          if(responseStatus==400)data="{\"error\":{\"code\":\"invalid_function_parameters\",\"param\":\"input[1].tools[0].parameters\",\"message\":\"Invalid schema SECRET_TEST_897\"}}";
          return status=responseStatus;
        }
        data="data: {\"type\":\"response.output_text.delta\",\"delta\":\"OK\"}\n\n";
        if(error.isEmpty())data+="data: {\"type\":\"response.completed\",\"response\":{\"id\":\"fixture\",\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"OK\"}]}]}}\n\n";
        else if(!error.equals("eof"))data+="data: {\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\""+error+"\"}}}\n\n";
      }else throw new AssertionError("unexpected URL");
      return status=200;
    }
  }

  private Object call(String name,Object... values)throws Exception{
    for(Method m:gateway.getClass().getDeclaredMethods())if(name.equals(m.getName())&&values.length==m.getParameterCount()){
      m.setAccessible(true);
      try{return m.invoke(gateway,values);}
      catch(InvocationTargetException e){if(e.getCause() instanceof Error)throw (Error)e.getCause();throw (Exception)e.getCause();}
    }
    throw new NoSuchMethodException(name);
  }
  private String current()throws Exception{return (String)call("defaultRevision");}
  private String infer()throws Exception{return (String)call("requestText",call("modelRevision"),"Ping",null);}
  private void denied(String code)throws Exception{
    try{infer();throw new AssertionError("unexpected success");}
    catch(IOException e){
      String actual=e.getMessage();
      if("ModelFailure".equals(e.getClass().getSimpleName())){
        Field f=e.getClass().getDeclaredField("code");f.setAccessible(true);actual=(String)f.get(e);
      }
      check(code.equals(actual),"expected "+code+" got "+actual);
    }
  }
  private static JSONObject account(String id)throws Exception{
    return new JSONObject().put("client_id","oaiapp_"+id).put("issuer",ISSUER).put("subject",id)
        .put("email","shared@example.invalid").put("scope","openid offline_access chatgpt.tokens.use.direct")
        .put("access_token","first").put("refresh_token","old").put("id_token","local")
        .put("ext_agent_host_id","urn:uuid:"+UUID.randomUUID()).put("expires_at",System.currentTimeMillis()+3600000);
  }

  private void verify(Bundle result,Context context)throws Exception{
    Class<?> type=Class.forName("app.vivy.android.Gateway",true,context.getClassLoader());
    Constructor<?> init=type.getDeclaredConstructor(Context.class);init.setAccessible(true);
    gateway=init.newInstance(context);
    Field screen=type.getDeclaredField("foreground");screen.setAccessible(true);
    screen.set(gateway,(BooleanSupplier)()->foreground);
    JSONObject a=account("one");
    JSONArray models=(JSONArray)call("planModels",a);
    check(models.length()==2&&models.getJSONObject(0).getString("slug").equals(MODEL)
        &&models.getJSONObject(1).getString("display_name").equals("Last"),"catalog order");
    try{
      call("savePlan","",true,account("declined").put("scope","openid"),MODEL,false);
      throw new AssertionError("scope not enforced");
    }catch(IOException expected){check(current().isEmpty(),"invalid account stored");}
    call("savePlan","",true,a,MODEL,false);
    check(!(boolean)call("canSchedule"),"consent defaults off");
    check("OK".equals(infer()),"completion");
    JSONObject request=new JSONObject().put("input",new JSONArray().put(new JSONObject()
        .put("role","system").put("id","local-message").put("content","Ping"))).put("client_metadata",new JSONObject()).put("previous_response_id","old").put("metadata",new JSONObject())
        .put("tools",new JSONArray().put(new JSONObject().put("type","function").put("name","browse")));
    StringBuilder delta=new StringBuilder();
    byte[] stream=(byte[])call("responses",request,current(),null,null,(Consumer<String>)delta::append,
        (Consumer<JSONObject>)usage->{});
    check(delta.toString().equals("OK")&&new String(stream,UTF_8).contains("response.completed"),"Codex SSE");
    responseStatus=400;
    try{
      call("responses",request,current(),null,null,(Consumer<String>)chunk->{},(Consumer<JSONObject>)usage->{});
      throw new AssertionError("expected rejection");
    }catch(IOException e){
      Field f=e.getClass().getDeclaredField("requestDiagnostic");f.setAccessible(true);
      JSONObject diagnostic=(JSONObject)f.get(e);
      check("invalid_function_parameters".equals(diagnostic.getString("code")) &&
          "input.1.tools.0.parameters".equals(diagnostic.getString("param")) &&
          diagnostic.getJSONObject("tools").getInt("function")==1 &&
          !diagnostic.toString().contains("SECRET_TEST_897"),"redacted request diagnostic");
    }
    responseStatus=200;
    error="eof";denied("incomplete_stream");
    error="subscription_sharing_usage_limit_exceeded";denied("plan_limit");
    error="";
    responseStatus=429;error="subscription_sharing_usage_limit_exceeded";denied("plan_limit");
    responseStatus=403;error="subscription_sharing_user_not_eligible";denied("plan_unavailable");
    responseStatus=503;error="subscription_sharing_usage_unavailable";denied("unavailable");
    responseStatus=200;error="";
    check("OK".equals(infer()),"transient error discarded session");
    result.putString("catalog","filtered, ordered, streamed, truncated, limit");
    foreground=false;
    int before=calls;
    denied("plan_background");
    check(calls==before,"unexpected background I/O");
    call("savePlan",current(),false,null,MODEL,true);
    check((boolean)call("canSchedule")&&"OK".equals(infer()),"explicit grant");
    call("beginTurn");
    call("savePlan",current(),false,null,MODEL,false);
    before=calls;
    denied("plan_background");
    check(calls==before,"withdrawal during pinned turn");
    call("endTurn");
    foreground=true;
    String label=((JSONObject)call("editor",current())).getString("displayName");
    JSONObject b=account("two").put("expires_at",0);
    call("savePlan",current(),true,b,MODEL,true);
    foreground=false;
    check(!label.equals(((JSONObject)call("editor",current())).getString("displayName")),"account collision");
    String bound=current();
    try{
      call("savePlan",bound,false,a,MODEL,true);
      throw new AssertionError("account replacement");
    }catch(IOException expected){check(bound.equals(current()),"credential changed");}
    refreshStatus=503;
    denied("unavailable");
    refreshStatus=200;
    java.util.concurrent.FutureTask<String> parallel=new java.util.concurrent.FutureTask<>(this::infer);
    new Thread(parallel).start();
    check("OK".equals(infer())&&"OK".equals(parallel.get())&&refreshes==2,"replacement reuse");
    JSONObject book=(JSONObject)call("open",context.getSharedPreferences("vault",0).getString("localBook",""));
    for(String field:new String[]{"access_token","refresh_token","id_token"})
      check(!book.toString().contains(field),"exported OAuth");
    check((boolean)call("disconnect",current())&&revocations==1,"revoke");
    check(((List<?>)call("planAccounts")).size()==1,"retained registration");
    access="first";
    foreground=true;
    check(label.equals(((JSONObject)call("editor",current())).getString("displayName"))&&"OK".equals(infer()),"other account");
    call("savePlan",current(),false,a.put("expires_at",0),MODEL,true);
    refreshStatus=400;
    denied("auth");
    before=calls;
    denied("auth");
    check(calls==before&&!(boolean)call("canSchedule")&&call("planRegistration",current(),false)!=null,"terminal grant");
    call("savePlan",current(),false,account("one"),MODEL,false);
    revokeOffline=true;
    check(!(boolean)call("disconnect",current())&&current().isEmpty()&&revocations==3,"offline exit");
    check(((List<?>)call("planAccounts")).size()==2,"registration loss");
    revokeOffline=false;
    result.putString("session","consent, isolation, refresh, revoke, terminal rejection");
  }

  public void onStart(){
    Bundle result=new Bundle();
    String prefix="qa.subscription."+UUID.randomUUID()+".";
    ContextWrapper isolated=new ContextWrapper(getTargetContext()){
      public SharedPreferences getSharedPreferences(String key,int mode){return super.getSharedPreferences(prefix+key,mode);}
    };
    try{
      check(Build.FINGERPRINT.contains("sdk")&&"synthetic".equals(args.getString("fixture")),"isolated AVD required");
      URL.setURLStreamHandlerFactory(protocol->new URLStreamHandler(){
        protected URLConnection openConnection(URL url){
          check("https".equals(protocol),"non HTTPS");
          return new Reply(url);
        }
      });
      verify(result,isolated);
      // Deliver a successful exchange after cancellation, without launching a browser.
      android.app.Activity owner=startActivitySync(new Intent().setClassName(getTargetContext(),
          "app.vivy.android.ShellActivity").setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      Class<?> flow=Class.forName("app.vivy.android.ChatGptOAuth",true,isolated.getClassLoader());
      Constructor<?> create=flow.getDeclaredConstructor(android.app.Activity.class,java.util.function.BiConsumer.class);
      create.setAccessible(true);
      Method finish=flow.getDeclaredMethod("finish",JSONObject.class,String.class);
      finish.setAccessible(true);
      Object pending=create.newInstance(owner,null);
      JSONObject late=account("late");
      runOnMainSync(()->{
        try{finish.invoke(pending,null,"cancelled");finish.invoke(pending,late,"");}
        catch(Exception e){throw new AssertionError(e);}
      });
      for(int n=0;n<60&&revocations==3;n++)SystemClock.sleep(50);
      check(revocations==4,"late consent discarded without revocation");
      result.putString("cancel","late grant revoked");
    }catch(Throwable failure){
      result.putString("failure",android.util.Log.getStackTraceString(failure));
    }finally{
      for(String name:new String[]{"vault","local_oauth","image_studio"})getTargetContext().deleteSharedPreferences(prefix+name);
      finish(result.containsKey("failure")?0:-1,result);
    }
  }
}
