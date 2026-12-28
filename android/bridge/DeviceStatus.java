package app.vivy.android;

import android.content.*;
import android.content.pm.*;
import android.os.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

// One bounded, read-only request. No user input, credential, file or reusable grant.
final class DeviceStatus {
  // Final platform identity check after worker resolution. Never scan the
  // catalog or read the pin file on the main looper.
  static boolean sameInstallation(Main host,DeviceEntry entry) throws PackageManager.NameNotFoundException {
    PackageInfo current=host.getPackageManager().getPackageInfo(entry.getComponent().getPackageName(),0);
    if(current.firstInstallTime!=entry.getFirstInstallTime() ||
        current.getLongVersionCode()!=entry.getRevision())return false;
    byte[] sha=new byte[32];
    for(int i=0;i<sha.length;i++)
      sha[i]=(byte)Integer.parseInt(entry.getSigner().substring(i*2,i*2+2),16);
    return host.getPackageManager().hasSigningCertificate(entry.getComponent().getPackageName(),
        sha,PackageManager.CERT_INPUT_SHA256);
  }
  static String query(Main host, DeviceEntry app) {
    Context context=host.getApplicationContext();
    String pkg=app.getComponent().getPackageName();
    Intent request=new Intent("app.vivy.action.STATUS_V1").setPackage(pkg);
    boolean bound=false;
    CompletableFuture<String> result=new CompletableFuture<>();
    AtomicBoolean sent=new AtomicBoolean();
    ServiceConnection connection=new ServiceConnection(){
      public void onServiceConnected(ComponentName name,IBinder binder){
        if(!sent.compareAndSet(false,true) || result.isDone())return;
        try{
          int uid=context.getPackageManager().getPackageUid(pkg,0);
          Message query=Message.obtain(null,1);
          query.replyTo=new Messenger(new Handler(Looper.getMainLooper(), response->{
            if(response.sendingUid==uid && response.what==1)
              result.complete(switch(response.arg1){case 1->"ready";case 2->"setup_required";default->"unavailable";});
            return true;
          }));
          new Messenger(binder).send(query);
        }catch(Exception ignored){result.complete("unavailable");}
      }
      public void onServiceDisconnected(ComponentName name){result.complete("disconnected");}
      public void onNullBinding(ComponentName name){result.complete("unsupported");}
      public void onBindingDied(ComponentName name){result.complete("disconnected");}
    };
    try {
      var services=context.getPackageManager().queryIntentServices(request,0);
      if(services.size()!=1)return "unsupported";
      ServiceInfo service=services.get(0).serviceInfo;
      if(!pkg.equals(service.packageName)||!service.exported||!service.enabled)return "unsupported";
      request.setComponent(new ComponentName(pkg,service.name));
      bound=context.bindService(request,connection,Context.BIND_AUTO_CREATE);
      if(!bound)return "unavailable";
      String state=result.get(3,TimeUnit.SECONDS);
      return app.equals(DeviceEntries.trusted(host,app.getId()))?state:"changed";
    } catch(InterruptedException stop) {
      Thread.currentThread().interrupt();
      return "interrupted";
    } catch(TimeoutException timeout){return "timeout";}
    catch(Exception unavailable){return "unavailable";}
    finally{
      result.cancel(false);
      if(bound)try{context.unbindService(connection);}catch(IllegalArgumentException alreadyGone){}
    }
  }
}
