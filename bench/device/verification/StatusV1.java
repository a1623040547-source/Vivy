package app.vivy.android;

import android.content.*;
import android.content.pm.*;
import android.os.*;
import dev.reach.*;
import java.util.*;

// Same wire expectations for independent consumer, producer, and paired checks.
public final class StatusV1 {
  static final String ACTION = "app.vivy.action.STATUS_V1";
  static final int QUERY = 1;
  static final DeviceEntry APP = new DeviceEntry();
  enum AvailabilityCase {
    ABSENT(2, "setup_required"), ACTIVE(1, "ready");
    final int code;
    final String result;
    AvailabilityCase(int code, String result) { this.code=code; this.result=result; }
  }
  static Handler receiver(java.util.function.Predicate<Message> receive) {
    return new Handler(Looper.getMainLooper(), receive);
  }
  static void producer(AvailabilityCase state) {
    Handler service=(Handler)new Availability().onBind(new Intent(ACTION));
    List<Integer> replies=new ArrayList<>();
    Messenger address=new Messenger(receiver(m -> {
      assert m.what==QUERY && m.sendingUid==202;
      replies.add(m.arg1);
      return true;
    }));
    Message request=Message.obtain(null,QUERY);
    request.replyTo=address;
    request.sendingUid=303;
    service.receive.test(request);
    request.sendingUid=101;
    request.what=2;
    service.receive.test(request);
    request.what=QUERY;
    request.replyTo=null;
    service.receive.test(request);
    assert replies.isEmpty() : "unexpected reply to unknown caller, message or missing address";
    request.replyTo=address;
    service.receive.test(request);
    assert replies.equals(List.of(state.code)) : replies;
  }

  static void check(Main host, String expected) {
    long start=System.nanoTime();
    String result=DeviceStatus.query(host,APP);
    long ms=(System.nanoTime()-start)/1_000_000;
    assert expected.equals(result) : expected+" got "+result;
    assert host.bound==0;
    System.out.println(expected+" "+ms+"ms");
  }

  public static void main(String[] args) throws Exception {
    for (AvailabilityCase state : AvailabilityCase.values()) {
      Bridge.instance=state==AvailabilityCase.ACTIVE ? new Bridge() : null;
      producer(state);
      Main fake=new Main();
      fake.code=state.code;
      check(fake,state.result);
      Main paired=new Main();
      paired.service=new Availability();
      check(paired,state.result);
    }
    Main old=new Main();
    old.supported=false;
    check(old,"unsupported");
    Main changed=new Main();
    changed.trusted=false;
    check(changed,"changed");
    Main lost=new Main();
    lost.disconnect=true;
    check(lost,"disconnected");
    Main late=new Main();
    late.fault=true;
    check(late,"timeout");
    Messenger expired=late.address;
    late.fault=false;
    late.expired=expired;
    late.code=2;
    check(late,"setup_required");
    assert expired!=late.address;
    System.out.println("PASS STATUS_V1 both directions, paired peers and late reply isolation");
  }
}

class Main extends Context {
  int bound,code=1;
  boolean supported=true,trusted=true,disconnect,fault;
  Messenger address,expired;
  Availability service;
  Context getApplicationContext(){return this;}
  public PackageManager getPackageManager(){
    return new PackageManager(){
      public List<ResolveInfo> queryIntentServices(Intent i,int flags){
        assert StatusV1.ACTION.equals(i.action) && "dev.reach".equals(i.pkg);
        return supported ? super.queryIntentServices(i,flags) : List.of();
      }
    };
  }
  public boolean bindService(Intent i,ServiceConnection c,int flags){
    bound++;
    assert i.component.equals(StatusV1.APP.getComponent()) && bound==1;
    if(disconnect)c.onServiceDisconnected(i.component);
    else c.onServiceConnected(i.component,service!=null ? service.onBind(i) : StatusV1.receiver(q -> {
      assert q.what==StatusV1.QUERY && q.sendingUid==101 && q.replyTo!=null;
      address=q.replyTo;
      try {
        if(fault){
          Message wrong=Message.obtain(null,1,1,0);
          wrong.sendingUid=303;
          ((Handler)address.getBinder()).receive.test(wrong);
          address.send(Message.obtain(null,2,1,0));
        }else{
          if(expired!=null){
            // Deliver the previous query to the real plugin after its host channel expired.
            Message old=Message.obtain(null,StatusV1.QUERY);
            old.replyTo=expired;
            new Messenger(new Availability().onBind(i)).send(old);
          }
          address.send(Message.obtain(null,1,code,0));
        }
      }catch(RemoteException e){throw new AssertionError(e);}
      return true;
    }));
    return true;
  }
  public void unbindService(ServiceConnection c){bound--;}
}
class DeviceEntry {
  String getId(){return "reach";}
  ComponentName getComponent(){return new ComponentName("dev.reach","dev.reach.Availability");}
  long getFirstInstallTime(){throw new AssertionError();}
  long getRevision(){throw new AssertionError();}
  String getSigner(){throw new AssertionError();}
}
class DeviceEntries {
  static DeviceEntry trusted(Main host,String id){
    assert "reach".equals(id);
    return host.trusted?StatusV1.APP:null;
  }
}
