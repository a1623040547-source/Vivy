package app.vivy.android;

import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.security.*;
import java.security.spec.RSAPublicKeySpec;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static java.nio.charset.StandardCharsets.*;

/** Public-client, direct plan usage grant. Token endpoint and issuer are never supplied by a profile. */
final class ChatGptGrant {
  static final String ISSUER="https://auth.openai.com", RESOURCE="https://api.openai.com/v1";
  static final String AUTHORIZE=ISSUER+"/api/accounts/authorize", TOKEN=ISSUER+"/api/accounts/oauth/token";
  static final String DISCOVERY=ISSUER+"/.well-known/openid-configuration";
  static final String JWKS=ISSUER+"/.well-known/jwks.json", REVOKE=ISSUER+"/api/accounts/oauth/revoke";
  static final String FIRST="dynamic_agent_client", PLAN="chatgpt.tokens.use.direct";
  static final String SCOPES="openid profile email offline_access resource.invoke "+PLAN;
  static final String CALLBACK="/auth/callback";
  private static final Base64.Encoder B64=Base64.getUrlEncoder().withoutPadding();
  private static final SecureRandom RNG=new SecureRandom();

  static final class Failure extends IOException {
    Failure(String code) { super(code); }
  }
  static void check(boolean ok,String reason) throws Failure { if(!ok)throw new Failure(reason); }
  static String reason(Exception e){
    return e instanceof Failure?e.getMessage():e instanceof IOException?"network":"invalid_response";
  }
  private static String random(){
    byte[] value=new byte[32];
    RNG.nextBytes(value);
    return B64.encodeToString(value);
  }
  private static String text(JSONObject row,String key) {
    Object value=row==null?null:row.opt(key);
    return value instanceof String?(String)value:"";
  }
  private static boolean opaque(String s){
    return !s.isEmpty() && s.length()<=65536 && s.chars().allMatch(c->c>32 && c<127);
  }
  static boolean issued(String id){return !FIRST.equals(id) && id.matches("[a-zA-Z0-9._~-]{1,256}");}
  private static String encode(String value) throws IOException {return URLEncoder.encode(value,"UTF-8");}
  static String form(String... fields) throws IOException {
    StringJoiner body=new StringJoiner("&");
    for(int i=0;i<fields.length;i+=2)body.add(fields[i]+"="+encode(fields[i+1]));
    return body.toString();
  }
  private static boolean has(String scope,String key){return Arrays.asList(scope.split(" +")).contains(key);}
  static boolean canUsePlan(JSONObject r) {
    return has(text(r,"scope"),PLAN) && opaque(text(r,"access_token")) &&
        ISSUER.equals(text(r,"issuer")) && issued(text(r,"client_id")) && !text(r,"subject").isEmpty();
  }

