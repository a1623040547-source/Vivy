package app.vivy.android;

import org.json.*;

final class DeviceControlTest {
  interface Try {void run() throws Exception;}
  static void reject(Try body)throws Exception {
    try { body.run(); throw new AssertionError("Unexpected control"); }
    catch (IllegalArgumentException | JSONException expected) {}
  }
  static void check(boolean yes){ if(!yes)throw new AssertionError(); }
  public static void main(String[] args)throws Exception {
    var grant=new JSONObject("{state:'active',packages:['dev.sample.amber'],buttons:['show color'],fields:['color'],remainingSeconds:12}");
    var c=new DeviceControl(grant);
    var args0=new JSONObject("{id:'sample',pkg:'dev.sample.amber',requestId:'sample_01'}");
    var q=c.request("device.observe",args0);
    var response=new JSONObject("{id:'sample_01',state:'observed',revision:'frame_1',nodes:["
        +"{node:0,label:'Color',input:true,click:true,scroll:false,bounds:'0 1 2 3',forbidden:true},"
        +"{node:1,label:'Show color',input:false,click:true,scroll:false,bounds:'4 5 6 7'},"
        +"{node:2,label:'Other',input:false,click:true,scroll:false,bounds:'8 9 10 11'}]}");
    reject(()->c.receipt(q,new JSONObject(response.toString()).put("id","wrong_id")));
    check(!c.receipt(q,response).toString().contains("forbidden"));
    var a=args0.put("gesture","click").put("revision","frame_1").put("requestId","sample_02").put("node",0);
    reject(()->c.request("device.act",a));
    reject(()->c.request("device.act",a.put("node",2)));
    reject(()->c.request("device.act",a.put("node",1).put("pkg","dev.sample.jade")));
    reject(()->c.request("device.act",a.put("pkg","dev.sample.amber").put("extra","ignored")));
    a.remove("extra");
    reject(()->c.request("device.act",a.put("gesture","unknown")));
    reject(()->c.request("device.act",a.put("gesture","input").put("node",0).put("value","x\ny")));
    check(c.request("device.act",a.put("value","Maple")).getString("value").equals("Maple"));
    reject(()->c.request("device.act",a));
    reject(()->c.request("device.act",a.put("requestId","sample_03")));
    reject(()->c.receipt(new JSONObject("{op:'session'}"),grant.put("packages",new JSONArray().put("dev.sample.jade"))));
    System.out.println("Device scope, receipt identity, input, response projection and stale control checks passed");
  }
}
