package app.vivy.android;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import org.json.*;

/** Reconcile a lost delivery reply against the existing message and its private snapshot. */
final class DeliveryReceipts {
  private static final long MAX=64L<<20;

  static void bindMedia(MessageDigest hash,String job,int seq){
    hash.update((job+"/"+seq+"/").getBytes(StandardCharsets.UTF_8));
  }

  private static JSONObject failure(String reason)throws JSONException {
    return new JSONObject().put("status","error").put("reason",reason);
  }

  static JSONObject read(SQLiteDatabase db,File events,String thread,int current,String project,
      String room,String mount,JSONObject task,JSONObject input,BooleanSupplier live)throws Exception {
    if(input.length()!=(input.has("seq")?1:0)+(input.has("id")?1:0)
        || input.has("seq") && !(input.opt("seq") instanceof Integer)
        || input.has("id") && (!(input.opt("id") instanceof String) || !input.getString("id").matches("[a-f0-9]{64}")))
      return failure("invalid_input");
    int seq=input.optInt("seq",current);
    if(seq<1 || seq>current || !live.getAsBoolean())return failure("delivery_scope");
    String job=task.optString("taskId");
    if(job.isBlank() || !thread.equals(task.optString("thread")) || task.optInt("historyEnd",-1)!=current-1
        || task.optBoolean("userStopped"))return failure("delivery_scope");
    if(room!=null || task.optBoolean("roomForeground")){
      String origin=task.optString("roomOrigin");
      if(room==null || room.isBlank() || !task.optBoolean("roomForeground") || origin.isBlank()
          || !room.equals(task.optString("roomOwner")) || task.optString("targetId").isBlank())
        return failure("delivery_scope");
      String owner="SELECT 1 FROM room_turns b JOIN room_agents a ON a.thread=b.thread "+
          "AND a.scope IN (b.scope,b.scope||'/concurrent') WHERE b.scope=? AND b.origin=? "+
          "AND b.thread=? AND b.seq=? AND b.job=?";
      try(Cursor c=db.rawQuery(owner,new String[]{room,origin,thread,""+current,job})){
        if(!c.moveToFirst())return failure("delivery_scope");
      }
    }else{
      try(Cursor c=db.rawQuery("SELECT 1 FROM room_agents WHERE thread=?",new String[]{thread})){
        if(c.moveToFirst())return failure("delivery_scope");
      }
    }
    if(seq!=current){
      ConversationHistory history=new ConversationHistory(db,thread,current-1);
      JSONObject q=new JSONObject().put("seq",seq).put("length",1);
      JSONObject page=room!=null || task.optBoolean("roomForeground")
          ?history.roomMessages(q,room,task,project):history.currentMessages(q);
      JSONArray rows=page.optJSONArray("messages");
      if(rows==null || rows.length()!=1 || !"user".equals(rows.getJSONObject(0).getString("role")))
        return failure("delivery_scope");
    }
    String sql="SELECT u.startJob,a.name,caller.startMount FROM turns u JOIN turns caller ON caller.thread=u.thread "+
        "AND caller.seq=? AND caller.role='user' AND caller.startProject=? AND caller.startJob=? AND caller.startMount IS u.startMount "+
        "LEFT JOIN chat_attachments a ON a.thread=u.thread AND a.seq=u.seq AND a.position>=6 "+
        "AND a.name GLOB 'delivery.*' WHERE u.thread=? AND u.seq=? AND u.role='user' "+
        "AND u.startProject=caller.startProject ORDER BY a.position";
    JSONArray result=new JSONArray();
    long budget=MAX;
    try(Cursor c=db.rawQuery(sql,new String[]{""+current,project,job,thread,""+seq})){
      if(!c.moveToFirst() || !java.util.Objects.equals(mount,c.getString(2)))return failure("delivery_scope");
      do {
        if(c.isNull(1))continue;
        String name=c.getString(1);
        if(!name.matches("delivery[.][a-f0-9]{64}[.](md|html|jpg|png|webp|gif|mp4|m4a|wav|mp3|ogg|flac|webm)"))
          return failure("invalid_delivery_record");
        String id=name.substring(9,73), format=name.substring(74);
        if(input.has("id") && !id.equals(input.getString("id")))continue;
        File file=new File(events,name);
        JSONObject item=new JSONObject().put("id",id).put("format",format);
        result.put(item);
        String state;
        if(!file.equals(file.getCanonicalFile()))state="unavailable";
        else if(!file.isFile())state="missing";
        else {
          long size=file.length();
          boolean document=format.equals("md") || format.equals("html");
          if(size<1 || size>(document?DeliveredDocument.MAX:MAX))state="invalid_size";
          else if(size>budget)state="check_by_id";
          else {
            budget-=size;
            try {
              state=verify(file,thread,seq,c.getString(0),document,size,live);
              if(state.equals("attached"))item.put("bytes",size);
            }catch(IOException invalid){state="unverified";}
          }
        }
        item.put("state",state);
      }while(c.moveToNext());
    }
    if(!live.getAsBoolean())return failure("delivery_scope");
    return new JSONObject().put("status","ok").put("seq",seq).put("receipts",result)
        .put("userReceipt","unknown");
  }

  private static String verify(File file,String thread,int seq,String job,boolean document,
      long size,BooleanSupplier live)throws Exception {
    try(DataInputStream in=new DataInputStream(Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS))){
      if(document){
        byte[] bytes=new byte[(int)size];
        in.readFully(bytes);
        DeliveredDocument.verified(bytes,thread,seq,file.getName());
      }else{
        if(job==null || job.isEmpty())return "unverified";
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        bindMedia(digest,job,seq);
        byte[] block=new byte[32768];
        while(size>0){
          if(!live.getAsBoolean())throw new IOException();
          int n=(int)Math.min(size,block.length);
          in.readFully(block,0,n);
          digest.update(block,0,n);
          size-=n;
        }
        StringBuilder hex=new StringBuilder();
        for(byte b:digest.digest())hex.append(String.format(Locale.ROOT,"%02x",b));
        if(!file.getName().substring(9,73).contentEquals(hex))return "unverified";
      }
      return in.read()==-1 && file.isFile() && file.equals(file.getCanonicalFile())?"attached":"unverified";
    }
  }
}
