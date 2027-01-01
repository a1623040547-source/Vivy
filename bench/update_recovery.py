"""Exercise the Android foreground recovery methods with a deterministic main queue.
Run from the repository root with Python 3 and JDK 17. No APK, device or provider.
"""
from pathlib import Path
import subprocess
import tempfile

updates = Path('android/recovery/Updates.java').read_text()
journal = Path('android/recovery/UpgradeJournal.java').read_text()
def region(source, start, end):
    i = source.index(start)
    return source[i:source.index(end, i)]

source = '''package app.vivy.android;
import java.lang.ref.WeakReference;
import java.util.*;
class Updates {
 static final Queue<Runnable> queue = new ArrayDeque<>();
 static int writing=-1;
 static final Map<Integer,Intent> approvals=new LinkedHashMap<>();
 static void refreshProject(){}
 static class Intent {}
 static class Looper {static Looper getMainLooper(){return null;}}
 static class Handler {Handler(Looper unused){} void postDelayed(Runnable r,long delay){queue.add(r);}}
 static class Context {
  Context getPackageManager(){return this;}
  PackageInstaller getPackageInstaller(){return installer;}
 }
 static class PackageInstaller {
  SessionInfo info=new SessionInfo();
  int abandoned;
  static class SessionInfo {boolean isSealed(){return true;}}
  SessionInfo getSessionInfo(int id){return info;}
  void abandonSession(int id){abandoned++;}
 }
 static final PackageInstaller installer=new PackageInstaller();
 static class JSONObject {
  String state="confirming",status="Installing",owner="taskId";
  String optString(String key){return key.equals("status")?status:key.equals("taskId")?owner:key;}
  String getString(String key){return key.equals("state")?state:key;}
  int getInt(String key){return session;}
  long getLong(String key){return 2;}
  JSONObject getJSONObject(String key){return this;}
 }
 static class Versions {int code=1; Object db;}
 static class Main extends Context {
  JSONObject task=new JSONObject();
  Main builder=this,live=this,tasks=this,sessions=this;
  Versions versions=new Versions();
  Object pending,ready;
  String thread="thread",evidence;
  boolean busy;
  boolean isFinishing(){return false;}
  boolean isDestroyed(){return false;}
  String getPackageName(){return "target";}
  void clearCandidate(){} void loadActivities(int i,int j){} void changed(){}
  void refreshInstallations(){}
  void finishTask(String s){throw new AssertionError(s);}
 }
 static int session=7;
 static class TurnStore {static int seq(JSONObject t){return 1;}}
 static void progress(Main a,boolean b){} static void stopped(Main a){}
 static void showApproval(Main a){}
 static volatile WeakReference<Main> foreground=new WeakReference<>(null);
 WATCH
 PROGRESS
 static class UpgradeJournal {
  static final String KEY="upgrade";
  static JSONObject row=new JSONObject();
  static JSONObject read(Object db,String key){return row;}
  static void blocked(Main a,String s){throw new AssertionError();}
  static boolean status(Main a,int id,String next,String detail){
   if(!AppIdentity.acceptsInstallResult(session,id,row.state,next))return false;
   row.state=next; row.status="Paused"; return true;
  }
  static JSONObject ownerTask(Object db,String thread){return row;}
  REFRESH
 }
 static void tick(){Runnable r=queue.poll(); if(r!=null)r.run();}
 public static void main(String[] args){
  Main a=new Main();
  watch(a);
  assert a.busy;
  for(int i=0;i<5;i++)tick();
  assert a.busy && installer.abandoned==0;
  installer.info=null;
  tick();
  assert a.busy : "allow queued terminal callback";
  tick();
  assert !a.busy && UpgradeJournal.row.state.equals("interrupted") : "stuck after session disappeared";
  assert !UpgradeJournal.status(a,7,"installed","") : "late promotion";
  a=new Main();UpgradeJournal.row=new JSONObject();
  watch(a);
  assert UpgradeJournal.status(a,7,"cancelled","") : "late cancellation was lost";
  UpgradeJournal.refresh(a);tick();
  assert !a.busy && UpgradeJournal.row.state.equals("cancelled");
  a=new Main();UpgradeJournal.row=new JSONObject();
  installer.info=new PackageInstaller.SessionInfo();
  watch(a);unwatch(a);installer.info=null;tick();tick();
  assert UpgradeJournal.row.state.equals("confirming") : "background mutation";
  watch(a);session++;tick();tick();
  assert UpgradeJournal.row.state.equals("confirming") : "different session";
  watch(a);a.task.owner="replacement";tick();tick();
  assert UpgradeJournal.row.state.equals("confirming") : "different task";
  a=new Main();UpgradeJournal.row=new JSONObject();
  watch(a);a.thread="other";tick();
  assert queue.isEmpty() && a.evidence==null : "stale observer paused another conversation";
  a=new Main();UpgradeJournal.row=new JSONObject();
  UpgradeJournal.row.state="submitted";
  watch(a);installer.info=new PackageInstaller.SessionInfo();tick();
  assert a.busy && installer.abandoned==0 : "transient missing session";
  unwatch(a);tick();
  UpgradeJournal.row.state="approval";
  watch(a);
  assert installer.abandoned==1 && !a.busy : "lost approval must not be relaunched";
  a=new Main();UpgradeJournal.row=new JSONObject();
  UpgradeJournal.row.state="approval";
  approvals.put(session,new Intent());
  watch(a);
  assert installer.abandoned==1 && a.busy && queue.isEmpty() : "live approval";
  a=new Main();UpgradeJournal.row=new JSONObject();
  a.versions.code=2;
  watch(a);
  assert !a.busy && queue.isEmpty() : "successor owns verification";
  System.out.println("PASS sealed, missing after return, delayed callback, pause, conversation switch, replacement session, lost approval");
 }
}
'''
source = source.replace('WATCH',region(updates,'  static void watch(', '  private static void complete('))
source = source.replace('PROGRESS',region(updates,'  static boolean inProgress(', '  private static void submit('))
source = source.replace('REFRESH',region(journal,'  static void refresh(', '  // A user can install'))
with tempfile.TemporaryDirectory() as out:
    path = Path(out, 'Updates.java')
    path.write_text(source)
    subprocess.run(['javac','-d',out,'android/compiler/AppIdentity.java','android/recovery/InstallObservation.java',
                    'android/recovery/ProjectReceiptWatch.java','bench/ProjectReceiptWatchTest.java','bench/InstallObservationTest.java',path],check=True)
    subprocess.run(['java','-ea','-cp',out,'app.vivy.android.Updates'],check=True)

    subprocess.run(['java','-ea','-cp',out,'app.vivy.android.InstallObservationTest',
                    str(Path(out, 'journal'))],check=True)
    subprocess.run(['java','-ea','-cp',out,'app.vivy.android.ProjectReceiptWatchTest'],check=True)
