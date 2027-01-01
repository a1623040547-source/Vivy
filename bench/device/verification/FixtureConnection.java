package app.vivy.android;

import android.util.Log;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

// Isolated APK only. Never forwards a request, including one to an unknown host.
final class FixtureConnection extends HttpsURLConnection {
  private final ByteArrayOutputStream sent = new ByteArrayOutputStream();
  private byte[] response;
  FixtureConnection(URL url) throws IOException {
    super(url);
    if (!"fixture.invalid".equals(url.getHost())) throw new IOException("Fixture host only");
  }
  public String getCipherSuite(){return "synthetic";}
  public java.security.cert.Certificate[] getLocalCertificates(){return null;}
  public java.security.cert.Certificate[] getServerCertificates(){return null;}
  public void connect(){}
  public void disconnect(){}
  public boolean usingProxy(){return false;}
  public int getResponseCode(){return 200;}
  public OutputStream getOutputStream(){return sent;}
  public String getContentType(){return sent.size()==0?"application/json":"text/event-stream";}
  public InputStream getInputStream() throws IOException {
    try {
      if (response==null) response=(sent.size()==0 ? "{\"data\":[{\"id\":\"iris-test\"}]}" :
          reply(new JSONObject(sent.toString("UTF-8")))).getBytes(StandardCharsets.UTF_8);
      return new ByteArrayInputStream(response);
    } catch (JSONException error){throw new IOException("Invalid fixture envelope");}
  }
  private String reply(JSONObject request) throws JSONException {
    JSONArray rows=request.getJSONArray("messages");
    int start=rows.length()-1;
    while(start>=0 && !"user".equals(rows.getJSONObject(start).optString("role")))start--;
    String query=start<0?"":rows.getJSONObject(start).optString("content");
    boolean negative=query.contains("Negative");
    int count=0; String receipt="";
    for(int i=start+1;i<rows.length();i++){
      JSONObject row=rows.getJSONObject(i);
      if("tool".equals(row.optString("role"))){count++;receipt=row.optString("content");}
    }
    String catalog=request.optString("tools");
    Log.i("VerifyProbe","receipts="+count+" catalog="+catalog.contains("core_info")+" call="+catalog.contains("skill_call")
        +" resource="+receipt.contains("model_replay")+" entry="+receipt.contains("receiptProbe")
        +" asserted="+receipt.contains("assertionsPassed")+" failed="+receipt.contains("check_failed")+" negative="+negative);
    if(!query.contains("ReceiptTrial"))return answer("No verification request.");
    if(count==0)return call("core_info",new JSONObject().put("member","ui_preview"));
    if(count==1 && receipt.contains("model_replay"))
      return skill("resource",new JSONObject().put("name","model_replay"));
    if(count==2 && receipt.contains("receiptProbe")){
      JSONObject args=new JSONObject().put("function","app.vivy.android.receiptProbe")
        .put("files",new JSONArray().put("application/skills/vivy_core/skills/ui_preview/native/ReceiptProbe.kt"));
      if(negative)args.put("scenario","negative_receipt");else args.put("scenario","model_receipt");
      return skill("check",args);
    }
    if(count==3 && receipt.contains("check_failed"))return answer("Rejected the faulty service receipt.");
    if(count==3 && receipt.replace(" ","").contains("\"assertionsPassed\":true") &&
        receipt.replace(" ","").contains("\"effectVerified\":false"))return answer("Verified the simulated receipt. No live delivery.");
    return answer("Unverified stage "+count);
  }
  private String skill(String action,JSONObject args)throws JSONException{
    return call("skill_call",new JSONObject().put("namespace","ui_preview").put("action",action).put("args",args));
  }
  private String call(String name,JSONObject args)throws JSONException{
    JSONObject fn=new JSONObject().put("name",name).put("arguments",args.toString());
    JSONObject tool=new JSONObject().put("index",0).put("id","c"+UUID.randomUUID()).put("type","function").put("function",fn);
    return event(new JSONObject().put("tool_calls",new JSONArray().put(tool)),"tool_calls");
  }
  private String answer(String text)throws JSONException{return event(new JSONObject().put("content",text),"stop");}
  private String event(JSONObject delta,String reason)throws JSONException{
    JSONObject choice=new JSONObject().put("index",0).put("delta",delta).put("finish_reason",reason);
    return "data: "+new JSONObject().put("choices",new JSONArray().put(choice))+"\n\ndata: [DONE]\n\n";
  }
}
