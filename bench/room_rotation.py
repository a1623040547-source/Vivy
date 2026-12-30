"""Exercise the real receipt lookup and rotation SQL. No device access."""
import re, sqlite3
from pathlib import Path

source = (Path(__file__).resolve().parents[1]/"android/app/RoomOutput.kt").read_text()
def query(start):
    return re.search('"('+re.escape(start)+'[^"]*)"', source).group(1)

db = sqlite3.connect(":memory:")
db.execute(query("CREATE TABLE IF NOT EXISTS room_receipt"))
db.execute("CREATE TABLE turns(thread,seq,role,body)")
db.execute("CREATE TABLE turn_runs(thread,seq,job,status)")
db.execute("INSERT INTO turns(thread,seq,role,body) VALUES('chat',1,'user','ask')")
db.execute("INSERT INTO turn_runs VALUES('chat',1,'job','Completed')")
db.execute("INSERT INTO room_receipt VALUES('chat','job',1,'goal','project',7,'base','old','first')")
db.execute("CREATE TABLE note(body)")
db.execute("INSERT INTO note VALUES ('before')")
db.commit()
def receipt(reader='chat',epoch=7):
    return db.execute(query("SELECT r.token"),(reader,'1','job',epoch)).fetchone()
def rotate(key='first',revision='old',epoch=7,reader='chat',fail=False):
    try:
        with db:
            db.execute("UPDATE note SET body='after'")
            count=db.execute(query("UPDATE room_receipt SET revision=?"),
                ('new','second',reader,key,revision,epoch)).rowcount
            if count!=1 or fail: raise ValueError
    except ValueError:
        return False
    return True

assert not receipt('foreign') and not receipt(epoch=8)
for args in [dict(key='wrong'),dict(revision='wrong'),dict(epoch=8),dict(reader='foreign'),dict(fail=True)]:
    assert not rotate(**args)
    assert receipt()[0]=='first' and db.execute("SELECT body FROM note").fetchone()==('before',)
assert rotate() and receipt()[:4]==('second','project','base','new')
assert not rotate() and db.execute("SELECT body FROM note").fetchone()==('after',)
print('PASS scoped receipt SQL, stale revision, foreign thread, epoch, rollback, renewal, replay')

# The sidebar and workspace handoff must agree on hidden foreground threads.
kernel = Path(__file__).resolve().parents[1]/"android/kernel"
sessions = (kernel/"Sessions.java").read_text()
latest = sessions.split("String latest(", 1)[1].split("new String[]{", 1)[0]
sql = "".join(re.findall('"([^"]+)"', latest))
db.executescript("""
CREATE TABLE chats(id,title,updated,n);
CREATE TABLE space_context(thread,project,scope);
CREATE TABLE room_agents(scope,thread);
INSERT INTO chats VALUES ('ordinary','chat',10,1),('private','agent',20,1);
INSERT INTO room_agents VALUES ('room','private');
""")
assert db.execute(sql, ('', '/vivy', 'host', 'host')).fetchall() == [('ordinary','')]
db.execute("DELETE FROM chats WHERE id='ordinary'")
assert not db.execute(sql, ('', '/vivy', 'host', 'host')).fetchall()

# A terminal receipt may be replayed after a crash, until the exact status is acknowledged.
events = (kernel/"RoomThreads.kt").read_text().split('db.rawQuery("""')[-1].split('"""')[0]
db.executescript("""
CREATE TABLE room_orders(room,source,thread,goal,job,state);
CREATE TABLE room_reviews(parent PRIMARY KEY,job UNIQUE);
CREATE TABLE chat_state(thread,k,v);
CREATE TABLE room_seen(job PRIMARY KEY,status);
CREATE TABLE room_revisions(previous PRIMARY KEY,job UNIQUE,root,version);
INSERT INTO room_orders VALUES ('room','{"sourceUid":"source","slot":"research"}','chat','ask','job','accepted');
UPDATE turns SET body='ask' WHERE thread='chat' AND seq=1;
UPDATE turn_runs SET status='Completed' WHERE job='job';
""")
def deliveries(owner="room"):
    return db.execute(events,(owner,)).fetchall()
