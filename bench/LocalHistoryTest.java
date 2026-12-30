package app.vivy.android;

import java.io.*;
import org.json.*;

/** Run with Android app_process and the exact packaged libgit.so, using a fresh scratch root. */
public final class LocalHistoryTest {
  static void check(boolean ok) { if (!ok) throw new AssertionError(); }
  public static void main(String[] args) throws Exception {
    File dir=new File(args[0]), git=new File(args[1]);
    LocalHistory h=new LocalHistory(dir,git,"/vivy");
    String key="src/Main.kt", json="{ \"ok\": 1 }\r\n";
    JSONObject origin=new JSONObject().put(key,"one\nshared\nthree\n")
        .put("src/file.json",json).put("image.webp","base64:AQIDAA==").put("empty","").put(".skill/skills.json","{}");
    check(h.head("main").isEmpty());
    String base=h.commit("main",origin,"seed");
    check(h.commit("main",origin,"seed").equals(base));
    check(h.read(base).getString("src/file.json").equals(json));
    check(h.read(base).getString("image.webp").equals("base64:AQIDAA=="));
    check(h.read(base).getString("empty").isEmpty());
    String a=h.commit("main",origin.put(key,"ONE\nshared\nthree\n"),"A",base);
    String b=h.commit("skills/test",origin.put(key,"one\nshared\nTHREE\n"),"B",base);
    JSONObject merged=h.merge(base,a,b);
    check(merged.getJSONArray("conflicts").length()==0);
    check(merged.getJSONObject("source").getString(key).equals("ONE\nshared\nTHREE\n"));
    String both=h.commit("main",merged.getJSONObject("source"),"both",a,b);
    check(h.commit("main",merged.getJSONObject("source"),"both",a,b).equals(both));
    JSONObject undo=h.merge(b,both,base);
    check(undo.getJSONArray("conflicts").length()==0);
    check(undo.getJSONObject("source").getString(key).equals(h.read(a).getString(key)));
    String c=h.commit("conflict",origin.put(key,"TWO\nshared\nthree\n"),"C",base);
    JSONObject conflict=h.merge(base,a,c);
    check(conflict.getJSONArray("conflicts").getString(0).equals(key));
    check(conflict.getJSONObject("source").getString(key).equals(h.read(a).getString(key)));
    try {h.commit("main",origin,"stale",base);throw new AssertionError();} catch(IOException expected){}
    try {h.commit("../main",origin,"unsafe");throw new AssertionError();} catch(IOException expected){}
    check(new LocalHistory(dir,git,"/vivy").head("main").equals(both));
    check(new LocalHistory(dir,git,"/local/other").head("main").isEmpty());
    JSONObject changed=h.read(base);
    changed.remove("image.webp");
    changed.put(key,"revised").put("added.png","base64:AQIDAA==");
    for(int i=0;i<14;i++)changed.put("new/"+i,"");
    String snapshot=h.commit("diff",changed,"compare",base);
    JSONObject first=LocalHistory.changedPaths(h.read(base),h.read(snapshot),0);
    JSONArray rows=first.getJSONArray("changes");
    check(first.getInt("total")==17 && rows.length()==16 && first.getInt("nextOffset")==16);
    check(!first.toString().contains("base64:") && !first.toString().contains("revised"));
    check(rows.getJSONObject(0).getString("change").equals("added") && rows.getJSONObject(0).getBoolean("binary"));
    check(rows.getJSONObject(1).getString("path").equals("image.webp") &&
        rows.getJSONObject(1).getString("change").equals("deleted") && rows.getJSONObject(1).getBoolean("binary"));
    for(int i=1;i<rows.length();i++)
      check(rows.getJSONObject(i-1).getString("path").compareTo(rows.getJSONObject(i).getString("path"))<0);
    JSONObject last=LocalHistory.changedPaths(h.read(base),h.read(snapshot),first.getInt("nextOffset"));
    check(last.getJSONArray("changes").length()==1 && !last.has("nextOffset"));
    JSONObject modified=last.getJSONArray("changes").getJSONObject(0);
    check(modified.getString("path").equals(key) && modified.getString("change").equals("modified") &&
        !modified.getBoolean("binary"));
    check(LocalHistory.changedPaths(h.read(base),h.read(base),0).getInt("total")==0);
    check(new LocalHistory(dir,git,"/local/other").head("diff").isEmpty());
    System.out.println("PASS saved path pages, binary addition and deletion, empty files and unchanged paths");
    String empty=h.commit("empty",new JSONObject(),"empty");
    String file=h.commit("file",new JSONObject().put("icon","base64:AQ"),"file",empty);
    String nested=h.commit("nested",new JSONObject().put("icon/main","data"),"directory",empty);
    JSONObject keepFile=h.merge(empty,file,nested), keepDir=h.merge(empty,nested,file);
    check(keepFile.getJSONArray("conflicts").getString(0).equals("icon/main"));
    check(keepFile.getJSONObject("source").getString("icon").equals("base64:AQ"));
    check(!keepFile.getJSONObject("source").has("icon/main"));
    check(keepDir.getJSONArray("conflicts").getString(0).equals("icon"));
    check(!keepDir.getJSONObject("source").has("icon"));
    check(keepDir.getJSONObject("source").getString("icon/main").equals("data"));
    try {h.commit("file",h.read(file).put("icon/main","data"),"bad");throw new AssertionError();}
    catch(IOException expected){}
    check(h.head("file").equals(file));
    String binding=".skill/skills.json";
    JSONObject blank=new JSONObject(), docs=new JSONObject().put(binding,"{\"doc\":false}\n");
    JSONObject theme=new JSONObject().put(binding,"{\"theme\":\"1.5.0\"}\n");
    JSONObject together=h.merge(blank,docs,theme);
    check(together.getJSONArray("conflicts").length()==0);
    JSONObject combined=together.getJSONObject("source");
    check(combined.getString(binding).equals("{\"doc\":false,\"theme\":\"1.5.0\"}\n"));
    check(h.merge(theme,combined,blank).getJSONObject("source").getString(binding).equals(docs.getString(binding)));
    check(h.merge(docs,combined,blank).getJSONObject("source").getString(binding).equals(theme.getString(binding)));
    JSONObject fork=new JSONObject().put(binding,"{\"theme\":\"fork\"}");
    JSONObject collision=h.merge(blank,theme,fork);
    check(collision.getJSONArray("conflicts").getString(0).equals(binding));
    check(collision.getJSONObject("source").getString(binding).equals(theme.getString(binding)));
    check(h.merge(theme,fork,blank).getJSONArray("conflicts").getString(0).equals(binding));
    if (args.length>2) {
      JSONObject source=new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(args[2]).toPath()),"UTF-8"));
      String id=h.commit("corpus",source,"original");
      JSONObject read=h.read(id);
      check(source.length()==read.length());
      for(String k:(Iterable<String>)source::keys) check(source.getString(k).equals(read.getString(k)));
      check(h.commit("corpus",source,"again").equals(id));
      System.out.println("Roundtrip "+source.length()+" files "+id);
    }
    System.out.println("OK base="+base+" combined="+both+" undo + conflict + reopen + isolated");
  }
}
