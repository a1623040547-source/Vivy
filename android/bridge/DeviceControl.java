package app.vivy.android;

import java.util.*;
import org.json.*;

/** Per-grant, typed projection of the local control protocol. Never forward an agent-supplied envelope. */
final class DeviceControl {
  private final Set<String> packages, buttons, fields;
  private String revision="", observedPackage="";
  private JSONArray nodes=new JSONArray();

  static boolean supports(String name) {
    return switch (name) {
      case "device.session", "device.observe", "device.act", "device.lookup" -> true;
      default -> false;
    };
  }

  private static Set<String> labels(JSONObject source,String key,int limit) throws JSONException {
    JSONArray values=source.getJSONArray(key);
    Set<String> result=new LinkedHashSet<>();
    if(values.length()>256) throw new IllegalArgumentException();
    for(int i=0;i<values.length();i++) {
      if(!(values.get(i) instanceof String s) || s.isBlank() || s.length()>limit)
        throw new IllegalArgumentException();
      result.add(s);
    }
    return result;
  }

  DeviceControl(JSONObject grant) throws JSONException {
    if(!"active".equals(grant.optString("state")) || grant.optLong("remainingSeconds")<=0)
      throw new IllegalArgumentException();
    packages=labels(grant,"packages",256);
    buttons=labels(grant,"buttons",64);
    fields=labels(grant,"fields",64);
    if(packages.isEmpty()) throw new IllegalArgumentException();
  }

  JSONObject request(String name,JSONObject args) throws JSONException {
    if("device.session".equals(name) && args.length()==1) return new JSONObject().put("op","session");
    String id=args.getString("requestId");
    if(!id.matches("[a-zA-Z0-9_-]{8,48}")) throw new IllegalArgumentException();
    JSONObject q=new JSONObject().put("id",id);
    if("device.lookup".equals(name) && args.length()==2) return q.put("op","status");
    String pkg=args.getString("pkg");
    if(!packages.contains(pkg)) throw new IllegalArgumentException();
    q.put("pkg",pkg);
    if("device.observe".equals(name) && args.length()==3) {
      revision="";
      return q.put("op","observe");
    }
    if(!"device.act".equals(name)) throw new IllegalArgumentException();
    String op=args.getString("gesture");
    if("launch".equals(op) && args.length()==4) {
      revision="";
      return q.put("op",op);
    }
    if(!pkg.equals(observedPackage) || revision.isEmpty() || !revision.equals(args.getString("revision"))
        || !(args.get("node") instanceof Integer node) || args.length()!=("input".equals(op)?7:6))
      throw new IllegalArgumentException();
    JSONObject item=nodes.getJSONObject(node);
    String label=item.getString("label").trim().toLowerCase(Locale.ROOT);
    boolean permitted=switch(op) {
      case "input" -> item.getBoolean("input") && fields.contains(label);
      case "click" -> item.getBoolean("click") && !item.getBoolean("input") && buttons.contains(label);
      case "forward","backward" -> item.getBoolean("scroll");
      default -> false;
    };
    if(!permitted) throw new IllegalArgumentException();
    if("input".equals(op)) {
      if(!(args.get("value") instanceof String text) || !text.matches("[\\p{L} ._-]{1,60}"))
        throw new IllegalArgumentException();
      q.put("value",text);
    }
    q.put("revision",revision);
    revision="";
    return q.put("op",op).put("node",node);
  }

  JSONObject receipt(JSONObject request,JSONObject response) throws JSONException {
    String op=request.getString("op");
    if("session".equals(op)) {
      DeviceControl now=new DeviceControl(response);
      if(!packages.equals(now.packages) || !buttons.equals(now.buttons) || !fields.equals(now.fields))
        throw new IllegalArgumentException();
      return new JSONObject().put("state","active").put("packages",new JSONArray(packages))
          .put("buttons",new JSONArray(buttons)).put("fields",new JSONArray(fields))
          .put("remainingSeconds",response.getLong("remainingSeconds"));
    }
    String id=request.getString("id"), state=response.getString("state");
    if(!id.equals(response.optString("id")) || !state.matches("[a-z_]{1,32}"))
      throw new IllegalArgumentException();
    JSONObject data=new JSONObject().put("state",state).put("requestId",id);
    if("observe".equals(op) && "observed".equals(state)) {
      String next=response.getString("revision");
      JSONArray rows=response.getJSONArray("nodes"), safe=new JSONArray();
      if(!next.matches("[a-zA-Z0-9_-]{1,64}") || rows.length()>80) throw new IllegalArgumentException();
      for(int i=0;i<rows.length();i++) {
        JSONObject row=rows.getJSONObject(i);
        String label=row.getString("label"), bounds=row.getString("bounds");
        if(row.getInt("node")!=i || label.length()>64 || bounds.length()>64) throw new IllegalArgumentException();
        safe.put(new JSONObject().put("node",i).put("label",label).put("bounds",bounds)
            .put("scroll",row.getBoolean("scroll")).put("click",row.getBoolean("click"))
            .put("input",row.getBoolean("input")));
      }
      observedPackage=request.getString("pkg");
      revision=next;
      nodes=safe;
      data.put("revision",revision).put("nodes",safe);
    }
    return data;
  }
}
