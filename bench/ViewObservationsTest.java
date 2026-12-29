package app.vivy.android;

import java.util.*;
import org.json.*;

public final class ViewObservationsTest {
  public static void main(String[] args) throws Exception {
    JSONArray input=new JSONArray();
    String data="data:image/png;base64,AQ==";
    JSONObject call=new JSONObject().put("type","function_call").put("name","view_image")
        .put("arguments",new JSONObject().put("path","relative.png").toString()).put("call_id","a");
    JSONObject result=new JSONObject().put("type","function_call_output").put("call_id","a")
        .put("output",new JSONArray().put(new JSONObject().put("type","input_image").put("image_url",data)));
    ViewObservations observed=new ViewObservations();
    List<String> images=new ArrayList<>();
    ViewObservations.Sink sink=(path,url)->images.add(path+":"+url);
    input.put(call).put(result).put(new JSONObject().put("role","user").put("content",data));
    observed.collect(input,sink);
    input.put(new JSONObject(call.toString()).put("name","other")).put(result);
    observed.collect(input,sink);
    input.put(call).put(new JSONObject(result.toString()).put("call_id","b"));
    observed.collect(input,sink);
    if(!images.isEmpty())throw new AssertionError();
    input.put(result);
    String original=input.toString();
    observed.collect(input,sink);
    observed.collect(input,sink);
    if(!input.toString().equals(original) || !images.equals(List.of("relative.png:"+data)))throw new AssertionError();
    System.out.println("PASS view_image: user boundary, tool and call binding, duplicate suppression, history unchanged");
  }
}