assert not deliveries("foreign")
assert deliveries() == [('job','chat','{"sourceUid":"source","slot":"research"}','Completed',None,None,None,None)]
# One eventual event on the writer, never a separate completion for its reviewer.
db.execute("SAVEPOINT review")
db.execute("INSERT INTO room_reviews VALUES('job','check')")
db.execute("INSERT INTO room_orders VALUES('room','{}','reader','ask','check','pending')")
assert not deliveries()
db.execute("UPDATE room_orders SET state='cancelled' WHERE job='check'")
assert len(deliveries())==1 and deliveries()[0][-1]=='check'
db.execute("UPDATE room_orders SET state='accepted' WHERE job='check'")
db.execute("INSERT INTO turns(thread,seq,role,body) VALUES('reader',1,'user','ask')")
db.execute("INSERT INTO turn_runs VALUES('reader',1,'check','Running')")
assert not deliveries()
db.execute("INSERT INTO chat_state VALUES('reader','update.visit','check')")
for recovering in ("Paused","Interrupted"):
    db.execute("UPDATE turn_runs SET status=? WHERE job='check'",(recovering,))
    assert not deliveries()
db.execute("UPDATE chat_state SET v='different'")
assert len(deliveries())==1
db.execute("UPDATE turn_runs SET status='Answered' WHERE job='check'")
assert [(r[0],r[-1]) for r in deliveries()]==[('job','check')]
db.execute("INSERT INTO room_seen VALUES('job','Completed')")
assert not deliveries()
db.execute("ROLLBACK TO review")
db.execute("RELEASE review")
print('PASS independent review pending, cancellation, parent-only event and acknowledgement')
db.execute("UPDATE turn_runs SET status='Provider failed'")
assert deliveries()[0][3]=='Provider failed'
db.execute("UPDATE turn_runs SET status='Running'")
assert not deliveries()
db.execute("UPDATE turn_runs SET status='Completed'")
db.execute("INSERT INTO room_seen VALUES('job','Failed')")
assert deliveries()
db.execute("UPDATE room_seen SET status='Completed'")
assert not deliveries()
db.execute("DELETE FROM room_seen")
db.execute("UPDATE room_orders SET goal='different'")
assert not deliveries()
print('PASS private thread exclusion and room-bound terminal event replay')

# Deleting a finished child leaves its origin fenced. An old orphan without a
# chat must not block the owning room. Missing status on a live chat is uncertain.
clear = (kernel/"RoomThreads.kt").read_text().split("fun canClear(",1)[1].split('db.rawQuery("""')[1].split('"""')[0]
db.executescript("""
CREATE TABLE room_due(job TEXT PRIMARY KEY,thread TEXT NOT NULL,rule INTEGER NOT NULL);
CREATE TABLE agent_schedule(thread,state);
CREATE TABLE room_turns(scope,thread,seq,job);
UPDATE room_orders SET goal='ask';
UPDATE turn_runs SET status='Running';
""")
room_source=(kernel/'RoomThreads.kt').read_text()
due_sql=''.join(re.findall('"([^"]+)"',room_source.split('fun scheduled(',1)[1].split(',arrayOf(',1)[0]))
def blocked():
    return db.execute(clear,('room','room','room','room/concurrent')).fetchone() is not None or bool(db.execute(due_sql,('room','room/concurrent')).fetchall())
assert blocked()
db.execute("UPDATE turn_runs SET status='Completed'")
assert not blocked()
db.execute("DELETE FROM turn_runs")
assert blocked()
db.execute("DELETE FROM turns")
assert not blocked()
db.execute("UPDATE room_orders SET state='pending'")
assert blocked()
print("PASS active room, uncertain run and orphan cleanup")

