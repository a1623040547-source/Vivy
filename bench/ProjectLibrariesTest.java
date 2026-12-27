package app.vivy.android;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import org.json.*;

/** Network-free check of first resolution, immutable lock, offline reuse and rejection. */
final class ProjectLibrariesTest {
  interface Attempt { void run() throws Exception; }
  static void reject(Attempt run,String expected)throws Exception {
    try { run.run(); throw new AssertionError("Accepted: "+expected); }
    catch(IOException e){if(!e.getMessage().contains(expected))throw e;}
  }
  public static void main(String[] args)throws Exception {
    File home=new File(args[0]);
    String pkg="org.example.reader", id="org.example:reader:1";
    String body="{\"roots\":[\""+id+"\"]}";
    // Only the cache is available to this test process.
    URL.setURLStreamHandlerFactory(protocol->{
      if(!"https".equals(protocol))return null;
      return new URLStreamHandler(){
        protected URLConnection openConnection(URL url)throws IOException{throw new IOException("Offline");}
      };
    });
    reject(()->ProjectLibraries.lock(home,pkg,body),"Offline");
    reject(()->ProjectLibraries.lock(home,pkg,body.replace(":1",":+")),"fixed-version");
    reject(()->ProjectLibraries.lock(home,pkg,body.replace("roots","plugins")),"Unknown property");
    MavenGraph.load(home,ProjectLibraries.lock(home,pkg,"{\"roots\":[]}"));
    JSONObject pins=new JSONObject();
    for(String ext:new String[]{"pom","jar"}){
      byte[] data=ext.equals("pom")?"<project><artifactId>reader</artifactId></project>".getBytes("UTF-8"):new byte[]{1,2,3};
      String hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
      Files.write(home.toPath().resolve("maven-v1/"+hash+"."+ext),data);
      pins.put(id+"@"+ext,hash);
    }
    String lock=new JSONObject(body).put("sha256",pins).toString();
    MavenGraph graph=MavenGraph.load(home,ProjectLibraries.lock(home,pkg,lock));
    if(graph.binaries.size()!=1)throw new AssertionError();
    reject(()->MavenGraph.load(home,new JSONObject(body).put("sha256",new JSONObject()).toString()),"Missing SHA-256");
    Files.write(graph.binaries.get(id).toPath(),new byte[]{0});
    reject(()->MavenGraph.load(home,lock),"SHA-256 mismatch");
    System.out.println("Project libraries: offline explicit pins, tamper, missing inputs and unsupported settings passed");
  }
}
