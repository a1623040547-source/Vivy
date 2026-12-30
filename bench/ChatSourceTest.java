package app.vivy.android;

import java.util.UUID;
import org.json.JSONObject;

final class ChatSourceTest {
  static void check(boolean ok){if(!ok)throw new AssertionError();}
  public static void main(String[] args)throws Exception {
    String id=UUID.randomUUID().toString(), thread=UUID.randomUUID().toString();
    JSONObject files=new JSONObject(), task=new JSONObject().put("requirement","Add copy to replies here");
    for(String role:new String[]{"ophelia","matsumoto"}){
      String root="application/skills/"+role+"/";
      files.put(root+"skill.json",new JSONObject().put("id",role).toString())
          .put(root+"native/Chat.kt","test");
    }
    check(ChatSource.resolve(task,thread,files).equals("/vivy"));
    task.put("roomForeground",true).put("roomOrigin","original");
    for(String role:new String[]{"ophelia","matsumoto"}){
      JSONObject page=new JSONObject().put("pageId","chat").put("applicationId",role).put("session",id);
      task.put("sourcePage",page).put("roomOwner",role+"/"+id);
      String expected="/vivy/application/skills/"+role+"/native";
      check(ChatSource.resolve(task,thread,files).equals(expected));
      check(ChatSource.resolve(task,thread,new JSONObject()).isEmpty());
      page.put("session",thread);
      check(ChatSource.resolve(task,thread,files).isEmpty());
      page.put("session",id).put("applicationId","vivy");
      check(ChatSource.resolve(task,thread,files).isEmpty());
    }
    task.remove("sourcePage");
    task.put("roomReceipt","existing");
    check(ChatSource.resolve(task,thread,files).isEmpty());
    task.remove("roomReceipt");
    task.put("roomForeground",false);
    check(ChatSource.resolve(task,thread,files).isEmpty());
    if(args.length>0){
      files=new JSONObject(java.nio.file.Files.readString(java.nio.file.Path.of(args[0])));
      for(String role:new String[]{"ophelia","matsumoto"}){
        task.put("roomForeground",true).put("roomOwner",role+"/"+id);
        String root=ChatSource.resolve(task,thread,files);
        check(root.equals("/vivy/application/skills/"+role+"/native"));
        System.out.println(root);
      }
    }
  }
}
