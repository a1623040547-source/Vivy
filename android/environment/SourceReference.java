package app.vivy.android;

import java.io.IOException;
import java.util.*;
import org.json.*;

/** A scoped, read-only view over a saved source map. Never interpret keys as OS paths. */
final class SourceReference {
  static JSONObject read(JSONObject request, JSONObject files, String revision) throws Exception {
    String file=request.getString("file"), pin=request.getString("revision");
    int start=request.optInt("offset",0);
    JSONObject out=new JSONObject().put("path",request.getString("path")).put("revision",revision);
    if(start<0 || (!(file.isEmpty() && start==0 && pin.isEmpty()) && !revision.equals(pin)))
      throw new IOException("Refresh reference");
    if(file.isEmpty()){
      List<String> names=new ArrayList<>();
      files.keys().forEachRemaining(names::add);
      Collections.sort(names);
      if(start>names.size())throw new IOException("Invalid offset");
      int end=Math.min(start+80,names.size());
      out.put("files",new JSONArray(names.subList(start,end))).put("count",names.size());
      if(end<names.size())out.put("next",end);
    }else{
      if(!files.has(file))throw new IOException("Missing source");
      String text=files.getString(file);
      if(start>text.length() || start<text.length() && Character.isLowSurrogate(text.charAt(start)))
        throw new IOException("Invalid offset");
      int end=Math.min(start+8000,text.length());
      if(end<text.length() && Character.isLowSurrogate(text.charAt(end)))end--;
      out.put("file",file).put("length",text.length()).put("content",text.substring(start,end));
      if(end<text.length())out.put("next",end);
    }
    return out;
  }
}