# A concurrent reply belongs to the original room and immutable origin, even
# when the first request hasn't yet written its answer.
receipt_sql = (kernel/"RoomThreads.kt").read_text().split('fun receipt(',1)[1].split('db.rawQuery("""')[1].split('"""')[0]
db.executescript("""
ALTER TABLE turn_runs ADD COLUMN activity TEXT;
ALTER TABLE turns ADD COLUMN replyJob TEXT;
ALTER TABLE room_turns ADD COLUMN origin TEXT;
CREATE TABLE turn_public(thread, seq, job, item, body);
INSERT INTO room_agents VALUES ('room/concurrent','other'), ('foreign','alien');
INSERT INTO room_turns(scope,origin,thread,job,seq) VALUES ('room','one','private','j1',1), ('room','two','other','j2',1),
 ('room','cross','alien','j3',1);
INSERT INTO turns(thread,seq,role,body) VALUES ('private',1,'user','one'), ('other',1,'user','two'),
 ('other',2,'assistant','second result'), ('alien',1,'user','foreign');
INSERT INTO turn_runs VALUES ('private',1,'j1','Running',NULL), ('other',1,'j2','Answered',NULL),
 ('alien',1,'j3','Answered',NULL);
""")
db.execute("ALTER TABLE turns ADD COLUMN deliveryReply TEXT")
assert db.execute(receipt_sql, ('room','one')).fetchone()[8] is None
db.execute("UPDATE turns SET deliveryReply='First.html' WHERE thread='private' AND seq=1")
assert db.execute(receipt_sql, ('room','one')).fetchone()[8]=='First.html'
assert db.execute(receipt_sql, ('room','two')).fetchone()[8] is None
assert db.execute(receipt_sql, ('room','one')).fetchone()[4:6]==('Running',None)
assert db.execute(receipt_sql, ('room','two')).fetchone()[4:6]==('Answered','second result')
assert not db.execute(receipt_sql, ('room','cross')).fetchone()
assert not db.execute(receipt_sql, ('foreign','two')).fetchone()

# An unread scheduled result must survive a different room opening or acknowledging.
room_source=(kernel/'RoomThreads.kt').read_text()
due_sql=''.join(re.findall('"([^"]+)"',room_source.split('fun scheduled(',1)[1].split(',arrayOf(',1)[0]))
ack_sql=room_source.split('db.delete("room_due","',1)[1].split('"',1)[0]
db.executescript("""

INSERT INTO room_due VALUES ('j1','private',5), ('j2','other',6), ('j3','alien',7);
""")
keys=('room','room/concurrent')
assert db.execute(due_sql,keys).fetchall()==[(6,'j2','Answered','second result')]
assert not db.execute('DELETE FROM room_due WHERE '+ack_sql, ('j2','foreign','foreign/concurrent')).rowcount
assert db.execute('DELETE FROM room_due WHERE '+ack_sql, ('j2',*keys)).rowcount==1
assert not db.execute(due_sql,keys).fetchall()
assert db.execute('SELECT count(*) FROM turns WHERE thread="other"').fetchone()[0]==2
print("PASS room-scoped unread replies, pending exclusion, cross-room ack refusal and turn retention")

db.executescript('''
UPDATE room_orders SET state='cancelled';
UPDATE turn_runs SET status='Answered';
''')
assert not blocked()  # no answer to deliver
db.execute("INSERT INTO turns(thread,seq,role,body) VALUES ('private',2,'assistant','done')")
assert blocked()  # unread
db.execute("UPDATE turn_runs SET status='Cancelled' WHERE job='j1'")
assert not blocked()
db.execute("UPDATE turn_runs SET status='Running' WHERE job='j1'")
assert blocked()
db.execute("DELETE FROM room_due WHERE job='j1'")
db.execute("UPDATE turn_runs SET status='Cancelled' WHERE job='j1'")
assert not blocked()  # j3 is a different room
for lane in ('private','other'):
    for state in ('armed','waiting','paused'):
        db.execute('INSERT INTO agent_schedule VALUES (?,?)',(lane,state))
        assert blocked()
        db.execute("UPDATE agent_schedule SET state='retired'")
        assert not blocked()
print("PASS active, paused and unread reminder ownership across both lanes")

