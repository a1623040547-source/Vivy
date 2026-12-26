package app.vivy.android;

import java.util.*;
import org.json.*;

// Native processes work in the checked-out app. Documents and restricted
// sessions use the existing Android/Worker grants through the same Core thread.
final class NativeTools {
  final boolean checkout;
  final JSONArray definitions=new JSONArray();
  private final Map<String,String> extensions=new LinkedHashMap<>();
  private final Set<String> names=new HashSet<>();

  NativeTools(boolean full,boolean external,boolean inspect,JSONArray extensions) throws JSONException {
    checkout=full && !external && !inspect;
    if(external) {
      add("project_list","List the selected project and revision.","{}");
      add("project_read","Read project text. Continue at next offset.","{path:string,offset:integer}");
      add("project_search","Search project text.","{query:string}");
      if(!inspect)add("project_edit","Edit the selected project. Supply changes with op patch(path,find,replace), write(path,body) or remove(path).","{changes:array}");
      return;
    }
    if(!checkout) {
      add("list","List draft files.","{}");
      add("read","Read draft text, optionally by line range.","{path:string,start:integer,end:integer}");
      add("search","Find literal lines in the draft.","{pattern:string}");
      if(inspect)return;
      add("patch","Replace unique literal in draft.","{path:string,find:string,replace:string}");
      add("write","Create or replace a draft file after reading.","{path:string,value:string}");
      add("android_shell","Ask to run in isolated Android shell. Optional stdin_path supplies a draft file.","{cmd:string,stdin_path:string}");
    }
    String expected=" Supply changed preview settings in expected, or {sourceOnly:true} for source edits without preview changes.";
    add("install_update","Build and update this phone when requested. Android confirms installation."+expected,"{expected:object}");
    add("export_apk","Export an APK via Android Save without installation."+expected,"{expected:object}");
    if(extensions!=null)for(int i=0;i<extensions.length();i++) {
      JSONObject row=extensions.getJSONObject(i);
      String op=row.getString("name");
      if(!op.matches("[a-z][a-zA-Z0-9_.]{0,63}"))throw new JSONException("Invalid tool name");
      String name=op.replace('.','-');
      add(name,row.getString("help")+" Pass named inputs in args.","{args:object}");
      this.extensions.put(name,op);
    }
  }

  private void add(String name,String description,String fields) throws JSONException {
    if(!names.add(name))throw new JSONException("Duplicate tool");
    JSONObject properties=new JSONObject(fields);
    JSONArray required=new JSONArray();
    for(Iterator<String> it=properties.keys();it.hasNext();) {
      String key=it.next(), type=properties.getString(key);
      JSONObject spec=new JSONObject().put("type",type);
      if(type.equals("array"))spec.put("items",new JSONObject().put("type","object"));
      properties.put(key,spec);
      if(!key.matches("start|end|offset|stdin_path"))required.put(key);
    }
    definitions.put(new JSONObject().put("name",name).put("type","function").put("description",description)
        .put("inputSchema",new JSONObject().put("type","object").put("properties",properties)
            .put("required",required).put("additionalProperties",false)));
  }

  JSONObject action(String tool,JSONObject args) throws Exception {
    if(!names.contains(tool))throw new ModelFailure("unsupported_tool");
    for(int i=0;i<definitions.length();i++){
      JSONObject row=definitions.getJSONObject(i);
      if(!row.getString("name").equals(tool))continue;
      JSONObject keys=row.getJSONObject("inputSchema").getJSONObject("properties");
      for(Iterator<String> it=args.keys();it.hasNext();)if(!keys.has(it.next()))throw new JSONException("Unknown argument");
    }
    if(extensions.containsKey(tool)) {
      JSONObject call=args.getJSONObject("args");
      call.put("op",extensions.get(tool));
      return new JSONObject().put("op","batch").put("actions",new JSONArray().put(call));
    }
    if(tool.startsWith("project_"))return args.put("op","project").put("action",tool.substring(8));
    return args.put("op",tool);
  }

  void scope(JSONObject request) throws JSONException {
    if(checkout)return;
    JSONArray offered=request.getJSONArray("tools"), scoped=new JSONArray();
    for(int i=0;i<offered.length();i++){
      JSONObject tool=offered.getJSONObject(i);
      if("function".equals(tool.optString("type")) && names.contains(tool.optString("name")))scoped.put(tool);
    }
    request.put("tools",scoped);
  }

  // A provider can emit unadvertised commands. Only forward parsed, allowed
  // output items to Core on scoped threads, never unchecked incremental calls.
  byte[] checked(byte[] stream) throws Exception {
    if(checkout)return stream;
    JSONArray output=new JSONArray();
    for(String line:new String(stream,"UTF-8").split("\n")) {
      if(!line.startsWith("data:"))continue;
      JSONObject event=new JSONObject(line.substring(5).trim());
      if("response.output_item.done".equals(event.optString("type")))output.put(event.getJSONObject("item"));
      if(!"response.completed".equals(event.optString("type")))continue;
      JSONObject response=event.getJSONObject("response");
      if(output.length()==0)output=response.getJSONArray("output");
      for(int i=0;i<output.length();i++) {
        JSONObject item=output.getJSONObject(i);
        String type=item.getString("type");
        if(type.matches("message|reasoning"))continue;
        if(!"function_call".equals(type) || !item.isNull("namespace") || !names.contains(item.getString("name")))
          throw new ModelFailure("unsupported_tool");
      }
      return ChatWire.events(response.put("output",output).toString().getBytes("UTF-8"));
    }
    throw new ModelFailure("incomplete_stream");
  }
}
