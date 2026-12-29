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

  static final class Unconfirmed extends IOException {
    final int http;
    Unconfirmed(String reason,int status){super(reason);http=status;}
  }

  private static void check(BooleanSupplier stopped) throws InterruptedIOException {
    if(stopped.getAsBoolean() || Thread.currentThread().isInterrupted())throw new InterruptedIOException();
  }

  static byte[] send(HttpsURLConnection connection,JSONObject body,BooleanSupplier stopped) throws Exception {
    byte[] payload=body.toString().getBytes(StandardCharsets.UTF_8);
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
        if(connection.getContentLengthLong()>LIMIT)throw new Unconfirmed("too_large",status);
        byte[] buf=new byte[16384];
        while(true){
          check(stopped);
          int n=in.read(buf);
          if(n<0)break;
          if(raw.size()+n>LIMIT)throw new Unconfirmed("too_large",status);
          raw.write(buf,0,n);
        }
        check(stopped);
        JSONObject result=new JSONObject(raw.toString("UTF-8"));
        if(!result.isNull("error"))throw new Unconfirmed("response",status);
        JSONArray data=result.getJSONArray("data");
        if(data.length()!=1)throw new Unconfirmed("response",status);
        Object encoded=data.getJSONObject(0).opt("b64_json");
        if(!(encoded instanceof String value) || value.isEmpty())throw new Unconfirmed("missing_image",status);
        byte[] png=Base64.getDecoder().decode(value.replace("\r","").replace("\n",""));
        check(stopped);
        // Catch partial downloads even if a lenient bitmap decoder would show some rows.
        ByteBuffer bytes=ByteBuffer.wrap(png);
        if(png.length<45 || bytes.getLong(0)!=0x89504e470d0a1a0aL ||
            bytes.getLong(png.length-8)!=0x49454e44ae426082L)
          throw new Unconfirmed("invalid_png",status);
        return png;
      }
    }catch(ModelFailure | Unconfirmed known){throw known;}
    catch(SocketTimeoutException timeout){check(stopped);throw new Unconfirmed("timeout",status);}
    catch(IOException transport){check(stopped);throw new Unconfirmed(transport instanceof javax.net.ssl.SSLException?"tls":"io",status);}
    catch(JSONException | IllegalArgumentException invalid){throw new Unconfirmed("response",status);}
  }
}