# File-backed restart. A reservation blocks dispatch even if delivery was never
# confirmed. No generated body, context, prompt or model identity enters this table.
from tempfile import TemporaryDirectory
opening_schema = re.search('"(' + re.escape("CREATE TABLE IF NOT EXISTS room_openings") + '[^"]*)"', sessions).group(1)
claim_sql = room_source.split('db.compileStatement("""',1)[1].split('"""',1)[0]
confirm_sql = re.search('"(' + re.escape("UPDATE room_openings") + '[^"]*)"',room_source).group(1)
with TemporaryDirectory() as path:
    file = Path(path)/"openings.db"
    store = sqlite3.connect(file,isolation_level=None)
    store.execute(opening_schema)
    store.executescript("""
        CREATE TABLE room_turns(scope,thread,seq,job);
        CREATE TABLE turn_runs(thread,seq,job,status);
        INSERT INTO room_turns VALUES ('busy','agent',1,'existing');
        INSERT INTO turn_runs VALUES ('agent',1,'existing','Running');
    """)
    def admit(owner,evidence,uid):
        return store.execute(claim_sql,(owner,evidence,uid)).rowcount==1
    assert admit("room","","one")
    assert not admit("room","","two")
    assert not admit("busy","","three") and not admit("busy","event","four")
    store.execute("UPDATE turn_runs SET status='Completed'")
    assert not admit("busy","","five")
    assert admit("busy","event","six")
    assert admit("room","event","seven")
    assert store.execute(confirm_sql,("foreign","event","six")).rowcount==0
    assert store.execute(confirm_sql,("busy","event","six")).rowcount==1
    store.close()
    store = sqlite3.connect(file,isolation_level=None)
    assert not admit("room","","eight") and not admit("busy","event","nine")
    assert not admit("room","event","ten") and admit("room","new-event","eleven")
    assert store.execute("SELECT uid FROM room_openings WHERE published=1").fetchall()==[("six",)]
    assert store.execute("SELECT count(*) FROM room_turns").fetchone()==(1,)
    store.close()
print("PASS first meeting, user priority, confirmation, scoped evidence and restart")

# Use the shipped statement fragments against an actual cold-reopened store.
comparison = (kernel/"RoomComparisons.kt").read_text()
def fragment(prefix):
    return comparison.split('"""'+prefix,1)[1].split('"""',1)[0]
binding=' FROM room_turns'+fragment(' FROM room_turns')
lookup='SELECT b.origin'+fragment('SELECT b.origin')+binding+'JOIN room_comparisons'+fragment('JOIN room_comparisons')
publish='INSERT OR IGNORE INTO room_comparisons'+fragment('INSERT OR IGNORE INTO room_comparisons')
matches='SELECT 1 FROM room_comparisons'+fragment('SELECT 1 FROM room_comparisons')
with TemporaryDirectory() as directory:
    path=Path(directory)/'compare.db'
    store=sqlite3.connect(path,isolation_level=None)
    store.executescript("""
      CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,startJob TEXT,startProject TEXT);
      CREATE TABLE room_agents(scope TEXT,thread TEXT);
      CREATE TABLE room_turns(scope TEXT,origin TEXT,thread TEXT,job TEXT,seq INTEGER);
      CREATE TABLE turn_runs(thread TEXT,seq INTEGER,job TEXT);
      INSERT INTO room_agents VALUES('room/concurrent','worker');
      INSERT INTO room_turns VALUES('room','origin','worker','job',9);
      INSERT INTO turns VALUES('worker',9,'user','job','project');
      INSERT INTO turn_runs VALUES('worker',9,'job');
    """)
    for prefix in ['CREATE TABLE IF NOT EXISTS room_comparisons','CREATE TRIGGER IF NOT EXISTS clear_room_comparison']:
        command=prefix+sessions.split(prefix,1)[1].split('");',1)[0]
        store.execute(re.sub(r'"\s*\+\s*"','',command))
    row=['room','pair','origin','worker',9,'job','target','source','shaA','shaB']
    def save(record):
        store.execute(publish,record)
        return bool(store.execute(matches,record).fetchone())
    def read(owner='room',project='project',target='target',key='id',value='pair'):
        return store.execute(lookup+'c.'+key+'=?',(owner,project,target,value)).fetchall()
    assert save(row)
    store.close()
    store=sqlite3.connect(path,isolation_level=None)
    assert save(row)
    for index in range(1,len(row)):
        modified=row.copy()
        modified[index]='different'
        assert not save(modified)
    assert read()==read(key='origin',value='origin')==[('origin','worker','job',9,'source','shaA','shaB')]
    assert not read(owner='other') and not read(project='other') and not read(target='other')
    for update in ["turns SET startProject='other'", "turns SET startJob='other'", "turns SET role='assistant'",
                   "room_agents SET scope='other'", "turn_runs SET job='other'", "room_turns SET origin='other'"]:
        store.execute('BEGIN')
        store.execute('UPDATE '+update)
        assert not read()
        store.rollback()
    store.execute('DELETE FROM turns')
    assert not store.execute("SELECT * FROM room_comparisons").fetchall()
    store.close()
