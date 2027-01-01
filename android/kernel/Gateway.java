package app.vivy.android;

import android.content.Context;
import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.*;
import org.json.*;

final class Gateway {
  private static final String DEEPSEEK_MODEL = "deepseek-flash";
  final Context context;
  volatile HttpsURLConnection connection;
  volatile boolean cancelled;

  interface Connections { HttpsURLConnection open(URL url) throws IOException; }
  private final Connections connections;

  Gateway(Context c) {
    this(c, url -> (HttpsURLConnection) url.openConnection());
  }

  Gateway(Context c, Connections connections) {
    this.connections = connections;
    context = c;
    foreground=()->c instanceof Main main && main.visible();
  }

  // Keep the worker application-scoped, but check live visibility for each plan request.
  static Gateway evaluation(Main owner) {
    Gateway worker=new Gateway(owner.getApplicationContext());
    var screen=new java.lang.ref.WeakReference<>(owner);
    worker.foreground=()->{
      Main page=screen.get();
      return page!=null && page.visible();
    };
    return worker;
  }

  // The encrypted connection is scoped to one live turn. It never enters a checkpoint.
  private volatile String pinned;
  private volatile long epoch;

  long epoch() {
    return context.getSharedPreferences("vault",0).getLong("disconnectEpoch",0);
  }

  private volatile TurnTls turnTls;

  void beginTurn() {
    turnTls=new TurnTls();
    epoch=epoch();
    pinned=defaultRevision();
  }

  private java.util.function.BooleanSupplier foreground;

  void join(Gateway source) {
    turnTls=source.turnTls;
    foreground=source.foreground;
    effortCatalog=source.effortCatalog;
    epoch=source.epoch;
    pinned=source.pinned;
  }

  Gateway transport() {
    Gateway scoped=new Gateway(context.getApplicationContext(),connections);
    scoped.join(this);
    return scoped;
  }

  void endTurn() {
    turnTls=null;
    pinned=null;
  }

  private Key key() throws Exception { return platformKey("vivy",true); }

  static Key folderKey(boolean create) throws Exception {
    return platformKey("vivy.connections.folder",create);
  }

