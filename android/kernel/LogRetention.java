package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.JSONObject;

/** Compact only sealed diagnostics. Plans bind the exact rows, not the moving append cursor. */
final class LogRetention implements AutoCloseable {
  static final long FLOOR=5L*1024*1024;
  private final Map<File,File> replacements=new LinkedHashMap<>();
  private final Map<File,Long> lengths=new LinkedHashMap<>();
  private final MessageDigest digest;
  private final String project;
  private final long before;
  private long total, reclaimable, removed;
  private int rows;
  private String token;

  LogRetention(String project,long before)throws Exception {
    this.project=project;
    this.before=before;
    digest=MessageDigest.getInstance("SHA-256");
    digest.update((project+"/"+before+"/").getBytes(StandardCharsets.UTF_8));
  }

  // Only confirmed successes can be trimmed. Unknown legacy turns, live tasks,
  // failed runs and both sides of a repair link have no entry in this set.
  static final String COMPLETED="SELECT r.thread,r.job FROM turn_runs r JOIN turns u ON u.thread=r.thread "
      +"AND u.seq=r.seq AND u.role='user' AND u.startJob=r.job WHERE u.startProject=? "
      +"AND r.status IN ('Completed','Answered','Draft saved','Activated','Exported') "
      +"AND NOT EXISTS(SELECT 1 FROM repair_link l WHERE l.source=r.thread AND l.job=r.job) "
      +"AND NOT EXISTS(SELECT 1 FROM repair_link l WHERE l.reader=r.thread)";

  void prepare(Map<File,Long> snapshot, Set<String> completed, boolean apply)throws Exception {
    for(long size:snapshot.values())total+=size;
    long remaining=total;
    for(Map.Entry<File,Long> entry:snapshot.entrySet()){
      File file=entry.getKey();
      remaining-=entry.getValue();
      if(remaining<FLOOR)break;
      if(!Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS))throw new IOException();
      long size=entry.getValue(), read=0;
      ByteArrayOutputStream keep=apply?new ByteArrayOutputStream():null;
      int start=rows;
      try(BufferedReader in=Files.newBufferedReader(file.toPath(),StandardCharsets.UTF_8)){
        for(String line;(line=in.readLine())!=null;){
          byte[] raw=(line+"\n").getBytes(StandardCharsets.UTF_8);
          read+=raw.length;
          JSONObject row=new JSONObject(line);
          long at=row.getLong("at");
          if(row.optInt("schema")==2 && at>0 && at<before && project.equals(row.getString("project"))
              && completed.contains(row.getString("session")+"/"+row.getString("turn"))){
            digest.update(raw);
            rows++;
            reclaimable+=raw.length;
          }else if(apply)keep.write(raw);
        }
      }
      if(read!=size)throw new IOException("Incomplete diagnostic segment");
      if(apply && rows!=start){
        File temp=File.createTempFile("log-trim-", ".tmp",file.getParentFile());
        replacements.put(file,temp);
        lengths.put(file,size);
        try(FileOutputStream out=new FileOutputStream(temp)){
          keep.writeTo(out);
          out.getFD().sync();
        }
      }
    }
    token=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest());
  }

  // Called only by the log writer, after the expensive filtering is finished.
  JSONObject finish(String preview)throws Exception {
    JSONObject report=new JSONObject().put("unit","bytes").put("operation",preview==null?"log_preview":"log_cleanup")
        .put("project",project).put("logBeforeMs",before).put("minimumRetained",FLOOR)
        .put("diagnostics",total).put("reclaimable",reclaimable).put("rows",rows).put("removed",0);
    if(preview==null)return report.put("logPreview",token);
    if(!token.equals(preview))return report.put("error","log_preview_changed");
    for(File file:lengths.keySet())if(file.length()!=lengths.get(file) ||
        !Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS))
      return report.put("error","log_preview_changed");
    try {
      for(Map.Entry<File,File> e:replacements.entrySet()){
        File file=e.getKey(),temp=e.getValue();
        long kept=temp.length();
        if(kept==0)Files.delete(file.toPath());
        else Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        removed+=lengths.get(file)-kept;
      }
    }catch(IOException error){report.put("error","log_cleanup_incomplete");}
    return report.put("removed",removed);
  }

  public void close(){
    for(File temp:replacements.values())temp.delete();
  }
}
