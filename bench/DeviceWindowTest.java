package app.vivy.android;

import java.util.*;
import java.util.function.*;
import java.lang.ref.WeakReference;
import org.json.JSONObject;

// No device, permissions, IPC or real app. Only the Activity and Android services are doubles.
class DeviceWindowTest {
  static final DeviceEntry entry=new DeviceEntry();
  static Main room(Main screen,String id) {
    Main w=new Main();
    w.screen=screen; w.agentScope="room"; w.thread=w.recoveryThread=id;
    w.roomWindow=new WeakReference<>(w.port);
    w.task.put("taskId",id).put("thread",id).put("roomOwner","room").put("roomOrigin","source")
        .put("roomForeground",true).put("roomEpoch",1).put("roomTarget",new JSONObject().put("path","/vivy"));
    screen.jobs.put(id,w);
    return w;
  }
  static boolean start(Main w) throws Exception {
    var window=DeviceAuthorization.Window.capture(w);
    return window!=null && w.bridge.authorization.begin(w,entry,2,window);
  }
  static void grant(Main screen,int uid,Messenger endpoint) throws Exception {
    Message m=Message.obtain(); m.what=1; m.sendingUid=uid; m.replyTo=endpoint;
    screen.bridge.authorization.route.page.sender.send(m);
  }
  static Messenger endpoint() {
    return new Messenger(new Handler(null,q->{
      if(q.what==2)return true;
      Message r=Message.obtain(); r.sendingUid=42;
      r.getData().putString("result","{state:active,remainingSeconds:60,packages:[test],buttons:[],fields:[]}");
      try { q.replyTo.send(r); } catch(Exception e){throw new AssertionError(e);}
      return true;
    }));
  }
  public static void main(String[] args)throws Exception{
    for(boolean binderFirst:new boolean[]{true,false}) {
      Main s=new Main(), w=room(s,"A"), b=room(s,"B");
      var peer=endpoint();
      assert start(w);
      if(binderFirst) grant(s,42,peer);
      s.bridge.authorization.route.result(false);
      if(!binderFirst) grant(s,42,peer);
      assert peer.stops==1 && !w.bridge.authorization.owns(w,entry);
      assert w.agent.events.size()==1;
      JSONObject receipt=w.agent.events.get(0);
      assert "unconfirmed".equals(receipt.getString("authorization"));
      assert !receipt.getBoolean("ok") && !receipt.getBoolean("retryable");
      assert !start(w) && start(b);
      s.bridge.authorization.route.result(false);
      assert b.agent.events.size()==1 && w.agent.events.size()==1;
    }
    for(boolean binderFirst:new boolean[]{true,false}){
      Main s=new Main(), w=room(s,"A"), b=room(s,"B");
      var slot=s.bridge.authorization.route;
      assert start(w) && slot.owner==s && !w.bridge.authorization.route.getPending();
      assert !start(b) && !start(s);
      var peer=endpoint();
      s.foreground=false; // result before resume
      grant(s,12,peer);
      if(binderFirst)grant(s,42,peer);
      slot.result(true);
      if(!binderFirst){assert w.agent.events.isEmpty();grant(s,42,peer);}
      assert w.bridge.authorization.owns(w,entry) && !s.bridge.authorization.owns(s,entry);
      assert w.agent.events.get(0).getString("authorization").equals("active");
      s.foreground=true;
      assert !start(b) && !start(s);
      JSONObject fail=new JSONObject();
      b.bridge.authorization.invoke(b,entry,"device.session",new JSONObject("{id:test}"),fail);
      assert fail.getString("error").equals("authorization_required");
      w.bridge.authorization.invoke(w,entry,"device.session",new JSONObject("{id:test}"),new JSONObject());
      assert w.agent.events.size()==2 && s.agent.events.isEmpty() && b.agent.events.isEmpty();
      s.bridge.authorization.withdraw("other");
      assert w.bridge.authorization.owns(w,entry);
      s.bridge.authorization.withdraw("test");
      assert !w.bridge.authorization.owns(w,entry) && peer.stops==1 : "stops="+peer.stops;
      assert start(s); slot.result(false); assert !start(s);
      JSONObject negative=s.agent.events.get(0);
      assert negative.getString("authorization").equals("unconfirmed") && !negative.getBoolean("ok")
          && !negative.getBoolean("retryable");
    }
    System.out.println("PASS both grant orders, wrong UID, exclusive route, owner only, explicit withdrawal, normal chat");
    for(int i=0;i<12;i++){
      Main s=new Main(),w=room(s,"A"); var peer=endpoint();
      assert start(w);
      grant(s,42,peer);
      switch(i){
        case 0 -> s.thread="changed";
        case 1 -> s.pages.page++;
        case 2 -> w.access.epoch++;
        case 3 -> w.roomWindow.get().listening=false;
        case 4 -> w.task.put("taskId","B");
        case 5 -> w.task.put("roomReceipt","job");
        case 6 -> w.roomWindow=new WeakReference<>(new RoomPort());
        case 7 -> s.destroyed=true;
        case 8 -> s.space.path="/local/other";
        case 9 -> w.task.put("planMode",true);
        case 10 -> w.task.put("roomOrigin","later");
        case 11 -> w.task.put("scheduledBy","timer");
      }
      s.bridge.authorization.route.result(true);
      assert !w.bridge.authorization.owns(w,entry) && peer.stops==1 : i+" stops="+peer.stops;
      assert w.agent.events.stream().noneMatch(e->e.optBoolean("ok"));
    }
    Main s=new Main(),w=room(s,"A"),b=room(s,"B");
    assert start(w); w.bridge.authorization.cancel(); assert !start(b);
    var peer=endpoint(); grant(s,42,peer); assert peer.stops==1 : "stops="+peer.stops;
    s.bridge.authorization.route.result(true);
    assert w.agent.events.isEmpty() && start(b);
    s.bridge.authorization.withdraw(null);
    assert b.agent.events.get(0).getString("authorization").equals("revoked");
    s.bridge.authorization.route.result(true); assert !start(b);
    Main screen=new Main(), worker=room(screen,"C");
    assert start(worker);
    var endpoint=endpoint();
    grant(screen,42,endpoint);screen.bridge.authorization.route.result(true);
    screen.pages.page++;
    JSONObject invalid=new JSONObject();
    worker.bridge.authorization.invoke(worker,entry,"device.session",new JSONObject("{id:test}"),invalid);
    assert invalid.getString("error").equals("authorization_required") && endpoint.stops==1;
    System.out.println("PASS stale room, chat, job, mount, page, access, lifecycle, unsupported receipt, late grant and cancellation");
  }
}

