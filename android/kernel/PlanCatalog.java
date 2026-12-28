package app.vivy.android;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.SSLException;
import org.json.*;

/** Project only picker fields from SIWC. Catalogs may include large instructions per model. */
final class PlanCatalog {
  static int status(Throwable e) { return e instanceof ModelFailure f ? f.http : 0; }
  static String failure(Throwable e) {
    if(e instanceof ModelFailure f){
      if(f.http==403 && f.code.equals("auth"))return "permission";
      return f.code;
    }
    if(e instanceof SSLException)return "tls";
    if(e instanceof SocketTimeoutException)return "timeout";
    if(e instanceof JSONException || e instanceof android.util.MalformedJsonException)return "format";
    return e instanceof IOException ? "network" : "unavailable";
  }

  static JSONArray read(InputStream stream) throws Exception {
    InputStream limited=new FilterInputStream(stream) {
      private int remaining=16*1024*1024;
      @Override public int read(byte[] buf,int start,int count)throws IOException{
        int n=super.read(buf,start,Math.min(count,remaining+1));
        if(n>0 && (remaining-=n)<0)throw new ModelFailure("too_large");
        return n;
      }
      @Override public int read()throws IOException{
        int b=super.read();
        if(b>=0 && --remaining<0)throw new ModelFailure("too_large");
        return b;
      }
    };
    try(JsonReader r=new JsonReader(new InputStreamReader(limited,StandardCharsets.UTF_8))){
      JSONArray rows=null;
      r.beginObject();
      while(r.hasNext()){
        if(!"models".equals(r.nextName())){r.skipValue();continue;}
        if(rows!=null)throw new ModelFailure("format");
        rows=new JSONArray();
        r.beginArray();
        while(r.hasNext()){
          if(r.peek()!=JsonToken.BEGIN_OBJECT){r.skipValue();continue;}
          JSONObject row=new JSONObject();
          r.beginObject();
          while(r.hasNext()){
            String k=r.nextName();
            if((k.equals("slug")||k.equals("visibility")||k.equals("display_name")) && r.peek()==JsonToken.STRING){
              String value=r.nextString();
              if(value.length()<=256)row.put(k,value);
            }else if((k.equals("supported_reasoning_levels")||k.equals("supported_reasoning_efforts")) && r.peek()==JsonToken.BEGIN_ARRAY){
              JSONArray levels=new JSONArray();
              r.beginArray();
              while(r.hasNext()){
                String value="";
                if(r.peek()==JsonToken.STRING)value=r.nextString();
                else if(r.peek()==JsonToken.BEGIN_OBJECT){
                  r.beginObject();
                  while(r.hasNext()){
                    if("effort".equals(r.nextName())&&r.peek()==JsonToken.STRING)value=r.nextString();
                    else r.skipValue();
                  }
                  r.endObject();
                }else r.skipValue();
                if(!value.isEmpty()&&value.length()<=48&&levels.length()<32)levels.put(value);
              }
              r.endArray();row.put(k,levels);
            }else r.skipValue();
          }
          r.endObject();
          if(rows.length()>=4096)throw new ModelFailure("too_large");
          rows.put(row);
        }
        r.endArray();
      }
      r.endObject();
      if(rows==null || r.peek()!=JsonToken.END_DOCUMENT)throw new ModelFailure("format");
      JSONArray result=PlanTransport.visible(new JSONObject().put("models",rows));
      if(result.length()==0 && rows.length()>0){
        for(int i=0;i<rows.length();i++)if("list".equals(rows.getJSONObject(i).optString("visibility")))throw new ModelFailure("format");
      }
      return result;
    }catch(IllegalStateException|android.util.MalformedJsonException e){throw new ModelFailure("format");}
  }
}
