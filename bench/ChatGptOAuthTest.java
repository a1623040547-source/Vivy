package app.vivy.android;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.util.*;
import org.json.*;
import static app.vivy.android.ChatGptGrant.*;
import static java.nio.charset.StandardCharsets.*;

/** Real loopback sockets and JCA verification. Synthetic issuer replies only. */
public class ChatGptOAuthTest {
  static final String ID="oaiapp_fixture", HOST="urn:uuid:"+UUID.randomUUID();
  static final String SCOPE="openid offline_access "+PLAN;
  static void expect(boolean ok){if(!ok)throw new AssertionError();}
  interface Action {void perform() throws Exception;}
  static void fails(String reason,Action action) throws Exception {
    try{action.perform();throw new AssertionError(reason);}
    catch(Failure failure){expect(reason.equals(failure.getMessage()));}
  }
  static String encode(byte[] bytes){return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
  static String encode(JSONObject obj){return encode(obj.toString().getBytes(UTF_8));}
  static Code browser(ServerSocket s,Attempt a,String host,String path) throws Exception {
    try(Socket client=new Socket(s.getInetAddress(),s.getLocalPort());Socket server=s.accept()){
      client.setSoTimeout(1000);
      server.setSoTimeout(1000);
      client.getOutputStream().write(("GET "+path+" HTTP/1.1\r\nHost: "+host+"\r\n\r\n").getBytes(US_ASCII));
      Code code=ChatGptOAuth.handle(server,a);
      String status=new BufferedReader(new InputStreamReader(client.getInputStream(),US_ASCII)).readLine();
      expect(status.startsWith(code==null?"HTTP/1.1 400":"HTTP/1.1 200"));
      return code;
    }
  }
  static final class Issuer implements Transport {
    KeyPair key;
    JSONObject meta=new JSONObject(), jwks=new JSONObject(), claims=new JSONObject(), header=new JSONObject();
    String endpoint, form;
    JSONObject reply;
    Issuer(Attempt a) throws Exception {
      KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");
      gen.initialize(2048);
      key=gen.generateKeyPair();
      RSAPublicKey pub=(RSAPublicKey)key.getPublic();
      byte[] n=pub.getModulus().toByteArray();
      jwks.put("keys",new JSONArray().put(new JSONObject().put("kid","fixture").put("kty","RSA")
          .put("n",encode(Arrays.copyOfRange(n,1,n.length))).put("e",encode(pub.getPublicExponent().toByteArray()))));
      meta.put("issuer",ISSUER).put("jwks_uri",JWKS).put("revocation_endpoint",REVOKE);
      header.put("kid","fixture").put("alg","RS256");
      long now=System.currentTimeMillis()/1000;
      claims.put("iss",ISSUER).put("sub","user").put("aud",ID).put("nonce",a.nonce)
          .put("iat",now-60).put("exp",now+600).put("email","user@example.invalid").put("email_verified",true);
      issue();
    }
    void issue() throws Exception {
      String head=encode(header)+"."+encode(claims);
      Signature sig=Signature.getInstance("SHA256withRSA");
      sig.initSign(key.getPrivate());
      sig.update(head.getBytes(US_ASCII));
      reply=new JSONObject().put("scope",SCOPE).put("token_type","Bearer").put("expires_in",3600)
          .put("id_token",head+"."+encode(sig.sign())).put("access_token","access").put("refresh_token","rotate");
    }
    public JSONObject request(String url,String body) throws Exception {
      if(url.equals(DISCOVERY)||url.equals(JWKS)){
        expect(body==null);
        return url.equals(DISCOVERY)?meta:jwks;
      }
      expect(url.equals(TOKEN)||url.equals(REVOKE));
      endpoint=url;
      form=body;
      return url.equals(REVOKE)?new JSONObject():reply;
    }
  }
  public static void main(String[] args) throws Exception {
    Attempt a;
    Code code;
    try(ServerSocket s=ChatGptOAuth.listen()){
      int port=s.getLocalPort();
      expect(s.getInetAddress().isLoopbackAddress());
      String host="127.0.0.1:"+port;
      a=new Attempt(port,HOST,null);
      String auth=a.authorization(false);
      String challenge=encode(MessageDigest.getInstance("SHA-256").digest(a.verifier.getBytes(US_ASCII)));
      expect(auth.startsWith(AUTHORIZE+"?client_id="+FIRST) && auth.contains("agent_name_hint=Vivy")
          && !auth.contains(a.verifier) && auth.contains("code_challenge_method=S256&code_challenge="+challenge)
          && auth.contains(form("redirect_uri","http://"+host+CALLBACK)) && auth.contains(form("scope",SCOPES)));
      String path=CALLBACK+"?state="+a.state, ok=path+"&client_id="+ID+"&code=sample%2Bx";
      expect(browser(s,a,"localhost:"+port,ok)==null);
      expect(browser(s,a,host,"/wrong"+ok)==null);
      expect(browser(s,a,host,ok+"&state=x")==null);
      expect(browser(s,a,host,ok.replace(a.state,"other"))==null);
      fails("callback",()->browser(s,a,host,path+"&code=incomplete"));
      fails("callback",()->browser(s,a,host,ok+"&iss=other"));
      fails("access_denied",()->browser(s,a,host,path+"&error=access_denied"));
      code=browser(s,a,host,ok);
      expect(code.value.equals("sample+x") && code.id.equals(ID));
      Attempt retry=new Attempt(port,a,code);
      expect(retry.client.equals(ID) && !retry.verifier.equals(a.verifier) && !retry.nonce.equals(a.nonce)
          && retry.callback(ok)==null && !retry.authorization(false).contains("agent_name_hint"));
    }
    Issuer mock=new Issuer(a);
    ChatGptGrant grant=new ChatGptGrant(mock);
    JSONObject account=grant.exchange(a,code);
    expect(mock.endpoint.equals(TOKEN) && mock.form.equals(form("grant_type","authorization_code","client_id",ID,
        "code",code.value,"redirect_uri",a.redirect,"code_verifier",a.verifier,"resource",RESOURCE)));
    expect(ChatGptOAuth.canUsePlan(account) && account.getString("subject").equals("user")
        && account.getString("email").equals("user@example.invalid") && account.getString("ext_agent_host_id").equals(HOST)
        && account.getLong("expires_at")-account.getLong("saved_at")==3600000);
    Attempt again=new Attempt(32123,HOST,account);
    expect(!again.authorization(false).contains("agent_name_hint") && again.authorization(true).contains("prompt=consent"));
    fails("callback",()->again.callback(CALLBACK+"?state="+again.state+"&code=x&client_id=other"));
    mock.claims.put("nonce",again.nonce).put("sub","other");
    mock.issue();
    fails("account_mismatch",()->grant.exchange(again,code));
    mock.claims.put("sub","user").put("nonce",a.nonce).put("email_verified",false);
    mock.issue();
    mock.reply.put("scope","openid");
    JSONObject basic=grant.exchange(a,code);
    expect(!ChatGptOAuth.canUsePlan(basic) && basic.getString("email").isEmpty() && basic.getString("refresh_token").isEmpty());
    for(String key:new String[]{"nonce","iss","aud","azp","sub","at_hash","exp","iat","nbf"}){
      Object saved=mock.claims.opt(key);
      mock.claims.put(key,key.equals("sub")?"":key.equals("exp")?1:key.equals("iat")||key.equals("nbf")?4102444800L:"other");
      mock.issue();
      fails("identity",()->grant.exchange(a,code));
      mock.claims.put(key,saved);
    }
    mock.claims.put("aud",new JSONArray().put(ID).put("other"));
    mock.issue();
    fails("identity",()->grant.exchange(a,code));
    mock.claims.put("aud",ID);
    mock.issue();
    String jwt=mock.reply.getString("id_token");
    int pos=jwt.lastIndexOf('.')+1;
    mock.reply.put("id_token",jwt.substring(0,pos)+(jwt.charAt(pos)=='A'?"B":"A")+jwt.substring(pos+1));
    fails("identity",()->grant.exchange(a,code));
    mock.issue();
    mock.reply.remove("id_token");
    mock.reply.remove("scope");
    mock.reply.put("refresh_token","rotated");
    JSONObject renewed=grant.refresh(account);
    expect(ChatGptOAuth.canUsePlan(renewed) && renewed.getString("refresh_token").equals("rotated")
        && account.getString("refresh_token").equals("rotate") && mock.form.equals(form("grant_type","refresh_token",
        "client_id",ID,"refresh_token","rotate","resource",RESOURCE)));
    // A slow catalog may leave the editor open past token expiry. Retry the same
    // registration and retain its replacement for subsequent save or sign-out.
    long now=System.currentTimeMillis();
    JSONObject draft=new JSONObject(account.toString()).put("expires_at",now+60001);
    java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger();
    ChatGptGrant editor=new ChatGptGrant((url,body)->{
      expect(url.equals(TOKEN) && body.contains("refresh_token=rotate&"));
      calls.incrementAndGet();
      return new JSONObject(mock.reply.toString()).put("access_token","fresh");
    });
    expect(editor.draftToken(draft,now).equals("access") && calls.get()==0);
    draft.put("expires_at",now+60000);
    ChatGptGrant offline=new ChatGptGrant((url,body)->{throw new Failure("unavailable");});
    fails("unavailable",()->offline.draftToken(draft,now));
    expect(draft.getString("refresh_token").equals("rotate"));
    java.util.concurrent.FutureTask<String> race=new java.util.concurrent.FutureTask<>(()->editor.draftToken(draft,now));
    new Thread(race).start();
    expect(editor.draftToken(draft,now).equals("fresh") && race.get().equals("fresh"));
    expect(calls.get()==1 && draft.getString("refresh_token").equals("rotated"));
    fails("reauth_required",()->editor.draftToken(basic,now));
    JSONObject expired=new JSONObject(account.toString()).put("expires_at",0);
    expired.remove("refresh_token");
    fails("reauth_required",()->editor.draftToken(expired,now));
    expect(calls.get()==1);
    expect(ChatGptOAuth.measurement("callback",100,124).equals("callback elapsedMs=24"));
    expect(ChatGptOAuth.measurement("secret@example.invalid/access",100,90).equals("unknown elapsedMs=0"));
    mock.reply.remove("refresh_token");
    fails("invalid_response",()->grant.refresh(account));
    fails("reauth_required",()->grant.refresh(basic));
    grant.revoke(renewed);
    expect(mock.endpoint.equals(REVOKE) && mock.form.equals(form("token","rotated","token_type_hint","refresh_token","client_id",ID)));
    mock.meta.put("revocation_endpoint","https://other.invalid/");
    fails("invalid_response",()->grant.revoke(renewed));
    expect(reason(rejection("refresh_token_reused")).equals("reauth_required"));
    expect(reason(rejection("invalid_client")).equals("invalid_client"));
    expect(reason(new IOException("opaque")).equals("network"));
    System.out.println("ChatGPT synthetic loopback, PKCE, OIDC, scope, rotation, draft reuse, timing redaction and revocation checks passed");
  }
}