class AgentWorker {List<JSONObject> events=new ArrayList<>();void event(String name,JSONObject e){events.add(e);}}
class Main {
  Main screen=this, pages=this, space=this, access=this, bridge=this; AgentWorker agent=new AgentWorker();
  RoomPort port=new RoomPort();
  WeakReference<RoomPort> roomWindow=new WeakReference<>(port);
  Map<String,Main> jobs=new HashMap<>();
  long epoch=1,page=2;
  boolean destroyed,foreground=true,running=true;
  String thread="chat",recoveryThread,agentScope,path="/vivy";
  JSONObject task=new JSONObject("{thread:chat,taskId:plain}");
  DeviceAuthorization authorization=new DeviceAuthorization();
  Main deviceWindow(){return screen.foreground ? screen:null;}
  Main roomJob(String room,String job){return jobs.get(job);}
  String currentProject(){return path;}
  boolean visible(){return this==screen && foreground;}
  boolean isDestroyed(){return destroyed;}
  boolean isFinishing(){return false;}
  boolean hasWindow(){return this==screen;}
  long getGeneration(){return page;}
  long epoch(){return epoch;}
  boolean automatic(){return running && !destroyed;}
  PackageManager getPackageManager(){return new PackageManager();}
}
class RoomPort {
  boolean listening=true;
  boolean current(){return true;}
  boolean receivesOrders(String room){return listening && room.equals("room");}
}
class WorkspacePath {
  String path;
  static WorkspacePath resolve(String p)throws java.io.IOException{var w=new WorkspacePath();w.path=p;return w;}
}
class ReturnToChat {
  Main owner; Intent page; Consumer<Boolean> callback;
  ReturnToChat(int code){}
  boolean getPending(){return owner!=null;}
  boolean launch(Main s,Intent i,Consumer<Boolean> cb){
    if(owner!=null || !s.hasWindow())return false;
    owner=s; page=i; callback=cb; return true;
  }
  void result(boolean ok){owner=null;callback.accept(ok);}
}
class DeviceEntry {
  String getId(){return "test";}
  DeviceEntry getComponent(){return this;}
  String getPackageName(){return "test";}
}
class DeviceEntries {
  static String OPEN="open"; static DeviceEntries INSTANCE=new DeviceEntries();
  long getGeneration(){return 2;}
}
class DeviceStatus {static boolean sameInstallation(Main h,DeviceEntry e){return true;}}
class PackageManager {
  static final int GET_META_DATA=1;
  int getPackageUid(String pkg,int flags){return 42;}
  ActivityInfo getActivityInfo(DeviceEntry c,int f){return new ActivityInfo();}
}
class ActivityInfo {
  boolean exported=true,enabled=true;
  JSONObject metaData=new JSONObject("{'app.vivy.id':'test','app.vivy.localSession':true}");
}
class Looper {static Looper getMainLooper(){return null;}}
class Intent {
  Messenger sender;
  Intent(String op){}
  Intent setComponent(DeviceEntry e){return this;}
  Intent putExtra(String key,Messenger m){sender=m;return this;}
}
class Handler {
  Predicate<Message> handler;
  Handler(Looper l){}
  Handler(Looper l,Predicate<Message> h){handler=h;}
  void postDelayed(Runnable r,int ms){}
  void removeCallbacks(Runnable r){}
}
class RemoteException extends Exception {}
class Message {
  int what,sendingUid; Messenger replyTo; Map<String,String> data=new HashMap<>();
  static Message obtain(){return new Message();}
  Message getData(){return this;}
  void putString(String k,String v){data.put(k,v);}
  String getString(String k,String d){return data.getOrDefault(k,d);}
}
class Messenger {
  Handler handler; int stops;
  Messenger(Handler h){handler=h;}
  Messenger getBinder(){return this;}
  boolean isBinderAlive(){return true;}
  void send(Message msg)throws RemoteException{if(msg.what==2)stops++; handler.handler.test(msg);}
}
