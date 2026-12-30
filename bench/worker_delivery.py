"""Exercise the production worker attachment query against independent SQLite fixtures."""
from pathlib import Path
import sqlite3

src = (Path(__file__).resolve().parents[1] / "android/environment/DocumentSnapshot.kt").read_text()
query = src.split("private fun workerDocuments",1)[1].split('"""')[1]
db=sqlite3.connect(":memory:")
db.executescript("""
CREATE TABLE room_turns(scope,origin,thread,seq,job);
CREATE TABLE room_agents(scope,thread);
CREATE TABLE turn_runs(thread,seq,job);
CREATE TABLE room_orders(room,origin,thread,job,goal,source,state);
CREATE TABLE room_revisions(previous);
CREATE TABLE turns(thread,seq,role,body);
CREATE TABLE chat_attachments(thread,seq,position,name,kind);
INSERT INTO room_turns VALUES('A','id','f',3,'fg');
INSERT INTO room_agents VALUES('A/concurrent','f');
INSERT INTO turn_runs VALUES('f',3,'fg'),('w',1,'work');
INSERT INTO room_orders VALUES('A','id/x','w','work','write','{}','accepted');
INSERT INTO turns VALUES('w',1,'user','write');
INSERT INTO chat_attachments VALUES('w',1,6,'delivery.a.html','HTML'),('w',1,0,'upload.txt','TXT');
""")
def lookup(scope='A',uid='id'):
 return list(db.execute(query,(scope,uid)))
assert len(lookup())==1 and not lookup("B") and not lookup("A","i")
for change in ["UPDATE room_agents SET scope='B'","UPDATE room_orders SET origin='id0/x'",
               "UPDATE room_orders SET state='forgotten'", "UPDATE turns SET body='different'",
               "INSERT INTO room_revisions VALUES('work')", "DELETE FROM turn_runs WHERE job='fg'",
               "UPDATE turn_runs SET job='stale' WHERE thread='w'", "UPDATE chat_attachments SET position=2"]:
 db.execute("SAVEPOINT variant");db.execute(change)
 assert not lookup(),change
 db.execute("ROLLBACK TO variant");db.execute("RELEASE variant")
print("SQLite source and worker binding passed. JSON source metadata and file digest need runtime validation.")
