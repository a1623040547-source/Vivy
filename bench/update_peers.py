"""Run the seed migration and queue SQL against a persistent two-chat database.
Usage: python3 bench/update_peers.py /path/to/org.json.jar (JDK 17 and Node).
Set KOTLINC to also exercise the Kotlin room return address.
The shim supplies Cursor and excludes Android receipt/UI sinks. No PackageInstaller or model.
"""
from pathlib import Path
import json, os, re, sqlite3, subprocess, sys, tempfile

kernel = Path(__file__).resolve().parents[1] / "android/kernel"
store = (kernel / "TurnStore.java").read_text()
schedules = (kernel / "Schedules.kt").read_text()
queue = (kernel / "TaskQueue.kt").read_text()
requests = (kernel / "ChatRequests.java").read_text()


def region(start, end, text=store):
    i = text.index(start)
    return text[i:text.index(end, i)]


receipts = (kernel.parent/"recovery/InstallReceipts.java").read_text()
journal = (kernel.parent/"recovery/UpgradeJournal.java").read_text()
identity = (kernel.parent/"compiler/AppIdentity.java").read_text()
draft = (kernel.parent/"mobile/DraftExport.java").read_text()


source = """
import java.util.*;
import org.json.*;
class Migration {
  static class Cursor implements AutoCloseable {
    JSONArray rows;
    int at=-1;
    Cursor(JSONArray rows){this.rows=rows;}
    boolean moveToFirst(){at=0;return rows.length()>0;}
    boolean moveToNext(){return ++at<rows.length();}
    String getString(int idx){return rows.getJSONArray(at).getString(idx);}
    boolean isNull(int idx){return rows.getJSONArray(at).isNull(idx);}
    long getLong(int idx){return rows.getJSONArray(at).optLong(idx);}
    public void close(){}
  }
  static class SQLiteDatabase {
    Scanner input=new Scanner(System.in);
    Cursor rawQuery(String sql,Object[] args) {
      System.out.println(new JSONArray().put(sql).put(args==null?new JSONArray():new JSONArray(args)));
      return new Cursor(new JSONArray(input.nextLine()));
    }
    void execSQL(String sql,Object[] args){rawQuery(sql,args);}
  }
  static class Gateway {
    static String hash(byte[] bytes) {return Base64.getEncoder().encodeToString(bytes);}
    String modelRevision(){return "original";}
  }
  static class Host {
    Versions versions=new Versions();
    Gateway gateway=new Gateway();
    JSONObject task;
    String thread="B";
  }
  Host a=new Host();
""" + requests[requests.index("  private String waitId()"):requests.index("  String recreation()")] + """
  static class Versions {
    void put(String key,String value){db.execSQL("INSERT OR REPLACE INTO kv VALUES(?,?)",new Object[]{key,value});}
    long code=701;
    long id=102;
    SQLiteDatabase db=new SQLiteDatabase();
    String get(String key,String fallback) {
      Cursor c=db.rawQuery("SELECT v FROM kv WHERE k=?",new Object[]{key});
      return c.moveToFirst()?c.getString(0):fallback;
    }
  }
  static class InstallReceipts {
""" + region("  static void save(", "  static JSONObject read(Main", receipts) + """
  }
  static class AppIdentity {
    static final String VIVY="test", LABEL="Vivy";
""" + region("  static boolean acceptsInstallResult(", "  static boolean canResume(", identity) + """
  }
  static class DraftExport {
""" + region("  static JSONObject stoppedImport(", "  // Keep established", draft) + """
  }
  static class Context { String getPackageName(){return "test";} }
  static class Main extends Context {JSONObject task; String thread;}
  static final String KEY="upgrade";
""" + region("  private static boolean retainImport(", "  // The installer", journal) + """
  static boolean callback(SQLiteDatabase db,int session,String state) throws Exception {
    Context context=new Context();
    String detail="test";
""" + region("        JSONObject journal = read(db, KEY);", "        TurnStore.status(db,",journal) + """
    return true;
  }
  public static void main(String[] args) throws Exception {
    Migration m=new Migration();
    Versions v=m.a.versions;
    if(args.length>1) {
      if(callback(v.db,18,args[1]) || !callback(v.db,17,args[1]) || callback(v.db,17,args[1]))
        throw new AssertionError("expected exactly one accepted callback");
      return;
    }
    if(args.length>0) externalUpdate(v,101,700); else upgradePeers(v,101);
    Cursor c=v.db.rawQuery("SELECT v FROM chat_state WHERE thread='B' AND k='task'",new Object[]{});
    c.moveToFirst();
    m.a.task=new JSONObject(c.getString(0));
    String key=m.waitId();
    if(key.isEmpty())throw new AssertionError();
    m.a.thread="A";
    if(m.waitId().equals(key))throw new AssertionError("crossed chat");
    m.a.thread="B";
    m.a.task.remove("waitBuild"); m.a.task.remove("waitBase");
    if(m.waitId().equals(key))throw new AssertionError("new seed must not issue the old key");
    v.code=700; v.id=101;
    if(!m.waitId().equals(key))throw new AssertionError("lost parked provider proof");
  }
""" + region("  static int seq(", "  static boolean pausedUpdate(") + region(
    "  static void upgradePeers(", "  static JSONObject restore(") + "}"


