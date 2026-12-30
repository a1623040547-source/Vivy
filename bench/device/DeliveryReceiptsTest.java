package app.vivy.android;

import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.nio.file.Files;
import java.security.MessageDigest;
import org.json.*;

/** Two app_process invocations, one disposable database. No real chats or grants. */
public final class DeliveryReceiptsTest {
  static final String CHAT="example";
  static File dir;
  static SQLiteDatabase db;
  static void check(boolean ok){if(!ok)throw new AssertionError();}
  static String put(int seq,int slot,String ext,byte[] bytes)throws Exception {
    MessageDigest digest=MessageDigest.getInstance("SHA-256");
    if(ext.equals("html"))DeliveredDocument.bind(digest,CHAT,seq,ext);
    else digest.update(("job/"+seq+"/").getBytes("UTF-8"));
    StringBuilder hex=new StringBuilder();
    for(byte b:digest.digest(bytes))hex.append(String.format("%02x",b));
    String name="delivery."+hex+"."+ext;
    Files.write(new File(dir,name).toPath(),bytes);
    db.execSQL("INSERT INTO chat_attachments VALUES(?,?,?,?)",new Object[]{CHAT,seq,slot,name});
    return name;
  }
  static JSONObject task(int current)throws Exception {
    return new JSONObject().put("thread",CHAT).put("historyEnd",current-1)
        .put("taskId",current==1?"job":current==3?"next":"last");
  }
  static boolean allowed(String room,String mount,JSONObject t)throws Exception {
    return "ok".equals(DeliveryReceipts.read(db,dir,CHAT,1,"p",room,mount,t,new JSONObject(),()->true).getString("status"));
  }
  static JSONObject query(int current,String args)throws Exception {
    JSONObject response=DeliveryReceipts.read(db,dir,CHAT,current,"p",null,current==4?"else":null,task(current),
        new JSONObject(args),()->true);
    check(!response.toString().contains("secret") && !response.toString().contains(dir.getPath()));
    return response;
  }
  static JSONArray rows(int current,String args)throws Exception{
    JSONObject data=query(current,args);
    check("unknown".equals(data.getString("userReceipt")));
    return data.getJSONArray("receipts");
  }
  static String state(JSONArray rows,int i)throws Exception {return rows.getJSONObject(i).getString("state");}
  public static void main(String[] args)throws Exception{
    dir=new File(args[0]);
    try(SQLiteDatabase database=SQLiteDatabase.openOrCreateDatabase(new File(dir,"test.db"),null)){
      db=database;
      if(args[1].equals("write")){
        db.execSQL("CREATE TABLE turns(thread,seq INTEGER,role,body,startJob,startProject,startMount,recordedAt)");
        db.execSQL("CREATE TABLE room_agents(scope TEXT PRIMARY KEY,thread TEXT UNIQUE)");
        db.execSQL("CREATE TABLE room_turns(scope TEXT,origin TEXT,thread TEXT,seq INTEGER,job TEXT)");
        db.execSQL("CREATE TABLE chat_attachments(thread,seq INTEGER,position INTEGER,name)");
        db.execSQL("INSERT INTO turns VALUES('example',1,'user','a','job','p',NULL,NULL),"+
          "('example',2,'assistant','reply',NULL,'p',NULL,NULL),('example',3,'user','b','next','p',NULL,NULL),"+
          "('example',4,'user','c','last','p','else',NULL),('other',1,'user','other','job','p',NULL,NULL)");
        db.execSQL("INSERT INTO chat_attachments VALUES('example',1,0,'delivery.fake'),('example',1,6,'sheet.fake'),('other',1,7,'delivery.fake')");
        put(1,7,"html","<p>secret</p>".getBytes("UTF-8"));
        put(1,8,"png",android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",0));
        check(rows(1,"{}").length()==2);
        System.out.println("Saved synthetic rows and snapshots");
        return;
      }
      check(rows(3,"{}").length()==0);
      JSONArray first=rows(3,"{seq:1}");
      check(first.length()==2 && state(first,0).equals("attached") && state(first,1).equals("attached"));
      String doc=first.getJSONObject(0).getString("id"),image=first.getJSONObject(1).getString("id");
      check(rows(3,"{seq:1,id:'"+doc+"'}").length()==1);
      for(String bad:new String[]{"{seq:2}","{seq:4}","{seq:0}","{seq:'1'}","{id:'fake'}","{thread:'other'}","{path:'/'}"})
        check("error".equals(query(3,bad).getString("status")));
      check("error".equals(query(4,"{seq:1}").getString("status")));
      db.execSQL("UPDATE turns SET startProject='q' WHERE seq=1");
      check("error".equals(query(3,"{seq:1}").getString("status")));
      db.execSQL("UPDATE turns SET startProject='p' WHERE seq=1");
      check(!allowed(null,null,new JSONObject()));
      check(!allowed(null,null,task(1).put("taskId","next")));
      check(!allowed(null,null,task(1).put("thread","other")));
      check(!allowed(null,null,task(1).put("userStopped",true)));
      JSONObject room=task(1).put("roomOwner","r").put("roomForeground",true)
          .put("roomOrigin","original").put("targetId","project");
      check(!allowed("r",null,room));
      db.execSQL("INSERT INTO room_agents VALUES('r/concurrent','example')");
      db.execSQL("INSERT INTO room_turns VALUES('r','original','example',1,'job')");
      check(!allowed(null,null,task(1)));
      check(allowed("r",null,room));
      check(!allowed("other",null,room));
      check(!allowed("r","else",room));
      check(!allowed("r",null,room.put("roomOrigin","other")));
      db.execSQL("DELETE FROM room_agents");
      File html=new File(dir,"delivery."+doc+".html"), png=new File(dir,"delivery."+image+".png");
      Files.write(html.toPath(),"<p>edited</p>".getBytes("UTF-8"));
      Files.write(png.toPath(),new byte[]{1});
      JSONArray changed=rows(3,"{seq:1}");
      check(state(changed,0).equals("unverified") && state(changed,1).equals("unverified"));
      check(html.delete());
      check(state(rows(3,"{seq:1}"),0).equals("missing"));
      android.system.Os.symlink(png.getPath(),html.getPath());
      check(state(rows(3,"{seq:1}"),0).equals("unavailable"));
      check("error".equals(DeliveryReceipts.read(db,dir,CHAT,3,"p",null,null,task(3),new JSONObject(),()->false).getString("status")));
      System.out.println("PASS restart, current and prior turns, exact ID, empty, changed, missing, symlink, scope, room, origin, job, mount, cancellation");
    }
  }
}
