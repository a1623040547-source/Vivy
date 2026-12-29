"""Run the production recovery transaction with Android SQLite and a fake source store.
Usage: python3 bench/recovery_mount.py emulator-PORT. No app data is opened.
"""
from pathlib import Path
import os, subprocess, sys, tempfile
serial = sys.argv[1]
if not serial.startswith('emulator-') or not serial[9:].isdigit():
    raise ValueError('Use a test emulator')
sdk = Path(os.environ['ANDROID_HOME'])
source = Path('android/recovery/Versions.java').read_text()
methods = source[source.index('  String get(String k,'):source.index('  void restore(long target)')]
turns = Path('android/kernel/TurnStore.java').read_text()
methods += turns[turns.index('  static int seq('):turns.index('  private static JSONObject continuation(')]
methods += turns[turns.index('  static void rebind('):turns.index('  // Called in the seed transaction.')].replace('Versions v','Mount v')
java = '''import android.database.*;
import android.database.sqlite.*;
import java.io.*;
import org.json.*;
class Mount {
 SQLiteDatabase db=SQLiteDatabase.create(null);
 long id=1, code=953;
 String seed="{\\"runtime\\":2}", seedId="2", session,liveRevision;
 JSONObject live,data,trial,draft;
 boolean local(String k){return false;}
 static class EnvironmentStore {
  static final String PREFIX="rev:";
  String ref(long id){return id==1?"old":"installed";}
  String commit(JSONObject src,String parent,String name){return "installed";}
  JSONObject read(String key)throws Exception{return new JSONObject().put("rev",key);}
  static JSONObject copy(JSONObject o)throws Exception{return new JSONObject(o.toString());}
  static boolean same(JSONObject a,JSONObject b){return a.toString().equals(b.toString());}
 }
 EnvironmentStore store=new EnvironmentStore();
''' + methods + '''
 void check(String key, boolean fail)throws Exception {
  db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY,v TEXT)");
  db.execSQL("CREATE TABLE versions(id INTEGER PRIMARY KEY,parent,title,source,data,evidence,created)");
  db.execSQL("INSERT INTO versions(id,data) VALUES (1,'{\\"marker\\":42}')");
  put("active","1");put("draft","rev:"+key);put("unfinished","owner");load();
  if(fail) db.execSQL("CREATE TRIGGER interrupt BEFORE INSERT ON kv WHEN NEW.v='2' BEGIN SELECT RAISE(ABORT,'fixture'); END");
  try{recoverInstalled();if(fail)throw new AssertionError();}
  catch(SQLiteException x){if(!fail)throw x;}
  load();
  if(id!=(fail?1:2)||data.getInt("marker")!=42||!get("unfinished","").equals("owner")
    ||!live.getString("rev").equals(fail?"old":"installed")
    ||!draft.getString("rev").equals(fail||!key.equals("old")?key:"installed"))throw new AssertionError();
  db.close();
 }
 static class AppIdentity {static final String VIVY="fixture";}
 void rebindTest()throws Exception{
  id=2;
  db.execSQL("CREATE TABLE turn_runs(thread TEXT,job TEXT,base INTEGER,head TEXT,context TEXT,branch TEXT)");
  db.execSQL("CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT)");
  db.execSQL("CREATE TABLE chat_state(thread TEXT,k TEXT,v TEXT)");
  String[] cases={"clean","edited","otherJob","otherBase","branch","unrelated","project"};
  for(String thread:cases){
   JSONObject job=new JSONObject().put("historyEnd",0).put("thread",thread).put("taskId","a").put("base",1).put("status","Provider failed").put("requirement","review");
   if(thread.equals("project"))job.put("projectId","other");
   db.execSQL("INSERT INTO turns VALUES(?,1,'user',?)",new Object[]{thread,thread.equals("unrelated")?"different":"review"});
   db.execSQL("INSERT INTO turn_runs VALUES(?,'a',1,'old',?,?)",new Object[]{thread,job.toString(),thread.equals("branch")?"branch":null});
   if(thread.equals("otherJob"))job.put("taskId","b");
   if(thread.equals("otherBase"))job.put("base",3);
   db.execSQL("INSERT INTO chat_state VALUES(?,'task',?)",new Object[]{thread,job.toString()});
   db.execSQL("INSERT INTO chat_state VALUES(?,'draft',?)",new Object[]{thread,thread.equals("edited")?"rev:edited":"rev:old"});
  }
  rebind(this);id=3;rebind(this);
  for(String thread:cases)try(Cursor c=db.rawQuery("SELECT v FROM chat_state WHERE thread=? AND k='draft'",new String[]{thread})){
   if(thread.equals("clean")){
    if(c.moveToFirst())throw new AssertionError("stale pointer after a second upgrade");
    continue;
   }
   String expected=thread.equals("edited")?"rev:edited":"rev:old";
   if(!c.moveToFirst()||!expected.equals(c.getString(0)))throw new AssertionError(thread);
  }
  db.close();
  System.out.println("PASS seven simultaneous checkouts including unrelated job, changed draft and second rebind");
 }
 public static void main(String[] args)throws Exception{
  new Mount().rebindTest();new Mount().check("edited",false);new Mount().check("old",false);new Mount().check("edited",true);
  System.out.println("PASS edited, clean and interrupted");
 }
}'''
with tempfile.TemporaryDirectory() as d:
    p = Path(d)
    (p/'Mount.java').write_text(java)
    subprocess.run(['javac','-cp',sdk/'platforms/android-35/android.jar',p/'Mount.java'],check=True)
    subprocess.run([sdk/'build-tools/35.0.0/d8','--min-api','28','--output',p/'mount.zip',*p.glob('*.class')],check=True)
    adb=['adb','-s',serial]
    remote='/data/local/tmp/'+p.name+'.zip'
    subprocess.run(adb+['push',p/'mount.zip',remote],check=True)
    try:
        subprocess.run(adb+['shell','CLASSPATH='+remote,'app_process','/system/bin','Mount'],check=True)
    finally:
        subprocess.run(adb+['shell','rm',remote],check=True)
