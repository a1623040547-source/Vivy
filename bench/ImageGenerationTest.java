package app.vivy.android;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

// JVM only. No account, DNS, physical device or billable provider.
public final class ImageGenerationTest {
  private static final String BASE="https://images.example.invalid:8443/api/v1/";
  private static final String PNG="iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";
  private static final String PROMPT="画一张 \"小树\"";
  private static int checks;

  private static void require(boolean ok){if(!ok)throw new AssertionError();}

  private static String image(Object value)throws Exception{
    return new JSONObject().put("data",new JSONArray().put(new JSONObject().put("b64_json",value))).toString();
  }

  private static final class Provider extends HttpsURLConnection {
    int posts;
    boolean cancelled;
    String fault="";
    long length=-1;
    final ByteArrayOutputStream payload=new ByteArrayOutputStream();
    InputStream input;
    Provider(int status,String response)throws Exception{
      super(new URL(BASE+"images/generations"));
      responseCode=status;
      input=new ByteArrayInputStream(response.getBytes(StandardCharsets.UTF_8));
    }
    public void connect(){throw new AssertionError();}
    public void disconnect(){}
    public boolean usingProxy(){return false;}
    public String getCipherSuite(){return null;}
    public Certificate[] getLocalCertificates(){return null;}
    public Certificate[] getServerCertificates(){return null;}
    public long getContentLengthLong(){return length;}
    public String getHeaderField(String name){return "3";}
    public OutputStream getOutputStream()throws IOException{
      require(++posts==1);
      if(fault.equals("write"))throw new IOException("fixture-secret");
      return payload;
    }
    public int getResponseCode()throws IOException{
      require(payload.size()==fixedContentLength && getReadTimeout()==180000);
      if(fault.equals("timeout"))throw new SocketTimeoutException("fixture-secret");
      return responseCode;
    }
    public InputStream getInputStream()throws IOException{
      require(responseCode==200);
      if(fault.equals("read"))throw new IOException("fixture-secret");
      if(fault.equals("cancel"))cancelled=true;
      return input;
    }
    byte[] send()throws Exception{
      return ImageGeneration.send(this,ImageGeneration.request(PROMPT,"fixture"),()->cancelled);
    }
  }

  private static void uncertain(Provider p,String reason,int http)throws Exception{
    try{p.send();throw new AssertionError();}
    catch(ImageGeneration.Unconfirmed e){
      require(reason.equals(e.getMessage()) && e.http==http && p.posts==1 && e.getCause()==null);
      checks++;
    }
  }

  public static void main(String[] args)throws Exception{
    for(String path:List.of("responses/","chat/completions")){
      URL url=ImageGeneration.endpoint(new JSONObject().put("url",BASE+path));
      require(url.toString().equals(BASE+"images/generations"));checks++;
    }
    for(String url:List.of("http://example.invalid/responses","https://user@example.invalid/responses",
        BASE+"responses?x=/responses",BASE+"responses#fragment",BASE+"responses")){
      try{ImageGeneration.endpoint(new JSONObject().put("url",url).put("chatgpt",url.equals(BASE+"responses")));throw new AssertionError();}
      catch(ModelFailure expected){checks++;}
    }
    Provider good=new Provider(200,image(PNG.substring(0,20)+"\r\n"+PNG.substring(20)));
    require(Arrays.equals(good.send(),Base64.getDecoder().decode(PNG)) && good.posts==1);
    JSONObject body=new JSONObject(good.payload.toString("UTF-8"));
    require(body.length()==3 && body.getInt("n")==1 && body.getString("prompt").equals(PROMPT)
        && body.getString("model").equals("fixture"));checks++;
    for(int status:new int[]{400,401,403,429}){
      Provider p=new Provider(status,"fixture-secret");
      try{p.send();throw new AssertionError();}
      catch(ModelFailure e){require(e.http==status && p.posts==1 && !e.getMessage().contains("fixture-secret"));checks++;}
    }
    for(int status:new int[]{202,307,408,502,503})
      uncertain(new Provider(status,"fixture-secret"),status==202?"pending":"http",status);
    for(String bad:List.of("fixture-secret","{data:[]}","{data:[{},{}]}",image("!"+PNG),
        new JSONObject(image(PNG)).put("error","fixture-secret").toString()))
      uncertain(new Provider(200,bad),"response",200);
    for(String bad:List.of(image(""),image(123),"{data:[{url:'https://example.invalid/image'}]}"))
      uncertain(new Provider(200,bad),"missing_image",200);
    for(String bad:List.of("AAA=",PNG.substring(0,72)))uncertain(new Provider(200,image(bad)),"invalid_png",200);
    Provider large=new Provider(200,"");
    large.length=16777217;
    uncertain(large,"too_large",200);
    Provider stream=new Provider(200,"");
    stream.input=new InputStream(){
      public int read(){throw new AssertionError();}
      public int read(byte[] b,int off,int n){return n;}
    };
    uncertain(stream,"too_large",200);
    for(String fault:List.of("timeout","write","read")){
      Provider p=new Provider(200,"");
      p.fault=fault;
      uncertain(p,fault.equals("timeout")?"timeout":"io",fault.equals("read")?200:0);
    }
    for(boolean before:new boolean[]{true,false}){
      Provider p=new Provider(200,image(PNG));
      p.cancelled=before;p.fault="cancel";
      try{p.send();throw new AssertionError();}
      catch(InterruptedIOException e){require(p.posts==(before?0:1));checks++;}
    }
    System.out.println("Image generation protocol passed: "+checks+" cases");
  }
}
