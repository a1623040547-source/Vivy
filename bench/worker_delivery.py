"""Exercise production delivery and mount SQL. No device, private data or network."""
from pathlib import Path
import json
import re
import sqlite3

android = Path(__file__).resolve().parents[1] / "android"
src = (android / "environment/DocumentSnapshot.kt").read_text()
orders = (android / "kernel/RoomOrders.java").read_text()
query = src.split("private fun workerDocuments", 1)[1].split('"""')[1]
mount = src.split("fun RoomDocument.matchesMount", 1)[1].split('"""')[1]
successor = orders.split("String successor(String job)", 1)[1].split('"')[1]
by_job = ''.join(re.findall(r'"([^"]*)"', orders.split("Order byJob(String job)", 1)[1]
                           .split('db.rawQuery(', 1)[1].split(',new String', 1)[0]))
db = sqlite3.connect(":memory:")
db.executescript("""
CREATE TABLE room_turns(scope,origin,thread,seq,job);
CREATE TABLE room_agents(scope,thread);
CREATE TABLE turn_runs(thread,seq,job);
CREATE TABLE room_orders(room,origin,thread,job,goal,source,state,target);
CREATE TABLE room_revisions(previous TEXT PRIMARY KEY,job TEXT UNIQUE NOT NULL);
CREATE TABLE turns(thread,seq,role,body,startJob,startMount);
CREATE TABLE chat_attachments(thread,seq,position,name,kind);
INSERT INTO room_turns VALUES('A','id','f',3,'fg');
INSERT INTO room_agents VALUES('A/concurrent','f');
INSERT INTO turn_runs VALUES('f',3,'fg'),('w',1,'work');
INSERT INTO room_orders VALUES('A','id/x','w','work','write',
    '{"sourceUid":"id","thread":"f","slot":"x"}','accepted','{"id":"project"}');
INSERT INTO turns VALUES('w',1,'user','write','work',NULL),('f',3,'user','original','fg','project-hash');
INSERT INTO chat_attachments VALUES('w',1,6,'delivery.a.html','HTML'),('w',1,0,'upload.txt','TXT');
""")


def lookup(scope='A', uid='id', reader=''):
    # Bind exactly the SQL parameters of the source revision, including pre-reader builds.
    params = (scope, uid, reader) if query.count('?') == 3 else (scope, uid)
    return list(db.execute(query, params))


def source_order():
    room, _, _, target, _, thread, *_ = db.execute(by_job, ('work',)).fetchone()
    return room, thread, json.loads(target)['id']


def origin():
    return db.execute(mount, ('A', 'id')).fetchone()


assert len(lookup()) == 1 and not lookup('B') and not lookup('A', 'i')
assert origin() == ('project-hash',)
for change in ["UPDATE room_agents SET scope='B'", "UPDATE room_orders SET origin='id0/x'",
               "UPDATE room_orders SET state='forgotten'", "UPDATE turns SET body='different'",
               "DELETE FROM turn_runs WHERE job='fg'", "UPDATE turn_runs SET job='stale' WHERE thread='w'",
               "UPDATE chat_attachments SET position=2"]:
    db.execute("SAVEPOINT variant")
    db.execute(change)
    assert not lookup() and not lookup(reader='edit'), change
    db.execute("ROLLBACK TO variant")
    db.execute("RELEASE variant")

# Explicit room media use the same revision and origin filters. A thumbnail
# from an observation or a file in the current chat must never be projected.
foreground = src.split("fun roomDocuments",1)[1].split('"""')[1]
db.execute("SAVEPOINT sounds")
for thread,seq in [('f',3),('w',1)]:
    for slot,source in [(7,'delivery'),(8,'audio'),(9,'clip')]:
        db.execute("INSERT INTO chat_attachments VALUES(?,?,?,?,?)",
            (thread,seq,slot,source+'.'+'1'*64+'.wav','AUDIO'))
assert [r[3] for r in db.execute(foreground,('A','id'))]==[7]
assert not list(db.execute(foreground,('B','id')))
assert not list(db.execute(foreground,('A','different')))
assert [r[2] for r in lookup()]==[6,7]
db.execute("INSERT INTO room_revisions VALUES('work','edit')")
assert not lookup() and len(lookup(reader='edit'))==2
db.execute("UPDATE turn_runs SET job='other' WHERE thread='f'")
assert not list(db.execute(foreground,('A','id')))
db.execute("ROLLBACK TO sounds")
db.execute("RELEASE sounds")

# The old delivery disappears from menus. Only its direct successor can still resolve it.
db.execute("INSERT INTO room_revisions VALUES('work','edit')")
assert not lookup() and not lookup(reader='other')
assert len(lookup(reader='edit')) == 1, 'direct edit lost original delivery'
assert not db.execute(successor, ('edit',)).fetchone()
db.execute("INSERT INTO room_revisions VALUES('edit','later')")
assert not lookup(reader='later')
assert db.execute(successor, ('edit',)).fetchone() == ('later',)

# The worker project can differ from its sending page. The latter alone is insufficient.
assert source_order() == ('A', 'w', 'project')
db.execute("UPDATE room_orders SET target=?", (json.dumps(dict(id='other')),))
assert source_order() == ('A', 'w', 'other') and origin() == ('project-hash',)

# Mount identity belongs to the initiating user row. Legacy NULL is distinct from no row.
db.execute("UPDATE turns SET startMount=NULL WHERE thread='f'")
assert origin() == (None,)
db.execute("UPDATE turns SET startJob='different' WHERE thread='f'")
assert origin() is None

# SQL alone cannot authorize access. Check the call sites separately from query outcomes.
assert 'order.room==owner && order.thread==thread' in src
assert 'SessionLog.id(org.json.JSONObject(order.target).getString("id"))==target' in src
assert 'RoomOrders(host.versions.db).successor(job)!=null' in src
assert 'doc.matchesMount(host,grant.getString("mount"),true)' in src
assert 'workerDocuments(host,owner,uid,reader)' in src and 'room.valid(host,reader)' in src
print("Delivery SQL passed. Kotlin guards checked statically. Device verification still required.")
