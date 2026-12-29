package app.vivy.android;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.function.BooleanSupplier;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** One potentially billable POST. Never fetch returned URLs or replay an uncertain write. */
final class ImageGeneration {
  private ImageGeneration() {}
  private static final int LIMIT=16*1024*1024;

  static final int MAX_IMAGE=12*1024*1024;
  enum Format {
    PNG("png","png"), JPEG("jpeg","jpg"), WEBP("webp","webp");
    final String format,extension,mime;
    Format(String name,String ext){ format=name; extension=ext; mime="image/"+name; }
    static Format named(String name) {
      for(Format f:values())if(f.format.equals(name))return f;
      throw new IllegalArgumentException();
    }
  }

  static boolean generated(String name) {
    return name.matches("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}[.](png|jpg|webp)");
  }

  private static void valid(boolean ok) throws Unconfirmed {
    if(!ok)throw new Unconfirmed("invalid_image",200);
  }

  // Check container boundaries before Android's strict sampled decoder. Reject animation
  // chunks even on Android versions which display only the first frame.
  static Format identify(byte[] image) throws Unconfirmed {
    int n=image.length;
    if(n>MAX_IMAGE)throw new Unconfirmed("too_large",200);
    valid(n>=24);
    ByteBuffer b=ByteBuffer.wrap(image);
    if(b.getLong(0)==0x89504e470d0a1a0aL){
      valid(b.getInt(8)==13 && b.getInt(12)==0x49484452);
      boolean pixels=false;
      java.util.zip.CRC32 crc=new java.util.zip.CRC32();
      for(int i=8;i<=n-12;){
        int len=b.getInt(i), tag=b.getInt(i+4);
        valid(len>=0 && len<=n-i-12);
        crc.reset(); crc.update(image,i+4,len+4);
        valid((int)crc.getValue()==b.getInt(i+8+len));
        if(tag==0x6163544c || tag==0x6663544c || tag==0x66644154)throw new Unconfirmed("animated",200);
        if(tag==0x49444154 && len>0)pixels=true;
        i+=len+12;
        if(tag==0x49454e44){valid(pixels && len==0 && i==n);return Format.PNG;}
      }
    }else if(b.getInt(0)==0x52494646 && b.getInt(8)==0x57454250){
      valid(Integer.reverseBytes(b.getInt(4))==n-8);
      boolean pixels=false;
      int i=12;
      while(i<=n-8){
        int tag=b.getInt(i), len=Integer.reverseBytes(b.getInt(i+4));
        valid(len>=0 && len<=n-i-8);
        if(tag==0x56503858)valid(len==10 && i==12);
        if(tag==0x414e494d || tag==0x414e4d46 || tag==0x56503858 && (image[i+8]&2)!=0)
          throw new Unconfirmed("animated",200);
        if(tag==0x56503820 || tag==0x5650384c){
          valid(!pixels && len>=5);
          pixels=true;
        }
        i+=8+len+(len&1);
      }
      valid(i==n && pixels);
      return Format.WEBP;
    }else if(b.getShort(0)==(short)0xffd8 && b.getShort(n-2)==(short)0xffd9){
      boolean frame=false;
      for(int i=2;i<n-4;){
        valid(image[i++]==(byte)0xff);
        while(i<n-4 && image[i]==(byte)0xff)i++;
        int tag=image[i++]&255, len=b.getShort(i)&65535;
        valid(len>=2 && len<=n-i-2);
        if(tag>=0xc0 && tag<=0xc2 && len>=11)frame=true;
        if(tag==0xda){
          valid(frame && len>=8 && i+len<n-2);
          // Walk entropy-coded data, respecting escapes and restart markers. A progressive
          // file can have another table or scan, but no second image after its first EOI.
          i+=len;
          while(i<n-1){
            if((image[i++]&255)!=255)continue;
            while(i<n-1 && (image[i]&255)==255)i++;
            int marker=image[i]&255;
            if(marker==0 || marker>=0xd0 && marker<=0xd7){i++;continue;}
            if(marker==0xd9){valid(i==n-1);return Format.JPEG;}
            valid(marker!=0xd8);
            i--;
            break;
          }
          continue;
        }
        i+=len;
      }
    }
    throw new Unconfirmed("invalid_image",200);
  }

  private static String mime(String header){
    return header==null?"":header.split(";",2)[0].trim().toLowerCase(java.util.Locale.ROOT);
  }

  private static byte[] verified(byte[] bytes,String declared)throws Unconfirmed {
    Format actual=identify(bytes);
    if(!declared.isEmpty() && !actual.mime.equals(declared))throw new Unconfirmed("mime_mismatch",200);
    return bytes;
  }

  static URL endpoint(JSONObject config) throws Exception {
    if(config.optBoolean("chatgpt"))throw new ModelFailure("unsupported");
    URL endpoint=new URL(config.getString("url"));
    if("api.deepseek.com".equalsIgnoreCase(endpoint.getHost().replaceFirst("[.]$","")))
      throw new ModelFailure("unsupported");
    if(!"https".equals(endpoint.getProtocol()) || endpoint.getHost().isEmpty() ||
        endpoint.getUserInfo()!=null || endpoint.getQuery()!=null || endpoint.getRef()!=null ||
        !endpoint.getPath().matches(".*/(chat/completions|responses)/?"))
      throw new ModelFailure("unavailable");
    return new URL(endpoint.toExternalForm().replaceFirst("/(chat/completions|responses)/?$","/images/generations"));
  }