print("PASS immutable room comparison, replay, cold read, project, target, origin, job and deletion")

# Only recall the actual answer to the latest user request in this project.
recall = room_source.split("fun writingEvidence(",1)[1].split('"""')[1]
db = sqlite3.connect(":memory:")
db.executescript("""
CREATE TABLE room_turns(scope,thread,seq,job,origin);
CREATE TABLE room_agents(scope,thread);
CREATE TABLE turn_runs(thread,seq,job,status);
CREATE TABLE turns(thread,seq,role,body,startJob,startProject,replyJob,startMount);
INSERT INTO room_turns VALUES ('room','agent',1,'job','source');
INSERT INTO room_agents VALUES ('room/concurrent','agent');
INSERT INTO turn_runs VALUES ('agent',1,'job','Completed');
INSERT INTO turns VALUES ('agent',1,'user','q','job','worker',NULL,'project');
INSERT INTO turns VALUES ('agent',2,'assistant','a',NULL,NULL,NULL,NULL);
""")
def recalled(project='project'):
    return db.execute(recall,('room',project,6)).fetchone()
assert recalled() is None
db.execute("UPDATE turns SET replyJob='job' WHERE seq=2")
assert recalled()==('source','job','q','a') and recalled('other') is None
db.execute("UPDATE turn_runs SET status='Running'")
assert recalled() is None
db.execute("UPDATE turn_runs SET status='Answered'")
assert recalled()==('source','job','q','a')
db.execute("INSERT INTO room_turns VALUES ('room','agent',3,'new','other')")
assert recalled()==('source','job','q','a')
assert recalled('worker') is None
db.execute("UPDATE turns SET startMount=NULL WHERE seq=1")
assert recalled() is None and recalled('worker') is None
print('PASS writing evidence requires sending mount, job and final reply')

# A private room reference must belong to this foreground turn, not a peer
# worker, another room of the same Skill, or a stale retry.
android = Path(__file__).resolve().parents[1]/"android"
guide = (android/"skills/SkillGuide.kt").read_text()
sessions = (android/"kernel/Sessions.java").read_text()
binding = re.search(r'"(SELECT 1 FROM room_turns WHERE scope=[^"]+)"', guide).group(1)
with sqlite3.connect(":memory:") as turns:
    turns.execute(re.search(r'"(CREATE TABLE IF NOT EXISTS room_turns[^"]+)"',sessions).group(1))
    args = ["module/room","origin","thread","job","7"]
    turns.execute("INSERT INTO room_turns VALUES(?,?,?,?,?)",args)
    assert turns.execute(binding,args).fetchone()==(1,)
    for i in range(len(args)):
        changed = args.copy()
        changed[i] += "2"
        assert turns.execute(binding,changed).fetchone() is None
print("PASS exact room, origin, thread, job and sequence binding")

goal = room_source.split("fun sourceGoal(",1)[1].split('"""')[1]
work = sqlite3.connect(":memory:")
work.executescript("""
CREATE TABLE room_turns(scope,thread,seq,job,origin);
CREATE TABLE room_agents(scope,thread);
CREATE TABLE turns(thread,seq,role,body,startJob);
INSERT INTO room_turns VALUES ('a','agent',1,'job','source');
INSERT INTO room_agents VALUES ('a/concurrent','agent');
INSERT INTO turns VALUES ('agent',1,'user','goal','job');
""")
def source(owner='a', origin='source', thread='agent'):
    return work.execute(goal,(owner,origin,thread)).fetchone()
assert source()==('goal',) and not source('b') and not source(origin='other') and not source(thread='external')
work.execute("UPDATE turns SET startJob='replaced'")
assert not source()
print('PASS original message requires exact room, private agent, job and origin')
