package app.vivy.android;

import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Installed skill identity owns data. A chat owns only the most recent execution checkpoint. */
final class ExecutionStore {
  private final File dir;
  final String binding;
  private final String thread;
  private static final int MAX = 98304;

  ExecutionStore(File home, String skill, String binding, String thread) throws Exception {
    if (!skill.matches("[a-z][a-z0-9_]{0,30}") || binding.isEmpty() || thread.isEmpty())
      throw new SecurityException();
    this.binding=binding;
    this.thread=EnvironmentStore.hash(thread);
    dir=new File(new File(home,"execution-v1"),skill);
  }

  private JSONObject load(String name) throws Exception {
    AtomicFile file = new AtomicFile(new File(dir,name));
    if (!file.getBaseFile().exists() && !new File(dir,name+".bak").exists()) return new JSONObject();
    if (file.getBaseFile().length()>MAX) throw new IOException();
    return new JSONObject(new String(file.readFully(),StandardCharsets.UTF_8));
  }

  private void save(String name, JSONObject data) throws Exception {
    byte[] encoded=data.toString().getBytes(StandardCharsets.UTF_8);
    if (encoded.length>MAX) throw new IllegalArgumentException("quota");
    if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
    AtomicFile file = new AtomicFile(new File(dir,name));
    FileOutputStream out=file.startWrite();
    try {
      out.write(encoded);
      file.finishWrite(out);
    } catch (Exception e) {
      file.failWrite(out);
      throw e;
    }
  }

  JSONObject spec() throws Exception { return load("space.json"); }

  String tools() throws Exception {
    JSONObject tools=spec().optJSONObject("tools");
    return tools==null ? "[]" : String.valueOf(tools.names());
  }

  boolean ask() throws Exception {
    return binding.equals(spec().optString("askBinding"));
  }

  void policy(boolean ask) throws Exception {
    save("space.json",spec().put("askBinding",ask ? binding : ""));
  }

  void put(String field, String key, String text) throws Exception {
    JSONObject spec=spec();
    JSONObject area=spec.optJSONObject(field);
    if (area==null) area=new JSONObject();
    if (!area.has(key) && area.length()>=64) throw new IllegalArgumentException("quota");
    area.put(key,text);
    save("space.json",spec.put(field,area));
  }

  String get(String field,String key) throws Exception {
    JSONObject area=spec().optJSONObject(field);
    if (area==null || !area.has(key)) throw new FileNotFoundException();
    return area.getString(key);
  }

  JSONObject last() throws Exception { return load("session-"+thread+".json"); }

  void checkpoint(JSONObject job, String status, long duration) throws Exception {
    save("session-"+thread+".json",job.put("status",status).put("durationMs",duration));
  }
}