def migrate(db,*mode):
    with subprocess.Popen(["java","-cp",os.pathsep.join([sys.argv[1],tmp]),"Migration",*mode], text=True,
                          stdin=subprocess.PIPE,stdout=subprocess.PIPE) as p:
        for line in p.stdout:
            sql, args = json.loads(line)
            print(json.dumps(db.execute(sql,args).fetchall()),file=p.stdin,flush=True)
        assert p.wait()==0


def sql(text, prefix):
    return next(x for x in re.findall(r'"([^"\n]+)"',text) if x.startswith(prefix))


with tempfile.TemporaryDirectory() as tmp:
    test=Path(tmp,"Migration.java")
    test.write_text(source)
    subprocess.run(["javac","-cp",sys.argv[1],"-d",tmp,str(test),str(kernel/"SkillDelivery.java"),
                    str(Path(__file__).with_name("SkillDeliveryTest.java"))],check=True)
    path=Path(tmp,"versions")
    db=sqlite3.connect(path)
    db.executescript("""
        CREATE TABLE kv(k TEXT PRIMARY KEY,v TEXT);
        CREATE TABLE chat_state(thread TEXT,k TEXT,v TEXT,PRIMARY KEY(thread,k));
        CREATE TABLE chats(id TEXT PRIMARY KEY);
        CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT,PRIMARY KEY(thread,seq));
    """)
    # Exercise journal decisions and durable per-thread receipts in one SQLite
    # transaction. The foreground can have the same task ID or the same draft ref.
    db.executescript("""
        CREATE TABLE install_receipts(thread TEXT,job TEXT,body TEXT,PRIMARY KEY(thread,job));
        CREATE TABLE pending_work(thread TEXT,job TEXT,base INTEGER,data TEXT,PRIMARY KEY(thread,job));
        CREATE TABLE work_refs(thread TEXT,job TEXT,revision TEXT,PRIMARY KEY(thread,job));
    """)
    for current,origin,owned,other,state,want in [
        ("B","A",None,None,"installed","Installing"),
        ("B","A","rev:one","rev:two","cancelled","Draft saved"),
        ("B","A",None,"rev:one","failed","Paused"),
        ("B","A","rev:stale","rev:one","interrupted","Paused"),
        ("A","A","rev:one",None,"failed","Draft saved"),
        (None,"initial","rev:one",None,"cancelled","Draft saved"),
    ]:
        parked=current=="B"
        task=dict(thread=origin,taskId="install",status="Installing",manual=True,base=101,
                  requirement="Import",skillImport=dict(draftRef="rev:one"))
        record=dict(task=task,taskId="install",target="test",version=701,session=17,state="confirming")
        values={"active":"101","upgrade":json.dumps(record),"task":json.dumps(dict(task,thread=current or origin))}
        if current:
            values["context.id"]=current
        active_draft=other if parked else owned
        if active_draft:
            values["draft"]=active_draft
        db.executemany("INSERT INTO kv VALUES(?,?)",values.items())
        if parked:
            db.execute("INSERT INTO chat_state VALUES('A','task',?)",(json.dumps(task),))
            db.execute("INSERT INTO chat_state VALUES('A','chat.status','Installing')")
            if owned:
                db.execute("INSERT INTO chat_state VALUES('A','draft',?)",(owned,))
        db.execute("INSERT INTO install_receipts VALUES('B','install','peer')")
        db.execute("INSERT INTO install_receipts VALUES(?, 'install','previous')",(origin,))
        db.execute("INSERT INTO install_receipts VALUES(?, 'later','queued')",(origin,))
        migrate(db,"callback",state)
        rows=db.execute("SELECT thread,job,body FROM install_receipts ORDER BY rowid").fetchall()
        assert len(rows)==3 and rows[0]==("B","install","peer") and rows[2]==(origin,"later","queued")
        assert rows[1][:2]==(origin,"install")
        item=json.loads(rows[1][2])
        assert item["status"]==want and item["state"]==state and item["build"]==701
        assert item["installed"]==(state=="installed") and not item["verified"]
        kv=dict(db.execute("SELECT k,v FROM kv"))
        saved=dict(db.execute("SELECT k,v FROM chat_state WHERE thread='A'"))
        if parked:
            assert kv["task"]==values["task"] and kv.get("draft")==other
            assert saved["chat.status"]==want and saved.get("draft")==owned
        assert json.loads((saved if parked else kv)["task"])["status"]==want
        assert json.loads(kv["upgrade"])["state"]==state
        expected=[(origin,"install","one")] if want=="Draft saved" else []
        assert db.execute("SELECT * FROM work_refs").fetchall()==expected
        assert db.execute("SELECT thread,job FROM pending_work").fetchall()==[r[:2] for r in expected]
        db.rollback()
    print("PASS late installer result, preserved receipt order, mounted/parked/initial drafts, sibling isolation and replay")

    db.execute(sql(queue,"CREATE TABLE IF NOT EXISTS task_queue"))
    owner=dict(thread="A",taskId="install",status="Installing")
    for key,data in [("context.id","A"),("task",json.dumps(owner)),("upgrade",json.dumps(
            dict(task=owner,base=101,previousBuild=700)))]:
        db.execute("INSERT INTO kv VALUES(?,?)",(key,data))
    for thread,extra in [("B",dict(projectId="independent")),("C",dict(userStopped=True)),
                         ("D",dict(inFlightOp="charge")),("E",{}),("F",dict(status="Answered")),
                         ("G",dict(sentMedia=True)),("H",dict(requirement="stale"))]:
        t=dict(thread=thread,taskId="job"+thread,status="Running",historyEnd=0,
               requirement="work",base=101,steps=3,checkpoint=dict(goal="work"))
        t.update(extra)
        db.execute("INSERT INTO chats VALUES(?)",(thread,))
        db.execute("INSERT INTO turns VALUES(?,1,'user','work')",(thread,))
        db.execute("INSERT INTO chat_state VALUES(?,'task',?)",(thread,json.dumps(t)))
        db.execute("INSERT INTO chat_state VALUES(?,'chat.status',?)",(thread,t["status"]))
    db.execute("INSERT INTO chat_state VALUES('E','draft','rev:work')")
    for thread in "BF":
        db.execute("INSERT INTO task_queue VALUES(?,?,0,'next',?,?,0,'','profile')",
                   ("q"+thread,thread,"target"+thread,"job"+thread))
    db.commit()
    active=dict(thread="A",taskId="active",status="Running",historyEnd=0,
                requirement="ongoing",base=101,checkpoint=dict(goal="ongoing",results=["old"]))
    db.execute("DELETE FROM kv WHERE k='upgrade'")
    db.execute("UPDATE kv SET v=? WHERE k='task'", (json.dumps(active),))
    db.execute("INSERT INTO turns VALUES('A',1,'user','ongoing')")
    # Drive the real Kotlin callback's helper and JS receipt serializer through
    # the same SQLite package migration. B must stay independently eligible.
    root=kernel.parents[1]
    spec=json.loads((root/"application/skills/skill_creator/skill.json").read_text())["actionSpecs"]["run_routine"]
    js=(root/"application/intelligence/skills.js").read_text()
    script=region("function receiptValue(", "function skillObservation(",js) + """
    const session={state:{}},skillSpec=()=>JSON.parse(process.argv[1]);
    console.log(JSON.stringify(skillReceipt("skill_creator","run_routine",
      {ok:true,verified:true,proof:"a".repeat(64),revision:"b".repeat(64),status:"executed"})));
    """
    params=json.dumps(spec)
    reply=subprocess.check_output(["node","-e",script,params],text=True)
    staged=json.loads(subprocess.check_output(["java","-cp",os.pathsep.join([sys.argv[1],tmp]),
        "app.vivy.android.SkillDeliveryTest",params,reply],text=True))
    staged.update(base=101,historyEnd=0,requirement="ongoing")
    for phase in ("dispatch","written","receipt","checkpoint"):
        db.execute("SAVEPOINT effect")
        task=json.loads(json.dumps(staged))
        call=task["skillCall"]
        if phase in ("dispatch","written"):
            task.update(inFlightOp=call["operation"],checkpoint=active["checkpoint"])
            call.update(phase="started",ended=False)
        if phase!="receipt":
            del call["outbox"]
        db.execute("UPDATE kv SET v=? WHERE k='task'",(json.dumps(task),))
        migrate(db,"external")
        moved=json.loads(db.execute("SELECT v FROM kv WHERE k='task'").fetchone()[0])
        assert moved["base"]==(101 if phase in ("dispatch","written") else 102)
        assert moved["skillCall"]==call
        assert db.execute("SELECT v FROM chat_state WHERE thread='B' AND k='update.visit'").fetchone()==("jobB",)
        db.execute("ROLLBACK TO effect")
        db.execute("RELEASE effect")
    print("PASS effect guard, receipt outbox, JS checkpoint, sibling, late and conflicting outputs")
    migrate(db,"external")
    moved=json.loads(db.execute("SELECT v FROM kv WHERE k='task'").fetchone()[0])
    assert (moved["base"],moved["waitBuild"],moved["waitBase"])==(102,700,101)
    assert moved["checkpoint"]==dict(goal="ongoing")
    assert set(db.execute("SELECT thread FROM chat_state WHERE k='update.visit'"))=={("B",),("F",)}
    db.rollback()
    migrate(db)
    db.rollback()  # process lost before committing the packaged seed
    assert not db.execute(sql(schedules,"SELECT m.thread FROM chat_state")).fetchall()
    with db:
        migrate(db)
    db.close()
    db=sqlite3.connect(path)
    assert json.loads(db.execute("SELECT v FROM kv WHERE k='task'").fetchone()[0])==owner
    assert db.execute(sql(schedules,"SELECT m.thread FROM chat_state")).fetchone()==("B",)
    assert set(db.execute("SELECT thread,v FROM chat_state WHERE k='update.visit'"))=={("B","jobB"),("F","jobF")}
    b=json.loads(db.execute("SELECT v FROM chat_state WHERE thread='B' AND k='task'").fetchone()[0])
    assert (b["base"],b["waitBuild"],b["waitBase"],b["steps"],b["projectId"])==(102,700,101,3,"independent")
    assert db.execute("SELECT * FROM turns WHERE thread='B'").fetchall()==[("B",1,"user","work")]
    assert db.execute("SELECT id,thread,predecessor FROM task_queue ORDER BY id").fetchall()==[
        ("qB","B","jobB"),("qF","F","jobF")]
    assert db.execute("SELECT v FROM chat_state WHERE thread='E' AND k='draft'").fetchone()==("rev:work",)
    db.close()
    print("PASS replacement rollback, reopen, owner isolation, pending model, completed peer, queues and exclusions")

    # F has a completed predecessor. Exercise the claim SQL used within
    # Sessions.append, including an interrupted transaction and a late retry.
    db=sqlite3.connect(path)
    attachments=re.sub(r'"\s*\+\s*"', '', (kernel.parent/'app/Attachments.kt').read_text())
    for stmt in ("CREATE TABLE IF NOT EXISTS queue_files","CREATE TRIGGER IF NOT EXISTS queue_cleanup"):
        db.execute(sql(queue,stmt))
    for stmt in ("CREATE TABLE IF NOT EXISTS imports","CREATE TABLE IF NOT EXISTS chat_attachments"):
        db.execute(sql(attachments,stmt))
    db.execute("INSERT INTO task_queue VALUES('later','F',1,'later','targetF','jobF',0,'','profile')")
    db.execute("INSERT INTO queue_files VALUES('qF','F',0,'digest','fixture','note','text',NULL)")
    db.commit()

    def claim(seq):
        db.execute("INSERT INTO turns VALUES('F',?,'user','next')",(seq,))
        for stmt in ("INSERT INTO imports SELECT","INSERT INTO chat_attachments SELECT"):
            db.execute(sql(queue,stmt),(seq,"qF","F"))
        where=sql(queue[queue.index('    fun claim('):],"id=? AND thread=?")
        if db.execute("DELETE FROM task_queue WHERE "+where,("qF","F")).rowcount!=1:
            return False
        db.execute(sql(queue,"UPDATE task_queue SET predecessor="),("qF","F"))
        return True

    assert claim(2)
    db.close()  # no commit
    db=sqlite3.connect(path)
    assert db.execute("SELECT id FROM queue_files").fetchall()==[("qF",)]
    assert claim(2)
    db.commit()
    assert not claim(3)
    db.rollback()
    assert db.execute("SELECT thread,seq FROM turns WHERE body='next'").fetchall()==[("F",2)]
    assert db.execute("SELECT thread,seq,sha FROM imports").fetchall()==[("F",2,"digest")]
    assert db.execute("SELECT thread,seq,name FROM chat_attachments").fetchall()==[("F",2,"note")]
    assert not db.execute("SELECT id FROM queue_files").fetchall()
    assert db.execute("SELECT id,predecessor FROM task_queue ORDER BY id").fetchall()==[("later","qF"),("qB","jobB")]
    db.close()
    print("PASS claim rollback and reopen, single receipt and attachment, next predecessor, sibling isolation")

