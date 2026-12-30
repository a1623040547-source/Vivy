package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

public final class LogRetentionTest {
  static void check(boolean ok){ if(!ok)throw new AssertionError(); }
  static String row(int seq,int at,SessionLog log)throws Exception {
    return new JSONObject().put("schema",2).put("seq",seq).put("at",at).put("project",log.project)
        .put("session",log.chat).put("turn",log.turn).put("kind","tool").put("span","s")
        .put("status","ok").put("app","mock").put("code","read")+"\n";
  }
  static File part(File dir,int seq,String text)throws Exception {
    File f=new File(dir,String.format(Locale.ROOT,"%019d.jsonl",seq));
    Files.writeString(f.toPath(),text);
    return f;
  }
  public static void main(String[] args)throws Exception {
    if(args.length==0){System.out.print(LogRetention.COMPLETED);return;}
    File root=new File(args[0],"retention");
    File dir=new File(root,"diagnostics");
    check(dir.mkdirs());
    File unrelated=new File(root,"project");
    Files.writeString(unrelated.toPath(),"untouched");
    SessionLog p=new SessionLog("p","a","done");
    SessionLog q=new SessionLog("q","a","done");
    SessionLog busy=new SessionLog("p","a","active");
    SessionLog repair=new SessionLog("p","a","repair");
    Set<String> eligible=Set.of(p.chat+"/"+p.turn);
    String remove=row(1,1,p), keep=row(2,1,q)+row(3,1,busy)+row(4,1,repair)+row(5,20,p);
    File mixed=part(dir,1,remove+keep);
    File only=part(dir,6,row(6,1,p));
    LinkedHashMap<File,Long> small=new LinkedHashMap<>();
    small.put(mixed,mixed.length());small.put(only,only.length());
    try(LogRetention plan=new LogRetention(p.project,20)){
      plan.prepare(small,eligible,false);
      check(plan.finish(null).getLong("reclaimable")==0);
    }
    int seq=7;
    ArrayList<File> floor=new ArrayList<>();
    for(int n=0;n<5;n++){
      int first=seq;
      StringBuilder text=new StringBuilder();
      while(text.length()<SessionLog.SEGMENT)text.append(row(seq++,1,p));
      floor.add(part(dir,first,text.toString()));
    }
    File staging=File.createTempFile("log-trim-", ".tmp",dir);
    SessionLog.start(root);
    long high=SessionLog.watermark();
    check(!staging.exists());
    JSONObject plan=p.trim(20,eligible,null,()->true);
    check(plan.getLong("reclaimable")==remove.length()+only.length() && plan.getInt("rows")==2);
    String token=plan.getString("logPreview");
    check("log_preview_changed".equals(p.trim(21,eligible,token,()->true).optString("error")));
    check("log_preview_changed".equals(q.trim(20,eligible,token,()->true).optString("error")));
    check("log_preview_changed".equals(p.trim(20,Set.of(),token,()->true).optString("error")));
    check("log_scope_changed".equals(p.trim(20,eligible,token,()->false).optString("error")));
    check(Files.readString(mixed.toPath()).equals(remove+keep) && only.exists());
    p.event("turn","start","","",0,0,0,0);
    JSONObject result=p.trim(20,eligible,token,()->true);
    check(result.getLong("removed")==plan.getLong("reclaimable"));
    check(!only.exists() && Files.readString(mixed.toPath()).equals(keep));
    check(!p.trim(20,eligible,token,()->true).optString("error").isEmpty());
    check(Files.readString(unrelated.toPath()).equals("untouched"));
    check(SessionLog.watermark()>high);
    check(floor.stream().mapToLong(File::length).sum()>=LogRetention.FLOOR);
    check(dir.listFiles((d,name)->name.endsWith(".tmp")).length==0);
    check(q.query(new JSONObject(),null).getJSONArray("rows").getJSONObject(0).getLong("seq")==2);
    check(p.query(new JSONObject(),null).getJSONArray("rows").getJSONObject(0).getLong("seq")==3);
    check(p.query(new JSONObject().put("after",4),null).getJSONArray("rows").getJSONObject(0).getLong("seq")==5);
    System.out.println("Mixed log retention, protected turns, append, cutoff, stale previews and scope passed");
  }
}