  static JSONObject request(String prompt,String model) throws JSONException {
    return new JSONObject().put("model",model).put("prompt",prompt).put("n",1);
  }

  static JSONObject request(URL endpoint,String prompt,String model) throws JSONException {
    JSONObject body=request(prompt,model);
    if("https".equals(endpoint.getProtocol()) && "ark.cn-beijing.volces.com".equalsIgnoreCase(endpoint.getHost())
        && (endpoint.getPort()==-1 || endpoint.getPort()==443) && endpoint.getUserInfo()==null
        && endpoint.getQuery()==null && endpoint.getRef()==null && "/api/v3/images/generations".equals(endpoint.getPath()))
      body.put("response_format","b64_json");
    return body;
  }

  static final class Unconfirmed extends IOException {
    final int http;
    Unconfirmed(String reason,int status){super(reason);http=status;}
  }

  private static void check(BooleanSupplier stopped) throws InterruptedIOException {
    if(stopped.getAsBoolean() || Thread.currentThread().isInterrupted())throw new InterruptedIOException();
  }

  static byte[] send(HttpsURLConnection connection,JSONObject body,BooleanSupplier stopped) throws Exception {
    byte[] payload=body.toString().getBytes(StandardCharsets.UTF_8);
    connection.setInstanceFollowRedirects(false);
    connection.setReadTimeout(180000);
    connection.setFixedLengthStreamingMode(payload.length);
    check(stopped);
    int status=0;
    try {
      try(OutputStream out=connection.getOutputStream()){check(stopped);out.write(payload);}
      check(stopped);
      status=connection.getResponseCode();
      if(status!=200){
        if(status>=400 && status<500 && status!=408)
          throw ModelFailure.service(status,"",connection.getHeaderField("Retry-After"));
        throw new Unconfirmed(status==202?"pending":"http",status);
      }
      try(InputStream in=connection.getInputStream(); ByteArrayOutputStream raw=new ByteArrayOutputStream()){
        String type=mime(connection.getHeaderField("Content-Type"));
        boolean binary=type.equals("image/png") || type.equals("image/jpeg") || type.equals("image/webp");
        if(!binary && !type.isEmpty() && !type.equals("application/json") && !type.endsWith("+json")
            && !type.equals("text/plain"))throw new Unconfirmed("unsupported_type",status);
        int limit=binary?MAX_IMAGE:LIMIT;
        if(connection.getContentLengthLong()>limit)throw new Unconfirmed("too_large",status);
        byte[] buf=new byte[16384];
        while(true){
          check(stopped);
          int n=in.read(buf);
          if(n<0)break;
          if(raw.size()+n>limit)throw new Unconfirmed("too_large",status);
          raw.write(buf,0,n);
        }
        check(stopped);
        if(binary)return verified(raw.toByteArray(),type);
        JSONObject result=new JSONObject(raw.toString("UTF-8"));
        if(!result.isNull("error"))throw new Unconfirmed("response",status);
        JSONArray data=result.getJSONArray("data");
        if(data.length()!=1)throw new Unconfirmed("response",status);
        JSONObject item=data.getJSONObject(0);
        if(!item.isNull("error"))throw new Unconfirmed("item_error",status);
        Object encoded=item.opt("b64_json");
        if(!(encoded instanceof String value) || value.isEmpty())
          throw new Unconfirmed(!item.isNull("url")?"url_unsupported":"missing_image",status);
        if(value.startsWith("https://") || value.startsWith("http://"))throw new Unconfirmed("url_unsupported",status);
        byte[] image=Base64.getDecoder().decode(value.replace("\r","").replace("\n",""));
        check(stopped);
        String declared=mime(item.optString("mime_type",""));
        String alternate=mime(item.optString("mime",""));
        if(!declared.isEmpty() && !alternate.isEmpty() && !declared.equals(alternate))
          throw new Unconfirmed("mime_mismatch",status);
        verified(image,declared.isEmpty()?alternate:declared);
        for(JSONObject row:new JSONObject[]{result,item}) {
          String output=mime(row.optString("output_format",""));
          if("jpg".equals(output))output="jpeg";
          if(!output.isEmpty() && !identify(image).format.equals(output))
            throw new Unconfirmed("format_mismatch",status);
        }
        return image;
      }
    }catch(ModelFailure | Unconfirmed known){throw known;}
    catch(SocketTimeoutException timeout){check(stopped);throw new Unconfirmed("timeout",status);}
    catch(IOException transport){check(stopped);throw new Unconfirmed(transport instanceof javax.net.ssl.SSLException?"tls":"io",status);}
    catch(JSONException | IllegalArgumentException invalid){throw new Unconfirmed("response",status);}
  }
}
