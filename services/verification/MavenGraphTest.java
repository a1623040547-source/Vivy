package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** JVM regression fixture. All Maven inputs are local, content-addressed test files. */
public final class MavenGraphTest {
  private static final String ROOT = "demo:ui:1", LEAF = "demo:core:2";
  private static final JSONObject pins = new JSONObject();
  private static File cache;
  private static File seed(String key,String body) throws Exception {
    byte[] data=body.getBytes("UTF-8");
    String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    pins.put(key,hash);
    File f=new File(cache,hash+"."+key.split("@")[1]);
    Files.write(f.toPath(),data);
    return f;
  }
  interface Test { void run() throws Exception; }
  private static void reject(Test test) throws Exception {
    try { test.run(); throw new AssertionError("Unexpected success"); }
    catch (IOException expected) { System.out.println(expected.getMessage()); }
  }
  public static void main(String[] args) throws Exception {
    File home=Files.createTempDirectory("vivy-graph-").toFile();
    cache=new File(home,"maven-v1");
    Files.createDirectory(cache.toPath());
    seed(ROOT+"@pom","<project><artifactId>ui</artifactId><packaging>aar</packaging>"
        +"<dependencies><dependency><groupId>demo</groupId><artifactId>core</artifactId>"
        +"<version>2</version></dependency></dependencies></project>");
    seed(LEAF+"@pom","<project><artifactId>core</artifactId></project>");
    seed(ROOT+"@aar","test archive");
    File jar=seed(LEAF+"@jar","transitive jar");
    JSONObject lock=new JSONObject().put("roots",new JSONArray().put(ROOT).put(ROOT)).put("sha256",pins);
    String body=lock.toString();
    for (int run=0;run<2;run++) {
      MavenGraph graph=MavenGraph.load(home,body);
      if (!new ArrayList<>(graph.binaries.keySet()).equals(List.of(LEAF,ROOT))
          || cache.list().length!=4) throw new AssertionError("Unexpected order or duplicate");
    }
    JSONObject budget=new JSONObject().put("roots",48).put("fileMiB",32)
        .put("networkMiB",1).put("inputMiB",32);
    JSONObject tuned=new JSONObject(body).put("budget",budget);
    JSONObject resolved=new JSONObject(MavenGraph.resolve(home,body,tuned));
    if (resolved.getJSONArray("roots").length()!=1 || resolved.getJSONObject("budget").getInt("roots")!=48)
      throw new AssertionError("Budget lost on relock");
    MavenGraph.load(home,resolved.toString());
    for (String key : new String[]{"roots","fileMiB","networkMiB","inputMiB","unknown"}) {
      for (Object invalid : new Object[]{0, 65, "10", 1.5}) {
        JSONObject bad=new JSONObject(body).put("budget",new JSONObject().put(key,invalid));
        reject(()->MavenGraph.load(home,bad.toString()));
      }
    }
    // More than 24 distinct direct roots, sharing a single binary in the cache.
    JSONArray many=new JSONArray();
    for (int i=0; i<25; i++) {
      String id="demo:a"+i+":1";
      many.put(id);
      seed(id+"@pom","<project><artifactId>a"+i+"</artifactId></project>");
      seed(id+"@jar","shared");
    }
    JSONObject manyPins=new JSONObject(pins.toString());
    for (String name : new ArrayList<>(manyPins.keySet()))
      if (!name.startsWith("demo:a")) manyPins.remove(name);
    JSONObject extended=new JSONObject().put("roots",many).put("sha256",manyPins);
    reject(()->MavenGraph.load(home,extended.toString()));
    extended.put("budget",budget);
    if (MavenGraph.load(home,extended.toString()).binaries.size()!=25)
      throw new AssertionError("Extended root limit");
    // Cached inputs still count against input and file limits, never network.
    seed("demo:big:1@pom","<project><artifactId>big</artifactId></project>");
    seed("demo:big:1@jar","x".repeat(17*1024*1024));
    JSONObject large=new JSONObject().put("roots",new JSONArray().put("demo:big:1"))
        .put("sha256",new JSONObject().put("demo:big:1@pom",pins.get("demo:big:1@pom"))
        .put("demo:big:1@jar",pins.get("demo:big:1@jar")));
    reject(()->MavenGraph.load(home,large.toString()));
    MavenGraph.load(home,large.put("budget",budget).toString());
    reject(()->MavenGraph.load(home,large.put("budget",new JSONObject().put("fileMiB",32)
        .put("inputMiB",10)).toString()));
    reject(()->MavenGraph.parts("demo:ui:1.+"));
    reject(()->MavenGraph.parts("demo:../file:2"));
    reject(()->MavenGraph.xml("<!DOCTYPE x><project/>"));
    reject(()->MavenGraph.load(home,lock.put("roots",new JSONArray().put(ROOT).put("demo:core:1")).toString()));
    reject(()->MavenGraph.load(home,lock.put("roots",new JSONArray().put("demo:extra:1")).toString()));
    Files.writeString(jar.toPath(),"changed");
    reject(()->MavenGraph.load(home,body));
    System.out.println("Offline resolution, deduplication, conflicts and tamper checks passed");
  }
}
