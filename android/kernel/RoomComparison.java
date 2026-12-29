package app.vivy.android;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.json.*;

/** Freeze a checked source in a stable field order. Store no tool inputs or additional fields. */
final class RoomComparison {
  static JSONObject freeze(JSONObject source) throws JSONException {
    if(source.length()!=5)throw new IllegalArgumentException();
    JSONObject copy=fields(source,"id","revision","prompt");
    for(String side:new String[]{"a","b"}){
      JSONObject option=source.getJSONObject(side);
      if(option.length()!=4)throw new IllegalArgumentException();
      copy.put(side,fields(option,"id","label","reference","version"));
    }
    return copy;
  }

  private static JSONObject fields(JSONObject source,String... names) throws JSONException {
    JSONObject out=new JSONObject();
    for(String key:names) {
      Object value=source.get(key);
      if(!(value instanceof String))throw new IllegalArgumentException();
      out.put(key,value);
    }
    return out;
  }

  // One submission identity per immutable publication, including double taps on different options.
  static JSONObject answer(String scope,String uid,JSONObject source,String selected) throws JSONException {
    String id=source.getString("id"), revision=source.getString("revision");
    JSONArray images=new JSONArray();
    boolean found=selected==null;
    for(String side:new String[]{"a","b"}) {
      JSONObject o=source.getJSONObject(side);
      String option=o.getString("id");
      if(option.equals(selected))found=true;
      images.put(new JSONObject().put("id",option).put("ref",o.getString("reference")).put("version",o.getString("version")));
    }
    if(!found)return null;
    String key=new JSONArray().put("comparison-v1").put(scope).put(uid).put(id).put(revision).toString();
    return new JSONObject().put("interaction",id).put("revision",revision).put("images",images)
        .put("selected",selected==null?JSONObject.NULL:selected)
        .put("submissionUid",UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString());
  }
}
