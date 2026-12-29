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
 public static void main(String[] args)throws Exception{
  new Mount().check("edited",false);new Mount().check("old",false);new Mount().check("edited",true);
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