  static final class Attempt {
    final String state=random(), nonce=random(), verifier=random();
    final String redirect, hostId, client, subject;
    Attempt(int port,String hostId,JSONObject old) throws Failure {
      redirect="http://127.0.0.1:"+port+CALLBACK;
      this.hostId=hostId;
      client=old==null?FIRST:text(old,"client_id");
      subject=text(old,"subject");
      check(old==null || (issued(client) && !subject.isEmpty() && ISSUER.equals(text(old,"issuer"))),
          "account_mismatch");
    }
    // After invalid_grant retry once, retaining only the pending registration and original identity binding.
    Attempt(int port,Attempt prior,Code code) throws Failure {
      redirect="http://127.0.0.1:"+port+CALLBACK;
      hostId=prior.hostId;
      client=code.id;
      subject=prior.subject;
      check(issued(client) && (FIRST.equals(prior.client)||prior.client.equals(client)),"callback");
    }
    String authorization(boolean consent) throws Exception {
      String challenge=B64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII)));
      return AUTHORIZE+"?"+form("client_id",client,"response_type","code","redirect_uri",redirect,
          "scope",SCOPES,"resource",RESOURCE,"ext_agent_host_id",hostId,"state",state,"nonce",nonce,
          "code_challenge_method","S256","code_challenge",challenge)
          +(FIRST.equals(client)?"&agent_name_hint=Vivy":consent?"&prompt=consent":"");
    }

    // Unrelated browser requests (favicon, probes or stale callbacks) never consume a live attempt.
    Code callback(String target) throws Failure {
      if(!target.startsWith(CALLBACK+"?") || target.contains("#"))return null;
      Map<String,String> params=new HashMap<>();
      try {
        for(String pair:target.substring(CALLBACK.length()+1).split("&",-1)){
          String[] field=pair.split("=",2);
          if(field.length!=2 || params.put(URLDecoder.decode(field[0],"UTF-8"),
              URLDecoder.decode(field[1],"UTF-8"))!=null)return null;
        }
      } catch(Exception malformed){return null;}
      if(!state.equals(params.get("state")))return null;
      check(!params.containsKey("iss") || ISSUER.equals(params.get("iss")),"callback");
      if(params.containsKey("error"))
        throw new Failure("access_denied".equals(params.get("error"))?"access_denied":"callback");
      String id=params.getOrDefault("client_id",client), code=params.getOrDefault("code","");
      check(issued(id) && (FIRST.equals(client)||client.equals(id)) && opaque(code),"callback");
      return new Code(id,code);
    }
  }
  static final class Code {
    final String id, value;
    Code(String id,String value){this.id=id;this.value=value;}
  }

  interface Transport { JSONObject request(String endpoint,String body) throws Exception; }
  interface Pending { void opened(HttpsURLConnection connection) throws IOException; }
  static JSONObject request(String endpoint,String body) throws Exception {
    return request(endpoint,body,c->{});
  }
  static JSONObject request(String endpoint,String body,Pending pending) throws Exception {
    check((body==null?DISCOVERY.equals(endpoint)||JWKS.equals(endpoint):TOKEN.equals(endpoint)||REVOKE.equals(endpoint)),
        "invalid_client");
    HttpsURLConnection c=(HttpsURLConnection)new URL(endpoint).openConnection();
    c.setInstanceFollowRedirects(false);
    c.setConnectTimeout(10000);
    c.setReadTimeout(15000);
    c.setUseCaches(false);
    c.setRequestProperty("Accept","application/json");
    try {
      pending.opened(c);
      if(body!=null){
        byte[] bytes=body.getBytes(UTF_8);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(bytes.length);
        c.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
        try(OutputStream out=c.getOutputStream()){out.write(bytes);}
      }
      int status=c.getResponseCode();
      if(status>=500 || status==429 || status==408)throw new Failure("unavailable");
      if(status==200 && REVOKE.equals(endpoint))return new JSONObject();
      check(status==200 || status==400 || status==401 || status==403,"invalid_response");
      ByteArrayOutputStream bytes=new ByteArrayOutputStream();
      try(InputStream in=status==200?c.getInputStream():c.getErrorStream()){
        check(in!=null,"invalid_response");
        byte[] buf=new byte[4096];
        for(int n;(n=in.read(buf))!=-1;){
          check(bytes.size()+n<=262144,"invalid_response");
          bytes.write(buf,0,n);
        }
      }
      JSONObject data=new JSONObject(bytes.toString("UTF-8"));
      if(status!=200) {
        String error=text(data,"error");
        if(error.isEmpty())error=text(data.optJSONObject("error"),"code");
        throw rejection(error);
      }
      return data;
    } finally { c.disconnect(); }
  }
  static Failure rejection(String code){
    if(code.matches("invalid_grant|invalid_refresh_token|token_expired|refresh_token_expired|refresh_token_invalidated|refresh_token_reused"))
      return new Failure("reauth_required");
    if(code.equals("invalid_client")||code.equals("access_denied"))return new Failure(code);
    return new Failure("invalid_response");
  }

  private final Transport http;
  ChatGptGrant(Transport http){this.http=http;}
  private JSONObject metadata() throws Exception {
    JSONObject d=http.request(DISCOVERY,null);
    check(ISSUER.equals(text(d,"issuer")),"identity");
    return d;
  }
  JSONObject exchange(Attempt a,Code code) throws Exception {
    check(issued(code.id) && (FIRST.equals(a.client)||a.client.equals(code.id)),"callback");
    JSONObject reply=http.request(TOKEN,form("grant_type","authorization_code","client_id",code.id,
        "code",code.value,"redirect_uri",a.redirect,"code_verifier",a.verifier,"resource",RESOURCE));
    return accept(reply,code.id,a.hostId,a.subject,a.nonce,null);
  }

  JSONObject refresh(JSONObject old) throws Exception {
    String id=text(old,"client_id"), refresh=text(old,"refresh_token");
    check(issued(id) && ISSUER.equals(text(old,"issuer")) && !text(old,"subject").isEmpty(),"invalid_client");
    check(opaque(refresh),"reauth_required");
    JSONObject reply=http.request(TOKEN,form("grant_type","refresh_token","client_id",id,
        "refresh_token",refresh,"resource",RESOURCE));
    return accept(reply,id,text(old,"ext_agent_host_id"),text(old,"subject"),null,old);
  }

  static boolean due(JSONObject record,long now) {
    return record.optLong("expires_at",0)<=now+60000;
  }

  // The editor owns this unsaved grant. A retry after a slow catalog must not consume
  // a second registration, nor can disposal revoke a token rotated by a racing refresh.
  String draftToken(JSONObject draft,long now) throws Exception {
    synchronized(draft) {
      check(canUsePlan(draft),"reauth_required");
      if(due(draft,now)) {
        JSONObject next=refresh(draft);
        for(String key:new String[]{"access_token","refresh_token","scope","id_token","saved_at",
            "expires_at","email","earliest_refresh_at"})draft.put(key,next.opt(key));
        check(canUsePlan(draft),"reauth_required");
      }
      return draft.getString("access_token");
    }
  }

  void revoke(JSONObject old) throws Exception {
    String id=text(old,"client_id"), refresh=text(old,"refresh_token");
    check(issued(id) && opaque(refresh) && ISSUER.equals(text(old,"issuer")),"invalid_client");
    check(REVOKE.equals(text(metadata(),"revocation_endpoint")),"invalid_response");
    http.request(REVOKE,form("token",refresh,"token_type_hint","refresh_token","client_id",id));
  }

  private JSONObject accept(JSONObject reply,String id,String hostId,String subject,String nonce,JSONObject old)
      throws Exception {
    long now=System.currentTimeMillis(), duration=reply.optLong("expires_in",0);
    String access=text(reply,"access_token"), refresh=text(reply,"refresh_token"), jwt=text(reply,"id_token");
    check(opaque(access) && duration>0 && duration<=86400 && "Bearer".equalsIgnoreCase(text(reply,"token_type")),
        "invalid_response");
    String scope=reply.has("scope")?text(reply,"scope"):text(old,"scope");
    check(!scope.trim().isEmpty() && scope.matches("[ -~]+"),"invalid_response");
    if(old!=null && has(scope,PLAN))check(has(text(old,"scope"),PLAN),"invalid_response");
    if(has(scope,"offline_access"))check(opaque(refresh),"invalid_response");
    else refresh="";
    JSONObject record=new JSONObject().put("issuer",ISSUER).put("client_id",id).put("ext_agent_host_id",hostId)
        .put("access_token",access).put("refresh_token",refresh).put("token_type","Bearer")
        .put("scope",scope).put("saved_at",now).put("expires_at",now+duration*1000);
    if(reply.opt("earliest_refresh_at") instanceof Number)
      record.put("earliest_refresh_at",reply.getLong("earliest_refresh_at"));
    if(old!=null && !reply.has("id_token")){
      return record.put("id_token",text(old,"id_token")).put("subject",subject).put("email",text(old,"email"));
    }
    check(opaque(jwt),"identity");
    check(JWKS.equals(text(metadata(),"jwks_uri")),"identity");
    JSONObject keys=http.request(JWKS,null);
    JSONObject claims;
    try {
      claims=verify(jwt,keys,id,nonce,access,System.currentTimeMillis()/1000);
    } catch(Exception invalid){throw new Failure("identity");}
    check(subject.isEmpty() || subject.equals(text(claims,"sub")),"account_mismatch");
    String email=Boolean.TRUE.equals(claims.opt("email_verified"))?text(claims,"email"):"";
    return record.put("id_token",jwt).put("subject",text(claims,"sub")).put("email",email);
  }

  private static byte[] decode(String part) throws Failure {
    check(part.matches("[a-zA-Z0-9_-]+"),"identity");
    return Base64.getUrlDecoder().decode(part);
  }
  private static JSONObject verify(String jwt,JSONObject keys,String id,String nonce,String access,long now)
      throws Exception {
    String[] parts=jwt.split("[.]",-1);
    check(parts.length==3,"identity");
    JSONObject header=new JSONObject(new String(decode(parts[0]),UTF_8));
    String kid=text(header,"kid");
    check("RS256".equals(text(header,"alg")) && !kid.isEmpty() && !header.has("crit") && !header.has("b64"),"identity");
    JSONArray set=keys.getJSONArray("keys");
    JSONObject key=null;
    for(int i=0;i<set.length();i++){
      JSONObject k=set.getJSONObject(i);
      if(!kid.equals(text(k,"kid")))continue;
      check(key==null && "RSA".equals(text(k,"kty")) && (!k.has("use") || "sig".equals(text(k,"use")))
          && (!k.has("alg") || "RS256".equals(text(k,"alg"))),"identity");
      key=k;
    }
    check(key!=null,"identity");
    RSAPublicKeySpec spec=new RSAPublicKeySpec(new BigInteger(1,decode(text(key,"n"))),new BigInteger(1,decode(text(key,"e"))));
    check(spec.getModulus().bitLength()>=2048 && spec.getModulus().bitLength()<=8192,"identity");
    Signature signature=Signature.getInstance("SHA256withRSA");
    signature.initVerify(KeyFactory.getInstance("RSA").generatePublic(spec));
    signature.update((parts[0]+"."+parts[1]).getBytes(US_ASCII));
    check(signature.verify(decode(parts[2])),"identity");
    JSONObject c=new JSONObject(new String(decode(parts[1]),UTF_8));
    boolean audience=id.equals(text(c,"aud"));
    JSONArray list=c.optJSONArray("aud");
    if(list!=null){
      for(int i=0;i<list.length();i++)if(id.equals(list.opt(i)))audience=true;
      if(list.length()>1)check(id.equals(text(c,"azp")),"identity");
    }
    check(audience && (!c.has("azp")||id.equals(text(c,"azp"))) && ISSUER.equals(text(c,"iss"))
        && !text(c,"sub").trim().isEmpty() && (!c.has("sid")||!text(c,"sid").trim().isEmpty())
        && (nonce==null || nonce.equals(text(c,"nonce"))),"identity");
    check(c.opt("iat") instanceof Number && c.opt("exp") instanceof Number && c.getLong("iat")>0
        && c.getLong("iat")<=now+5 && c.getLong("exp")>now-5 && c.getLong("exp")>c.getLong("iat")
        && (!c.has("nbf") || c.opt("nbf") instanceof Number && c.getLong("nbf")<=now+5),"identity");
    if(c.has("at_hash")){
      byte[] digest=MessageDigest.getInstance("SHA-256").digest(access.getBytes(US_ASCII));
      check(B64.encodeToString(Arrays.copyOf(digest,16)).equals(text(c,"at_hash")),"identity");
    }
    return c;
  }
}