  private static synchronized Key platformKey(String alias,boolean create) throws Exception {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    if (ks.containsAlias(alias)) return ks.getKey(alias, null);
    if (!create) throw new IOException("Installation key unavailable");
    KeyGenerator g = KeyGenerator.getInstance("AES", "AndroidKeyStore");
    g.init(
        new KeyGenParameterSpec.Builder(
                alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
    return g.generateKey();
  }

  void configure(String expected,boolean add,String endpoint, String token, String model, String pin, String displayName, boolean retainChat)
      throws Exception {
    JSONObject prior = !add && !expected.isEmpty() ? open(expected) : null;
    if(prior!=null&&prior.optBoolean("chatgpt"))throw new ModelFailure("auth");
    if (endpoint.isEmpty()) {
      endpoint = ConnectionBook.DEEPSEEK_URL;
      if(model.isEmpty())model = DEEPSEEK_MODEL;
    }
    URL u = new URL(endpoint);
    if (!"https".equals(u.getProtocol())
        || u.getHost().isEmpty()
        || u.getUserInfo() != null
        || u.getQuery() != null
        || u.getRef() != null)
      throw new IOException("Enter a full HTTPS URL without credentials or query");
    if (!pin.isEmpty() && !pin.matches("[0-9a-fA-F]{64}"))
      throw new IOException("Use a SHA-256 certificate fingerprint");
    if(prior!=null && pin.isEmpty() && endpoint.equals(prior.optString("url")))pin=prior.optString("pin");
    token=ConnectionBook.credential(prior,endpoint,pin,token);
    if(displayName.length()>100 || displayName.contains(token) || model.contains(token))
      throw new IOException("Invalid connection label");
    JSONObject obj =
        new JSONObject()
            .put("url", endpoint)
            .put("token", token)
            .put("model", model)
            .put("pin", pin)
            .put("displayName",displayName)
            .put("imageModel",prior!=null?prior.optString("imageModel",ConnectionFolder.legacyImage(this)):"gpt-image-1");
    if(prior!=null && endpoint.equals(prior.optString("url")) && model.equals(prior.optString("model")) &&
        token.equals(prior.optString("token")) && pin.equals(prior.optString("pin"))) {
      obj = prior.put("displayName",displayName);
    } else if(prior!=null && endpoint.equals(prior.optString("url")) && token.equals(prior.optString("token"))
        && pin.equals(prior.optString("pin")) && prior.has("manualEfforts")) {
      obj.put("manualEfforts",prior.getJSONObject("manualEfforts"));
    }
    // Adding a provider does not consent to routing chat or images to it.
    if(retainChat)obj.put("imageProvider","").put("imageModel","");
    ConnectionFolder.store(this,expected,seal(obj),add,null,retainChat);
  }

  // Native editor only. Never return credentials, certificate pins or a secret-bearing URL.
  JSONObject editor(String revision) throws Exception {
    JSONObject cfg=open(revision);
    String endpoint=ConnectionBook.safe(cfg,"url");
    return new JSONObject().put("displayName",ConnectionBook.safe(cfg,"displayName"))
        .put("chatgpt",cfg.optBoolean("chatgpt")).put("background",cfg.optBoolean("chatgpt")&&new PlanSessions(this).allowsBackground(cfg))
        .put("url",endpoint).put("preset",ConnectionBook.DEEPSEEK_URL.equals(endpoint)&&cfg.optString("pin").isEmpty())
        .put("model",ConnectionBook.safe(cfg,"model")).put("pinned",!cfg.optString("pin").isEmpty())
        .put("imageModel",ConnectionBook.safe(cfg,"imageModel"))
        .put("manualAllowed",canConfigureEffort(cfg))
        .put("efforts",new JSONArray(java.util.Arrays.asList(ChatWire.manualEfforts(cfg,modelId(cfg)))));
  }

  String imageModel() throws Exception {
    JSONObject cfg=config();
    if(cfg.has("imageProvider") && cfg.optString("imageProvider").isEmpty())return "";
    return cfg.has("imageModel")?ConnectionBook.safe(cfg,"imageModel"):ConnectionFolder.legacyImage(this);
  }

  JSONObject imageRoutes(String expected) throws Exception {
    return ConnectionFolder.imageRoutes(this,expected);
  }

  void setImageRoute(String expected,String id,String model) throws Exception {
    ConnectionFolder.setImageRoute(this,expected,id,model);
  }



  boolean folderEnabled() { return context.getSharedPreferences("vault",0).contains("tree"); }

  boolean disconnect(String expected) throws Exception {
    return new PlanSessions(this).disconnect(expected);
  }

  boolean canSchedule() {
    try {
      JSONObject cfg=config();
      return !cfg.optBoolean("chatgpt")||new PlanSessions(this).allowsBackground(cfg);
    } catch(Exception e) { return false; }
  }

  JSONObject planRegistration(String expected,boolean add) {
    return new PlanSessions(this).registration(expected,add);
  }

  java.util.List<JSONObject> planAccounts() { return new PlanSessions(this).accounts(); }
  void planIdentity(JSONObject auth) throws Exception { new PlanSessions(this).identity(auth); }
  void savePlan(String expected,boolean add,JSONObject auth,String model,boolean background) throws Exception {
    new PlanSessions(this).save(expected,add,auth,model,background);
  }

  JSONArray planModels(JSONObject auth) throws Exception {
    long started=android.os.SystemClock.elapsedRealtime();
    try {
      JSONArray rows=loadPlanModels(auth);
      ChatGptOAuth.timing("catalog",started);
      return rows;
    } catch(Exception failure) {
      ChatGptOAuth.timing("catalog_failed",started);
      throw failure;
    }
  }
  private JSONArray loadPlanModels(JSONObject auth) throws Exception {
    if(auth==null) {
      JSONObject active=open(defaultRevision());
      if(!active.optBoolean("chatgpt"))throw new ModelFailure("auth");
      return models(active).getJSONArray("data");
    }
    if(!ChatGptOAuth.canUsePlan(auth))throw new ModelFailure("auth");
    if(!foreground.getAsBoolean())throw new ModelFailure("foreground");
    String token;
    try {
      token=new ChatGptGrant(ChatGptGrant::request).draftToken(auth,System.currentTimeMillis());
    } catch(ChatGptGrant.Failure failure) {
      throw new ModelFailure("reauth_required".equals(failure.getMessage())?"auth":"unavailable");
    }
    if(!foreground.getAsBoolean())throw new ModelFailure("foreground");
    JSONObject cfg=new JSONObject().put("pin","").put("token",token);
    HttpsURLConnection h=(HttpsURLConnection)new URL(PlanTransport.MODELS).openConnection();
    try {
      configureTransport(h,cfg,null,false);
      int status=h.getResponseCode();
      if(status!=200)throw catalogError(h,status);
      return PlanCatalog.read(h.getInputStream());
    } finally {h.disconnect();}
  }

  private static ModelFailure catalogError(HttpsURLConnection h,int status) {
    String reason="";
    try(InputStream error=h.getErrorStream()){
      if(error!=null){
        byte[] sample=new byte[8192];
        int n=0,count;
        while(n<sample.length && (count=error.read(sample,n,sample.length-n))>0)n+=count;
        reason=new String(sample,0,n,java.nio.charset.StandardCharsets.UTF_8);
      }
    }catch(IOException ignored){}
    return ModelFailure.planService(status,reason,h.getHeaderField("Retry-After"));
  }

  String seal(JSONObject obj) throws Exception {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, key());
    return encode(c.getIV()) + "." + encode(c.doFinal(obj.toString().getBytes("UTF-8")));
  }

  // The encrypted record is also an opaque revision. No credentials are returned
  // to the worker and switching never accepts an endpoint, token or certificate.
  String modelRevision() {
    String snapshot=pinned;
    if (snapshot==null) return defaultRevision();
    return epoch==epoch() ? snapshot : "";
  }

  String defaultRevision() {
    return context.getSharedPreferences("vault", 0).getString("model", "");
  }

  String profileKey() { return profileKey(modelRevision()); }

  static String profileKey(String revision) {
    return java.util.UUID.nameUUIDFromBytes(revision.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
  }

  private static boolean canConfigureEffort(JSONObject cfg) throws Exception {
    String url=cfg.optString("url"),id=modelId(cfg);
    return !id.isEmpty() && url.matches("https://.+/(chat/completions|responses)/?")
        && ChatWire.officialEfforts(new URL(url).getAuthority(),id)==null;
  }

  void saveEfforts(String expected,String[] levels) throws Exception {
    JSONObject cfg=open(expected);
    if(!canConfigureEffort(cfg))throw new IOException("Unsupported connection");
    ChatWire.setManualEfforts(cfg,modelId(cfg),levels);
    ConnectionFolder.store(this,expected,seal(cfg));
  }

  private ChatWire.EffortCatalog effortCatalog=new ChatWire.EffortCatalog();

  ChatWire.EffortOptions effortOptions(boolean refresh) throws Exception {
    String profile=profileKey();
    ChatWire.EffortOptions options=effortCatalog.get(profile,refresh,()->{
      if(!profile.equals(profileKey()))throw new ModelFailure("changed");
      if(cancelled)throw new InterruptedIOException();
      ChatWire.EffortOptions loaded=loadEfforts();
      if(cancelled)throw new InterruptedIOException();
      return loaded;
    });
    if(!profile.equals(profileKey()))throw new ModelFailure("changed");
    return options;
  }

  void rejectEffort(String revision,String level){
    if(!level.isEmpty() && revision.equals(modelRevision()))effortCatalog.reject(profileKey(),level);
  }

  private ChatWire.EffortOptions loadEfforts() throws Exception {
    ChatWire.EffortOptions empty=new ChatWire.EffortOptions(new String[0],false);
    if(!ready())return empty;
    JSONObject cfg=config();
    String id=modelId(cfg),endpoint=cfg.optString("url");
    if(id.isEmpty() || endpoint.isEmpty())return empty;
    String[] official=ChatWire.officialEfforts(new URL(endpoint).getAuthority(),id);
    if(official!=null)return new ChatWire.EffortOptions(official,false);
    if(!canConfigureEffort(cfg))return empty;
    String[] declared;
    try {
      JSONObject catalog=models(cfg,true);
      if(catalog.optJSONArray("data")==null)throw new ModelFailure("protocol");
      declared=ChatWire.declaredEfforts(catalog,id);
    } catch(ModelFailure e) {
      if(e.http!=404 && e.http!=405)throw e;
      declared=null;
    }
    return declared==null ? new ChatWire.EffortOptions(ChatWire.manualEfforts(cfg,id),true)
        : new ChatWire.EffortOptions(declared,false);
  }

  static String modelId(JSONObject cfg) {
    String id = cfg.optString("model");
    return cfg.optString("url").isEmpty() && id.isEmpty() ? "gemini-flash-latest" : id;
  }

  String prepareSelection(JSONObject cfg, String target) throws Exception {
    JSONObject selected = new JSONObject(cfg.toString());
    selected
        .put("previousModel", modelId(cfg))
        .put("model", target)
        .put("verifiedAt", System.currentTimeMillis());
    return seal(selected);
  }

  void activateSelection(String expected, String prepared) throws IOException {
    if (!expected.equals(modelRevision())) throw new IOException("Changed connection");
    ConnectionFolder.store(this,expected,prepared);
    if (pinned!=null) pinned=prepared;
  }

  static String encode(byte[] a) {
    return Base64.encodeToString(a, Base64.NO_WRAP);
  }

  boolean ready() {
    return !modelRevision().isEmpty();
  }

  JSONObject config() throws Exception {
    return open(modelRevision());
  }

  JSONObject open(String revision) throws Exception {
    String[] parts = revision.split("\\.");
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], 0)));
    return new JSONObject(new String(c.doFinal(Base64.decode(parts[1], 0)), "UTF-8"));
  }

  static String hash(byte[] bytes) throws Exception {
    StringBuilder s = new StringBuilder();
    for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
      s.append(String.format(java.util.Locale.US, "%02x", b));
    return s.toString();
  }

  static boolean matches(X509Certificate cert, String pin) {
    try {
      cert.checkValidity();
      return hash(cert.getEncoded()).equalsIgnoreCase(pin);
    } catch (Exception e) {
      return false;
    }
  }

  int catalogSize(String expected) throws Exception {
    if (!expected.equals(defaultRevision())) throw new ModelFailure("changed");
    Gateway probe = transport();
    JSONObject cfg = probe.open(expected);
    ConnectionFolder.verify(probe, cfg);
    JSONObject catalog = probe.models(cfg);
    JSONArray rows = catalog.optJSONArray("data");
    return (rows != null ? rows : catalog.getJSONArray("models")).length();
  }

  // One public capacity hint per active model, learned only from normal
  // catalog reads. No new network request or stored account identifiers.
  private static String windowKey(JSONObject cfg) throws Exception {
    String binding=cfg.optString("url")+"\n"+modelId(cfg)+"\n"+cfg.optString("token");
    return hash(binding.getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  long knownWindow(JSONObject cfg) throws Exception {
    var prefs=context.getSharedPreferences("model-window",0);
    long age=System.currentTimeMillis()-prefs.getLong("at",0);
    return age>=0 && age<86400000L && windowKey(cfg).equals(prefs.getString("key","")) ? prefs.getLong("size",0) : 0;
  }

  JSONObject models(JSONObject cfg) throws Exception {
    return models(cfg,false);
  }

  private JSONObject models(JSONObject cfg,boolean effortProbe) throws Exception {
    String endpoint = cfg.getString("url");
    boolean gemini = endpoint.isEmpty();
    String url;
    if (gemini) url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000";
    else {
      URL source = new URL(endpoint);
      if (!source.getProtocol().equals("https")) throw new IOException();
      String path = source.getPath();
      String suffix = path.replaceFirst("/$","").endsWith("/responses") ? "/responses" : "/chat/completions";
      if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
      String prefix =
          path.endsWith(suffix) ? path.substring(0, path.length() - suffix.length()) : "";
      URL catalog = new URL(source, prefix + "/models");
      if (!source.getProtocol().equals(catalog.getProtocol())
          || !source.getHost().equalsIgnoreCase(catalog.getHost())
          || source.getPort() != catalog.getPort()
          || catalog.getUserInfo() != null) throw new IOException();
      url = catalog.toString();
    }
    JSONObject result=new JSONObject(new String(exchange(url,cfg,null,gemini,null,null,effortProbe),"UTF-8"));
    long size=ContextBudget.available(result.optJSONArray("data"),modelId(cfg));
    if(size>0)context.getSharedPreferences("model-window",0).edit().putString("key",windowKey(cfg))
        .putLong("size",size).putLong("at",System.currentTimeMillis()).apply();
    return result;
  }

  private static boolean usesResponses(String url) throws MalformedURLException {
    return new URL(url).getPath().replaceFirst("/$","").endsWith("/responses");
  }

  private static void attach(JSONObject request,Images.Attachment image,boolean responses) throws Exception {
    if(image==null)return;
    JSONObject row=new JSONObject().put("role","user").put("content","");
    image.attach(new JSONObject().put("messages",new JSONArray().put(row)),"openai");
    ChatWire.appendMedia(request,row.get("content"),responses);
  }

  ChatWire.Continuation continuation(File store) {
    return new ChatWire.Continuation() {
      public String read(String id) throws Exception {
        File path=new File(store,"continuations/"+id);
        if (!path.isFile())return null;
        String sealed=new String(new android.util.AtomicFile(path).readFully(),"UTF-8");
        String[] parts=sealed.split("[.]");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(parts[0],0)));
        JSONObject row=new JSONObject(new String(cipher.doFinal(Base64.decode(parts[1],0)),"UTF-8"));
        if(!id.equals(row.getString("id")) || !store.getPath().equals(row.getString("scope")))
          throw new ModelFailure("changed");
        return row.getString("opaque");
      }
      public void write(String id,String value) throws Exception {
        String sealed=seal(new JSONObject().put("id",id).put("scope",store.getPath()).put("opaque",value));
        android.util.AtomicFile file=new android.util.AtomicFile(new File(store,"continuations/"+id));
        FileOutputStream out=file.startWrite();
        try { out.write(sealed.getBytes("UTF-8")); file.finishWrite(out); }
        catch(Exception failed){file.failWrite(out);throw failed;}
      }
    };
  }

  volatile int received, retained, responseStatus;
  interface WriteBarrier { void beforeWrite() throws IOException; }
  WriteBarrier modelWrite;
  RequestProjection oneExchange;
  volatile boolean pendingPost;
  private volatile ModelAdapter.Transfer reading;
  int receivedNow(){ ModelAdapter.Transfer t=reading; return t==null?received:t.bytes; }
  int retainedNow(){ ModelAdapter.Transfer t=reading; return t==null?retained:t.chars; }
  ResearchRoute.Catalog researchModels(String expected) throws Exception {
    return researchModels(expected,null);
  }

  ResearchRoute.Catalog researchModels(String expected,String account) throws Exception {
    if(cancelled || !expected.equals(defaultRevision()) || !expected.equals(modelRevision()))
      throw new ModelFailure("changed");
    ConnectionBook book=ConnectionFolder.routingBook(this,expected);
    ResearchRoute.Catalog catalog=ResearchRoute.discover(profileKey(),book,cfg->{
      if(cancelled || !expected.equals(defaultRevision()) || !expected.equals(modelRevision()))
        throw new ModelFailure("changed");
      return models(cfg,true);
    },android.os.SystemClock.elapsedRealtime(),account);
    if(cancelled || !expected.equals(defaultRevision()) || !expected.equals(modelRevision()))
      throw new ModelFailure("changed");
    return catalog;
  }

  ResearchRoute.Evidence compareResearch(String revision,ResearchRoute.Catalog catalog,String candidate,
      java.util.function.BooleanSupplier present,JSONArray completed,ResearchTrial.Commit commit)throws Exception {
    String profile=profileKey();
    if(!catalog.accepts(candidate,profile,android.os.SystemClock.elapsedRealtime()) || !present.getAsBoolean())
      throw new ModelFailure("changed");
    JSONObject prior=completed.optJSONObject(completed.length()-1);
    if(prior!=null)catalog=catalog.retainWindows(candidate,prior.optLong("baseWindow"),prior.optLong("candidateWindow"));
    ResearchRoute.Catalog refreshed=researchModels(revision,catalog.target(candidate).account());
    if(!refreshed.current().equals(catalog.current()) || !refreshed.accepts(candidate,profile,refreshed.checked()))
      throw new ModelFailure("changed");
    ResearchRoute.Catalog fresh=refreshed.retainWindows(candidate,catalog.window(catalog.current()),catalog.window(candidate));
    ResearchTrial.Pair result=ResearchTrial.compare(fresh.current(),candidate,(model,request,wire)->{
      if(cancelled || !present.getAsBoolean() || !revision.equals(defaultRevision()) ||
          !fresh.accepts(candidate,profile,android.os.SystemClock.elapsedRealtime()))throw new ModelFailure("changed");
      return sendModel(request,revision,wire,null,null,sample->{},null,fresh.target(model));
    },completed,rows->{
      rows.getJSONObject(rows.length()-1).put("baseWindow",fresh.window(fresh.current()))
          .put("candidateWindow",fresh.window(candidate));
      commit.save(rows);
    });
    return new ResearchRoute.Evidence(fresh,result);
  }

  byte[] responses(JSONObject request, String revision, ChatWire wire, Images.Attachment image,
      java.util.function.Consumer<String> progress,java.util.function.Consumer<JSONObject> usage) throws Exception {
    return responses(request,revision,wire,image,progress,usage,null);
  }

  byte[] responses(JSONObject request, String revision, ChatWire wire, Images.Attachment image,
      java.util.function.Consumer<String> progress,java.util.function.Consumer<JSONObject> usage,
      SessionLog.RoomAttempt trace) throws Exception {
    return sendModel(request,revision,wire,image,progress,usage,trace,null);
  }

  byte[] researchResponses(JSONObject request,String revision,ChatWire wire,Images.Attachment image,
      java.util.function.Consumer<String> progress,java.util.function.Consumer<JSONObject> usage,
      SessionLog.RoomAttempt trace,ResearchRoute.Evidence approval,Runnable fallback) throws Exception {
    if(approval==null)return responses(request,revision,wire,image,progress,usage,trace);
    if(cancelled)throw new InterruptedIOException();
    if(image!=null || !revision.equals(defaultRevision()) ||
        ResearchRoute.enabled(profileKey(),android.os.SystemClock.elapsedRealtime())!=approval){
      fallback.run();
      return responses(request,revision,wire,image,progress,usage,trace);
    }
    try {
      return sendModel(request,revision,approval.scopedWire(wire),null,progress,usage,trace,approval.target());
    } catch(Exception failure){
      ResearchRoute.disable(approval);
      // Only a rejection before generation may be retried here. A partial or
      // ambiguous response must use the ordinary provider recovery path.
      if(!cancelled && failure instanceof ModelFailure rejected && received==0 &&
          !rejected.code.equals("plan_limit") &&
          (rejected.http==400 || rejected.http==404 || rejected.http==422 ||
              rejected.code.equals("changed") || rejected.code.equals("plan_background")) &&
          revision.equals(defaultRevision()) && revision.equals(modelRevision())){
        fallback.run();
        return responses(request,revision,wire,image,progress,usage,trace);
      }
      throw failure;
    }
  }

  // Resolve the approved account again on every request without changing the chat default.
  private byte[] sendModel(JSONObject request,String revision,ChatWire wire,Images.Attachment image,
      java.util.function.Consumer<String> progress,java.util.function.Consumer<JSONObject> usage,
      SessionLog.RoomAttempt trace,ResearchRoute.Target target) throws Exception {
    RequestProjection once=oneExchange;
    oneExchange=null;
    return RequestProjection.dispatch(target==null?once:null,
        projection->sendAttempt(request,revision,wire,image,progress,usage,trace,target,projection));
  }

  private byte[] sendAttempt(JSONObject request,String revision,ChatWire wire,Images.Attachment image,
      java.util.function.Consumer<String> progress,java.util.function.Consumer<JSONObject> usage,
      SessionLog.RoomAttempt trace,ResearchRoute.Target target,RequestProjection projection) throws Exception {
    received=retained=responseStatus=0;
    if (!revision.equals(modelRevision())) throw new ModelFailure("changed");
    JSONObject cfg=target==null?config():target.resolve(ConnectionFolder.routingBook(this,revision));
    String url=cfg.getString("url");
    String model=target==null?modelId(cfg):target.model();
    if (!url.startsWith("https://")) throw new ModelFailure("configuration");
    request=new JSONObject(request.toString());
    // Only modify the transport copy. Never include an ephemeral projection in replay or retries.
    if(projection!=null)projection.accept(request.optJSONArray("input"));
    ChatWire.identity(request,new URL(url).getHost(),model);
    if (usesResponses(url)) {
      request.put("model",model).put("store",false).put("stream",true);
      attach(request,image,true);
      byte[] raw=PlanTransport.sendOnceRepaired(request,outgoing->{
        if(cancelled || !revision.equals(modelRevision()))throw new ModelFailure("changed");
        return exchange(url,cfg,outgoing,false,null,progress,false,trace,projection);
      });
      byte[] stream=ChatWire.events(raw);
      String text=ChatWire.validate(stream);
      pendingPost=false;
      if(trace!=null)trace.output(text);
      usage.accept(PromptCache.usage(new JSONObject(new String(raw,"UTF-8"))));
      return stream;
    }
    JSONObject body=wire.encode(request,model);
    if("api.deepseek.com".equalsIgnoreCase(new URL(url).getHost()))ChatWire.deepSeekThinking(body);
    attach(body,image,false);
    JSONObject response=ModelAdapter.response(exchange(url,cfg,body,false,wire.names,progress,false,trace,projection),false);
    byte[] encoded=wire.decode(response);
    pendingPost=false;
    if(trace!=null){
      JSONObject message=response.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
      if(!message.isNull("content"))trace.output(message.optString("content"));
    }
    usage.accept(PromptCache.usage(response));
    return encoded;
  }

  // A turn may span several tool calls. Share only the TLS factory, never a request,
  // response, header, cancellation handle or native conversation.
  private static final class TurnTls {
    private String endpoint, certificate;
    private SSLSocketFactory sockets;
    private java.util.concurrent.atomic.AtomicReference<X509Certificate> leaf;

    synchronized SSLSocketFactory factory(URL url,String pin) throws Exception {
      String origin=url.getProtocol()+"://"+url.getAuthority();
      X509Certificate current=leaf==null?null:leaf.get();
      if(origin.equals(endpoint) && pin.equals(certificate) && current!=null){
        current.checkValidity();
        return sockets;
      }
      // The trust manager captures only this factory's validated certificate.
      java.util.concurrent.atomic.AtomicReference<X509Certificate> accepted=new java.util.concurrent.atomic.AtomicReference<>();
      SSLContext tls = SSLContext.getInstance("TLS");
      tls.init(
          null,
          new TrustManager[] {
            new X509TrustManager() {
              public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
              }

              public void checkClientTrusted(X509Certificate[] a, String b)
                  throws java.security.cert.CertificateException {
                throw new java.security.cert.CertificateException();
              }

              public void checkServerTrusted(X509Certificate[] a, String b)
                  throws java.security.cert.CertificateException {
                if (a.length == 0 || !matches(a[0], pin))
                  throw new java.security.cert.CertificateException();
                accepted.set(a[0]);
              }
            }
          },
          null);
      sockets=tls.getSocketFactory();
      endpoint=origin;
      certificate=pin;
      leaf=accepted;
      return sockets;
    }
  }

  private void configureTransport(HttpsURLConnection h,JSONObject cfg,JSONObject obj,boolean gemini) throws Exception {
      String pin = cfg.getString("pin");
      if (!pin.isEmpty()) {
        TurnTls cache=turnTls;
        h.setSSLSocketFactory((cache==null?new TurnTls():cache).factory(h.getURL(),pin));
      }
      h.setConnectTimeout(15000);
      h.setReadTimeout(60000);
      h.setInstanceFollowRedirects(false);
      h.setUseCaches(false);
      h.setRequestMethod(obj == null ? "GET" : "POST");
      h.setDoOutput(obj != null);
      if (obj != null) h.setRequestProperty("Content-Type", "application/json");
      h.setRequestProperty(
          gemini ? "x-goog-api-key" : "Authorization",
          (gemini ? "" : "Bearer ") + cfg.getString("token"));
  }

  // Resolve the origin, certificate and key together, never from a worker argument.
  byte[] createImage(String prompt,String model) throws Exception {
    String expected=modelRevision();
    JSONObject cfg=ConnectionFolder.imageProvider(this);
    if(cfg==null)throw new ModelFailure("unsupported");
    URL url=ImageGeneration.endpoint(cfg);
    JSONObject body=ImageGeneration.request(url,prompt,model);
    if(!expected.equals(defaultRevision()) || !expected.equals(modelRevision()))throw new ModelFailure("changed");
    HttpsURLConnection h=(HttpsURLConnection)url.openConnection();
    connection=h;
    try {
      configureTransport(h,cfg,body,false);
      return ImageGeneration.send(h,body,()->cancelled);
    } finally {connection=null;h.disconnect();}
  }

  private byte[] exchange(String url, JSONObject cfg, JSONObject obj, boolean gemini)
      throws Exception {
    return exchange(url,cfg,obj,gemini,null,null);
  }

  private byte[] exchange(String url, JSONObject cfg, JSONObject obj, boolean gemini, java.util.Set<String> names, java.util.function.Consumer<String> progress)
      throws Exception {
    return exchange(url,cfg,obj,gemini,names,progress,false);
  }

  private byte[] exchange(String url, JSONObject cfg, JSONObject obj, boolean gemini, java.util.Set<String> names, java.util.function.Consumer<String> progress, boolean effortProbe)
      throws Exception {
    return exchange(url,cfg,obj,gemini,names,progress,effortProbe,null,null);
  }

  private byte[] exchange(String url, JSONObject cfg, JSONObject obj, boolean gemini, java.util.Set<String> names,
      java.util.function.Consumer<String> progress, boolean effortProbe,SessionLog.RoomAttempt trace,RequestProjection projection) throws Exception {
    ConnectionFolder.verify(this,cfg);
    HttpsURLConnection h = connections.open(new URL(url));
    connection = h;
    try {
      if (cancelled) throw new InterruptedIOException();
      boolean plan=cfg.optBoolean("chatgpt");
      if(plan) {
        if(gemini)throw new ModelFailure("auth");
        if(obj!=null)PlanTransport.prepare(obj);
        cfg=new PlanSessions(this).credentials(cfg,url,obj!=null,foreground.getAsBoolean());
        if(cancelled)throw new InterruptedIOException();
      }
      configureTransport(h,cfg,obj,gemini);
      if(effortProbe){
        h.setConnectTimeout(2500);
        h.setReadTimeout(3500);
        if(cancelled)throw new InterruptedIOException();
      }
      // A reasoning request can wait minutes before its first event. Metadata probes remain short.
      if (obj != null) h.setReadTimeout(300000);
      if (obj != null) {
        byte[] payload=obj.toString().getBytes("UTF-8");
        int size=payload.length;
        // A buffered POST can be replayed by the HTTP stack below our retry policy.
        if (modelWrite != null) h.setFixedLengthStreamingMode(size);
        try (OutputStream out = h.getOutputStream()) {
          if (cancelled) throw new InterruptedIOException();
          if (projection!=null) projection.checkBeforeWrite();
          if (modelWrite != null) modelWrite.beforeWrite();
          if (cancelled) throw new InterruptedIOException();
          if (projection!=null) projection.checkBeforeWrite();
          if (modelWrite != null) pendingPost=true;
          out.write(payload);
        }
        if(trace!=null)try{
          JSONArray items=obj.optJSONArray("messages"),tools=obj.optJSONArray("tools");
          if(items==null)items=obj.optJSONArray("input");
          trace.sent(size,items==null?0:items.length(),tools==null?0:tools.length(),
              tools==null?0:tools.toString().getBytes("UTF-8").length);
        }catch(Exception ignored){ /* Diagnostics cannot retry a completed write. */ }
      }
      int status = h.getResponseCode();
      if (ModelFailure.rejectedBeforeGeneration(status)) pendingPost=false;
      if (status != 200) {
        if(plan && obj==null)throw catalogError(h,status);
        if (obj == null) throw ModelFailure.service(status,"",h.getHeaderField("Retry-After"));
        String reason = "";
        if (plan || status == 400 || status == 422 || status == 429) {
          try (InputStream error = h.getErrorStream()) {
            byte[] sample = new byte[8192];
            int n = 0;
            while (error != null && n < sample.length) {
              int count = error.read(sample, n, sample.length - n);
              if (count <= 0) break;
              n += count;
            }
            reason = new String(sample, 0, n, "UTF-8");
          } catch (IOException ignored) {
          }
        }
        if(plan){
          ModelFailure error=ModelFailure.planService(status,reason,h.getHeaderField("Retry-After"));
          if(status==400 && "service".equals(error.code))error.orphanSearch=PlanTransport.orphan(obj,reason);
          error.requestDiagnostic=PlanTransport.diagnostic(obj,reason);
          throw error;
        }
        ModelFailure error=ModelFailure.service(status,reason,h.getHeaderField("Retry-After"));
        if(status==400 && usesResponses(url) && "service".equals(error.code))
          error.orphanSearch=PlanTransport.orphan(obj,reason);
        throw error;
      }
      responseStatus=status;
      if(plan && obj==null)return new JSONObject().put("data",PlanCatalog.read(h.getInputStream())).toString().getBytes("UTF-8");
      boolean sse=obj!=null && String.valueOf(h.getContentType()).toLowerCase(java.util.Locale.ROOT)
          .startsWith("text/event-stream");
      BufferedInputStream raw=new BufferedInputStream(h.getInputStream());
      if(!sse && obj!=null){
        // Some compatible proxies omit the media type on a valid SSE body.
        raw.mark(1024);
        int first;
        int skip=0; do { first=raw.read(); } while(first>=0 && first<=32 && ++skip<512);
        raw.reset();
        sse=first==':' || first=='d' || first=='e';
      }
      String planRetry = plan && sse ? h.getHeaderField("Retry-After") : null;
      ModelAdapter.Transfer in=new ModelAdapter.Transfer(raw,sse);
      reading=in;
      try (in) {
        if(sse) {
          if(!gemini && usesResponses(url))return ChatWire.receive(in,progress,plan).toString().getBytes("UTF-8");
          return ModelAdapter.stream(in,gemini,names,progress).toString().getBytes("UTF-8");
        }
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = in.read(chunk)) != -1) {
          if (obj==null && buf.size() + count > 512000) {
            throw new IOException("Response too large");
          }
          buf.write(chunk, 0, count);
        }
        byte[] bytes = buf.toByteArray();
        // Some plan relays return a small JSON rejection even when streaming was requested.
        if (plan && bytes.length <= 65536) {
          String body = new String(bytes, "UTF-8");
          try {
            JSONObject response = new JSONObject(body);
            if ("failed".equals(response.optString("status")) && response.has("error")) {
              ModelFailure failure = ModelFailure.planService(status,body,h.getHeaderField("Retry-After"));
              if ("plan_limit".equals(failure.code)) throw failure;
            }
          } catch (org.json.JSONException ignored) { /* The normal response decoder reports malformed data. */ }
        }
        return bytes;
      } catch (ModelFailure failure) {
        throw failure.planStreamFailure(planRetry);
      } finally { received=in.bytes; retained=in.chars; reading=null; }
    } finally {
      connection = null;
      h.disconnect();
    }
  }

  PromptCache promptCache() throws Exception {
    JSONObject cfg = config();
    return new PromptCache(cfg.getString("url"), modelId(cfg));
  }

  static final class Reply {
    final JSONObject action, usage;

    final boolean finalPlan;

    Reply(JSONObject action, JSONObject usage) {
      this(action, usage, false);
    }

    Reply(JSONObject action, JSONObject usage, boolean finalPlan) {
      this.finalPlan = finalPlan;
      this.action = action;
      this.usage = usage;
    }
  }

  void probe(JSONObject cfg, String model, PromptCache profile) throws Exception {
    JSONObject body=completion(cfg,model,"Reply with OK.",profile,null,true);
    if (ModelAdapter.content(profile.family,body).trim().isEmpty())
      throw new JSONException("Invalid model probe");
  }

  // Ordinary module calls return provider text, independent of the agent protocol.
  String requestText(String revision, String prompt, Images.Attachment image) throws Exception {
    JSONObject cfg = config();
    if (!revision.equals(modelRevision())) throw new IOException("Changed connection");
    String model = modelId(cfg);
    PromptCache cache = new PromptCache(cfg.getString("url"), model);
    JSONObject result = completion(cfg, model, prompt, cache, image, false);
    return ModelAdapter.content(cache.family, result).replace(cfg.getString("token"), "[redacted]");
  }

  private JSONObject completion(
      JSONObject cfg,
      String model,
      Object prompt,
      PromptCache cache,
      Images.Attachment image,
      boolean probe)
      throws Exception {
    String url = cfg.getString("url");
    // Only legacy Gemini records lack a URL. Never forward those keys to another provider.
    boolean gemini = url.isEmpty();
    if (!gemini && usesResponses(url)) {

      JSONObject req=new JSONObject().put("model",model).put("input",prompt).put("stream",true).put("store",false);
      if(image!=null) {
        req.put("input",new JSONArray().put(new JSONObject().put("role","user").put("content",prompt)));
        attach(req,image,true);
      }
      String value=ChatWire.validate(ChatWire.events(exchange(url,cfg,req,false)));
      return new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("finish_reason","stop")
          .put("message",new JSONObject().put("content",value))));
    }
    JSONObject body = new JSONObject();
    if (gemini) {
      if (model.isEmpty()) model = "gemini-flash-latest";
      if (!model.matches("[a-zA-Z0-9._-]+")) throw new IOException("Invalid model name");
      url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
    } else body.put("model", model);
    cache.encode(body, prompt);
    if (!probe && gemini) body.remove("generationConfig");
    if (probe) {
      if (gemini) body.getJSONObject("generationConfig").put("maxOutputTokens", 256);
      else body.put(cache.family.equals("openai") ? "max_completion_tokens" : "max_tokens", 256);
    }
    if (image != null) image.attach(body, cache.family);
    return ModelAdapter.response(exchange(url, cfg, body, gemini), gemini);
  }
}
