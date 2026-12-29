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
    String type="application/json; charset=UTF-8";
    Provider binary(byte[] bytes,String mime){
      input=new ByteArrayInputStream(bytes);type=mime;return this;
    }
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
    public String getHeaderField(String name){return name.equalsIgnoreCase("Content-Type")?type:"3";}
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
      return ImageGeneration.send(this,ImageGeneration.request(getURL(),PROMPT,"fixture"),()->cancelled);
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
    String ark="https://ark.cn-beijing.volces.com/api/v3/images/generations";
    JSONObject official=ImageGeneration.request(new URL(ark),PROMPT,"custom");
    require(official.getString("response_format").equals("b64_json") && official.length()==4);checks++;
    for(String u:List.of(BASE+"images/generations",ark.replace(".com/",".com.example.invalid/"),
        ark.replace(".com/",".com:8443/"),ark.replace("v3","v4"),ark+"?x",ark.replace("https:","http:"))){
      require(ImageGeneration.request(new URL(u),PROMPT,"doubao-seedream").length()==3);checks++;
    }
    // Offline 6x4 solids generated with Pillow. Java ImageIO supplies the JPEG.
    ByteArrayOutputStream jpeg=new ByteArrayOutputStream();
    require(javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(6,4,1),"jpg",jpeg));
    byte[] webp=Base64.getDecoder().decode("UklGRiwAAABXRUJQVlA4ICAAAABwAQCdASoGAAQAAUAmJZACdAIHgADSJl/7j9o/3fg4AA==");
    for(byte[] bytes:List.of(Base64.getDecoder().decode(PNG),jpeg.toByteArray(),webp)){
      ImageGeneration.Format expected=bytes==webp?ImageGeneration.Format.WEBP:
          bytes.length==jpeg.size()?ImageGeneration.Format.JPEG:ImageGeneration.Format.PNG;
      require(ImageGeneration.identify(bytes)==expected);
      require(ImageGeneration.generated("f9ab00a1-4f08-443c-b773-3412ee82d129."+expected.extension));
      Provider binary=new Provider(200,"").binary(bytes,expected.mime);
      require(Arrays.equals(binary.send(),bytes) && !binary.getInstanceFollowRedirects());
      String encoded=Base64.getEncoder().encodeToString(bytes);
      require(Arrays.equals(new Provider(200,image(encoded)).send(),bytes));checks++;
      String wrong=expected.mime.equals("image/jpeg")?"image/png":"image/jpeg";
      uncertain(new Provider(200,"").binary(bytes,wrong),"mime_mismatch",200);
      JSONObject error=new JSONObject(image(encoded));
      error.getJSONArray("data").getJSONObject(0).put("error",new JSONObject().put("code","fixture"));
      uncertain(new Provider(200,error.toString()),"item_error",200);
      JSONObject mismatch=new JSONObject(image(encoded));
      mismatch.getJSONArray("data").getJSONObject(0).put("output_format",wrong.substring(6));
      uncertain(new Provider(200,mismatch.toString()),"format_mismatch",200);
      if(expected==ImageGeneration.Format.JPEG) {
        byte[] twice=Arrays.copyOf(bytes,bytes.length*2);
        System.arraycopy(bytes,0,twice,bytes.length,bytes.length);
        uncertain(new Provider(200,"").binary(twice,expected.mime),"invalid_image",200);
      }
      JSONObject badMime=new JSONObject(image(encoded));
      badMime.getJSONArray("data").getJSONObject(0).put("mime_type",wrong);
      uncertain(new Provider(200,badMime.toString()),"mime_mismatch",200);
      uncertain(new Provider(200,"").binary(Arrays.copyOf(bytes,bytes.length-1),expected.mime),"invalid_image",200);
    }
    require(!ImageGeneration.generated("f9ab00a1-4f08-443c-b773-3412ee82d129.mp4"));
    uncertain(new Provider(200,image("UklGRrgAAABXRUJQVlA4WAoAAAACAAAABQAAAwAAQU5JTQYAAAAAAAAAAABBTk1GOgAAAAAAAAAAAAUAAAMAACwBAAJWUDggIgAAADABAJ0BKgYABAABQCYlkAADcAD9xvhz///AfiD+LZfAAABBTk1GSgAAAAAAAAAAAAUAAAMAACwBAABWUDggMgAAADQBAJ0BKgYABAAAACYloAADcAD+8ut///mwP/bz/wR6Af//0uD//pcH//S4P/SkAAAA")),"animated",200);
    uncertain(new Provider(200,image("iVBORw0KGgoAAAANSUhEUgAAAAYAAAAECAIAAAAiZtkUAAAACGFjVEwAAAACAAAAAPONk3AAAAAaZmNUTAAAAAAAAAAGAAAABAAAAAAAAAAAASwD6AAAaRiWIAAAABRJREFUeJxjTJjewYAKmND4RAsBAHAKAYfVnWj+AAAAGmZjVEwAAAABAAAABgAAAAQAAAAAAAAAAAEsA+gAAPJrfPQAAAAWZmRBVAAAAAJ4nGP8z4AOmDBEiBQCAEwxAQd/vufyAAAAAElFTkSuQmCC")),"animated",200);
    byte[] movie=new byte[64];System.arraycopy("ftypisom".getBytes(StandardCharsets.US_ASCII),0,movie,4,8);
    uncertain(new Provider(200,"").binary(movie,"image/png"),"invalid_image",200);
    uncertain(new Provider(200,"").binary(movie,"video/mp4"),"unsupported_type",200);
    uncertain(new Provider(200,"").binary(webp,"application/octet-stream"),"unsupported_type",200);
    uncertain(new Provider(200,"").binary(webp,null),"response",200);
    byte[] corrupt=Base64.getDecoder().decode(PNG);
    corrupt[42]^=1;
    uncertain(new Provider(200,"").binary(corrupt,"image/png"),"invalid_image",200);
    Provider tooBig=new Provider(200,"").binary(webp,"image/webp");
    tooBig.length=ImageGeneration.MAX_IMAGE+1;
    uncertain(tooBig,"too_large",200);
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
    uncertain(new Provider(200,"{data:[{url:'https://example.invalid/image'}]}"),"url_unsupported",200);
    for(String bad:List.of(image(""),image(123)))
      uncertain(new Provider(200,bad),"missing_image",200);
    for(String bad:List.of("AAA=",PNG.substring(0,72)))uncertain(new Provider(200,image(bad)),"invalid_image",200);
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
