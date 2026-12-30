"""Run the seed migration and queue SQL against a persistent two-chat database.
Usage: python3 bench/update_peers.py /path/to/org.json.jar (JDK 17).
The host shim supplies Android's Cursor API only. No PackageInstaller or model.
"""
from pathlib import Path
import json, re, sqlite3, subprocess, sys, tempfile

kernel = Path(__file__).resolve().parents[1] / "android/kernel"
store = (kernel / "TurnStore.java").read_text()
schedules = (kernel / "Schedules.kt").read_text()
queue = (kernel / "TaskQueue.kt").read_text()
requests = (kernel / "ChatRequests.java").read_text()


def region(start, end):
    i = store.index(start)
    return store[i:store.index(end, i)]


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
    public void close(){}
  }
  static class SQLiteDatabase {
    Scanner input=new Scanner(System.in);
    Cursor rawQuery(String sql,Object[] args) {
      System.out.println(new JSONArray().put(sql).put(new JSONArray(args)));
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
  public static void main(String[] args) throws Exception {
    Migration m=new Migration();
    Versions v=m.a.versions;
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
    with subprocess.Popen(["java","-cp",sys.argv[1],str(test),*mode], text=True,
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
    path=Path(tmp,"versions")
    db=sqlite3.connect(path)
    db.executescript("""
        CREATE TABLE kv(k TEXT PRIMARY KEY,v TEXT);
        CREATE TABLE chat_state(thread TEXT,k TEXT,v TEXT,PRIMARY KEY(thread,k));
        CREATE TABLE chats(id TEXT PRIMARY KEY);
        CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT,PRIMARY KEY(thread,seq));
    """)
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
