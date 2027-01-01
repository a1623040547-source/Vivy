"""Compile both unmodified STATUS_V1 peers. Only the Android transport and session are synthetic."""
from pathlib import Path
import hashlib
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

if not __debug__:
    raise SystemExit("Enable Python assertions")
here = Path(__file__).resolve().parent
root = here.parents[2]
phone = Path(sys.argv[1]).resolve() / 'phone/src/main'
android = '{http://schemas.android.com/apk/res/android}'
services = ET.parse(phone / 'AndroidManifest.xml').findall('application/service')
assert [s.get(android+'name') for s in services if any(
    a.get(android+'name') == 'app.vivy.action.STATUS_V1' for a in s.findall('intent-filter/action'))
    and s.get(android+'exported') == 'true' and s.get(android+'enabled') != 'false'] == ['.Availability']
sources = [root/'android/bridge/DeviceStatus.java', phone/'java/dev/reach/Availability.java', here/'StatusV1.java']
for source in sources:
    print(source.name, hashlib.sha256(source.read_bytes()).hexdigest()[:16], flush=True)

# Minimal Android signatures for a JVM-only contract test. No host code is extracted or rewritten.
stubs = {
'android.os': [
'interface IBinder {}',
'class RemoteException extends Exception {}',
'class Looper { public static Looper getMainLooper(){return new Looper();} }',
'''class Message {
 public int what,arg1,sendingUid;
 public Messenger replyTo;
 public static Message obtain(Handler h,int w){return obtain(h,w,0,0);}
 public static Message obtain(Handler h,int w,int a,int b){
   Message m=new Message();m.what=w;m.arg1=a;return m;
 }
}''',
'''class Handler implements IBinder {
 public final java.util.function.Predicate<Message> receive;
 public Handler(Looper looper,java.util.function.Predicate<Message> receive){this.receive=receive;}
}''',
'''class Messenger {
 private final Handler target;
 public Messenger(IBinder target){this.target=(Handler)target;}
 public IBinder getBinder(){return target;}
 public void send(Message m)throws RemoteException{
   m.sendingUid=m.replyTo==null?202:101;
   target.receive.test(m);
 }
}'''],
'android.content': [
'record ComponentName(String getPackageName,String name) {}',
'''class Intent {
 public String action,pkg;
 public ComponentName component;
 public Intent(String action){this.action=action;}
 public Intent setPackage(String p){pkg=p;return this;}
 public Intent setComponent(ComponentName c){component=c;return this;}
}''',
'''interface ServiceConnection {
 void onServiceConnected(ComponentName name,android.os.IBinder binder);
 void onServiceDisconnected(ComponentName name);
 void onNullBinding(ComponentName name);
 void onBindingDied(ComponentName name);
}''',
'''abstract class Context {
 public static final int BIND_AUTO_CREATE=1;
 public abstract android.content.pm.PackageManager getPackageManager();
 public abstract boolean bindService(Intent i,ServiceConnection c,int flags);
 public abstract void unbindService(ServiceConnection c);
}'''],
'android.content.pm': [
'class ServiceInfo {public String packageName="dev.reach",name="dev.reach.Availability";public boolean enabled=true,exported=true;}',
'class ResolveInfo {public ServiceInfo serviceInfo=new ServiceInfo();}',
'class PackageInfo {public long firstInstallTime;public long getLongVersionCode(){throw new AssertionError();}}',
'''class PackageManager {
 public static final int CERT_INPUT_SHA256=1;
 public static class NameNotFoundException extends Exception {}
 public PackageInfo getPackageInfo(String pkg,int flags){throw new AssertionError();}
 public boolean hasSigningCertificate(String pkg,byte[] sha,int flags){throw new AssertionError();}
 public int getPackageUid(String p,int flags){return p.equals("dev.reach")?202:-1;}
 public String getNameForUid(int uid){return uid==101?"app.vivy.android.dev":"other";}
 public java.util.List<ResolveInfo> queryIntentServices(android.content.Intent i,int flags){
   return java.util.List.of(new ResolveInfo());
 }
}'''],
'android.app': [
'''abstract class Service {
 public android.os.Looper getMainLooper(){return new android.os.Looper();}
 public android.content.pm.PackageManager getPackageManager(){return new android.content.pm.PackageManager();}
 public abstract android.os.IBinder onBind(android.content.Intent i);
}'''],
'dev.reach': [
'''class Bridge {
 public static Bridge instance;
 public Bridge local=this;
 public boolean activeFor(int uid){return uid==101;}
}''']}
with tempfile.TemporaryDirectory() as tmp:
    for package, classes in stubs.items():
        for body in classes:
            name = re.match(r"(?:abstract )?(?:class|interface|record) (\w+)", body)[1]
            path = Path(tmp, name+'.java')
            path.write_text('package '+package+';\npublic '+body+'\n')
            sources.append(path)
    subprocess.run(['javac','--release','17','-d',tmp,*sources],check=True)
    subprocess.run(['java','-ea','-cp',tmp,'app.vivy.android.StatusV1'],check=True,timeout=15)