# Preserve the original JDK-only invocation. On Kotlin builds compile the actual
# destination policy against an in-memory preference store and an open recorder.
if os.getenv("KOTLINC"):
    destination=(kernel.parent/"app/UpgradeDestination.kt").read_text()
    fixture=re.sub(r"^import android\.content\..*$","",destination,flags=re.M)+"""
object Context { const val MODE_PRIVATE=0 }
object Intent { const val ACTION_MAIN="main"; const val FLAG_ACTIVITY_CLEAR_TASK=0x8000; const val FLAG_ACTIVITY_NEW_TASK=0x10000000 }
object SessionLog { fun id(key:String)=key }
object RoomOutcome { fun openApplication(a:Main,id:String):Boolean{
    a.attempts++
    if(!a.ready)return false
    a.opened.add(id)
    a.onOpen?.invoke()
    return true
} }
class Pref {
    var value:String?=null
    fun edit()=this
    fun getString(k:String,d:String?)=value
    fun putString(k:String,v:String?)=also{value=v}
    fun remove(k:String)=also{value=null}
    fun apply(){}
}
class Main(val pref:Pref,var code:Long) {
    val versions=this; val live=this; val pages=this; val space=this; val intent=this
    val top get()=this
    var applicationId:String?="ophelia"; var thread="A"; var project="studio"
    var trial=false; var active=false; var isShowing=true; var visible=true
    var recoveryThread:String?=null; var action:String?=Intent.ACTION_MAIN
    var flags=0; var data:String?=null; var clipData:String?=null; var extras:String?=null
    var ready=true; var attempts=0; var retry:(()->Unit)?=null; var onOpen:(()->Unit)?=null
    fun retryRoomReturn(block:()->Unit){retry=block}
    val opened=mutableListOf<String>()
    fun visible()=visible
    fun permissionWindow()=this
    fun currentProject()=project
    fun getSharedPreferences(name:String,mode:Int)=pref
    fun startupEvent(kind:String,status:String){check(!ready && attempts==2 && status=="error")}
}
fun main(){
    for(test in listOf("upgrade","same","older","thread","project","explicit","trial","active","share","hidden","system","plain","data","clip","extras")){
        val p=Pref()
        UpgradeDestination.pause(Main(p,700).apply{active=true; isShowing=test!="hidden"})
        val next=Main(p,701)
        when(test){
            "same"->next.code=700
            "older"->next.code=699
            "thread"->next.thread="B"
            "project"->next.project="other"
            "trial"->next.trial=true
            "active"->{next.active=true;next.applicationId=null}
            "share"->next.action="send"
            "plain"->next.action=null
            "system","data","clip","extras"->{
                next.action=null
                next.flags=0x10008000
                if(test=="data")next.data="link"
                if(test=="clip")next.clipData="share"
                if(test=="extras")next.extras="task"
            }
        }
        next.visible=false
        UpgradeDestination.resume(next,false)
        check(next.opened.isEmpty())
        next.visible=true
        UpgradeDestination.resume(next,test=="explicit")
        check(next.opened==if(test=="upgrade" || test=="system")listOf("ophelia") else emptyList<String>()){test}
        val again=Main(p,702)
        UpgradeDestination.resume(again,false)
        check(again.opened.isEmpty()){test}
    }
    for(role in listOf("ophelia","matsumoto")) {
        for(scenario in listOf("foreground","repeat","direct","paused","old_job","other_thread","other_project","exit","share","outcome","trial","hidden","upgrade")){
            val p=Pref()
            val from=Main(p,700).apply{active=true;applicationId=role}
            UpgradeDestination.pageChanged(from)
            val next=Main(p,700)
            when(scenario){
                "direct"->{next.action=null;next.flags=Intent.FLAG_ACTIVITY_NEW_TASK}
                "paused"->UpgradeDestination.pause(from)
                "old_job"->{from.active=false;UpgradeDestination.pageChanged(from);from.active=true;from.recoveryThread="job";UpgradeDestination.pageChanged(from)}
                "other_thread"->next.thread="B"
                "other_project"->next.project="other"
                "exit"->{from.active=false;UpgradeDestination.pageChanged(from)}
                "share"->next.clipData="payload"
                "trial"->next.trial=true
                "hidden"->{from.isShowing=false;UpgradeDestination.pageChanged(from)}
                "upgrade"->{UpgradeDestination.pause(from);next.code=701}
                "repeat"->next.onOpen={next.active=true;next.applicationId=role;UpgradeDestination.pageChanged(next)}
            }
            UpgradeDestination.resume(next,scenario=="outcome")
            val expected=scenario in setOf("foreground","repeat","direct","upgrade")
            check(next.opened==if(expected)listOf(role) else emptyList<String>()){role+"/"+scenario}
            val again=Main(p,next.code)
            UpgradeDestination.resume(again,false)
            check(again.opened==if(scenario=="repeat")listOf(role) else emptyList<String>()){role+"/reopen/"+scenario}
        }
    }
    println("PASS interrupted foreground, direct restart, background job, explicit exit and paused upgrade")
    for (role in listOf("ophelia","matsumoto")) {
        val p=Pref()
        val current=Main(p,700).apply{active=true;applicationId=role;visible=false}
        UpgradeDestination.pageChanged(current)
        check(p.value==null)
        current.visible=true
        UpgradeDestination.resume(current,false)
        check(p.value!=null && current.opened.isEmpty())
        UpgradeDestination.pageChanged(current)
        check(p.value!=null)
        UpgradeDestination.resume(current,false)
        current.visible=false
        current.active=false
        UpgradeDestination.pageChanged(current)
        val fresh=Main(p,701)
        UpgradeDestination.resume(fresh,false)
        check(fresh.opened==listOf(role))
        current.visible=true
        current.active=true
        UpgradeDestination.pageChanged(current)
        current.active=false
        UpgradeDestination.pageChanged(current)
        check(p.value==null)
    }
    for(case in listOf("later","switch","dismiss","other","unavailable","fresh")) {
        val p=Pref()
        UpgradeDestination.pause(Main(p,700).apply{active=true})
        val a=Main(p,701).apply{ready=false}
        UpgradeDestination.resume(a,false)
        check(a.attempts==1 && p.value!=null)
        val action=checkNotNull(a.retry)
        a.retry=null
        a.ready=case!="unavailable"
        when(case){
            "switch"->{a.active=true;a.applicationId="matsumoto";UpgradeDestination.pageChanged(a)}
            "dismiss"->UpgradeDestination.pageChanged(a)
            "other"->a.thread="B"
            "fresh"->a.onOpen={a.active=true;UpgradeDestination.pageChanged(a)}
        }
        action()
        check(a.retry==null)
        check(a.opened==if(case in listOf("later","fresh"))listOf("ophelia") else emptyList<String>()){case}
        check((p.value!=null)==(case in listOf("switch","fresh"))){case}
    }
    println("PASS destination bounded retry, route replacement, omission and fresh address preservation")
    println("PASS destination one-shot upgrade, delayed visibility, identity and explicit route precedence")
}
"""
    with tempfile.TemporaryDirectory() as tmp:
        jar=str(Path(sys.argv[1]).resolve())
        Path(tmp,"Return.kt").write_text(fixture)
        subprocess.run(["bash",os.environ["KOTLINC"],"-nowarn","-cp",jar,"Return.kt",
                        "-include-runtime","-d","return.jar"],cwd=tmp,check=True)
        subprocess.run(["java","-cp",os.pathsep.join(["return.jar",jar]),
                        "app.vivy.android.ReturnKt"],cwd=tmp,check=True)
