"""Replay production review receipt, reservation, lease and evidence SQL without Android."""
from pathlib import Path
import re
import sqlite3
import tempfile

root = Path(__file__).resolve().parents[1] / "android"
orders = (root/"kernel/RoomOrders.java").read_text()
review = (root/"kernel/RoomReview.java").read_text()
execution = (root/"kernel/RoomExecution.kt").read_text()
output = (root/"app/RoomOutput.kt").read_text()


def sql(source, prefix):
    statement = source.split('"' + prefix, 1)[1].split('")', 1)[0].split('",', 1)[0]
    return prefix + re.sub(r'"\s*\+\s*"', '', statement)


with tempfile.TemporaryDirectory() as folder:
    file = Path(folder)/"orders.db"
    db = sqlite3.connect(file)
    for table in ("room_orders", "room_leases", "room_reviews", "room_reads"):
        db.execute(sql(orders, "CREATE TABLE IF NOT EXISTS "+table))
    db.execute(sql(output, "CREATE TABLE IF NOT EXISTS room_receipt"))
    db.execute("CREATE TABLE turns(thread,seq,role,body,replyJob)")
    db.execute("INSERT INTO room_receipt VALUES('writer','parent',1,'goal','device/project',7,'base','r1','token')")
    saved = sql(review, "SELECT 1 FROM room_receipt")
    keys = ('writer','parent','device/project','7','base','r1')
    assert db.execute(saved,keys).fetchone()
    for i in range(len(keys)):
        assert not db.execute(saved,(*keys[:i],"other",*keys[i+1:])).fetchone()
    db.execute("UPDATE room_receipt SET token=NULL")
    assert not db.execute(saved,keys).fetchone()

    reserve = sql(orders,"INSERT INTO room_orders VALUES")
    args = ('room','review:parent','review-source','r1','immutable goal','reader','child')
    db.execute(reserve,args)
    bind = sql(review,"INSERT OR IGNORE INTO room_reviews")
    assert db.execute(bind,('parent','child')).rowcount == 1
    for pair in [('parent','child'),('parent','second'),('other','child')]:
        assert db.execute(bind,pair).rowcount == 0
    assert db.execute(sql(orders,"SELECT job FROM room_reviews"),('parent',)).fetchone()==('child',)
    assert not db.execute("SELECT * FROM room_leases").fetchall()
    seal = sql(execution,"INSERT OR IGNORE INTO room_leases")
    pending = sql(execution,"SELECT l.job,l.epoch,l.profile")
    assert db.execute(seal,(7,'profile','child')).rowcount == 1
    assert db.execute(seal,(8,'other','child')).rowcount == 0
    db.commit()
    db.close()
    db = sqlite3.connect(file)
    assert db.execute(pending).fetchall()==[('child',7,'profile')]
    transition = sql(orders,"UPDATE room_orders SET state=")
    def move(state):
        return db.execute(transition,(state,args[0],args[1],args[5],args[6],args[3],args[2],args[4])).rowcount
    db.execute("SAVEPOINT cancel")
    assert move('cancelled')==1 and move('accepted')==0 and not db.execute(pending).fetchall()
    db.execute("ROLLBACK TO cancel")
    assert move('accepted')==1 and move('accepted')==0 and not db.execute(pending).fetchall()
    report=sql(review,"SELECT t.body FROM turns")
    def find():
        return db.execute(report,('child','file.csv','reader')).fetchone()
    db.execute("INSERT INTO turns VALUES('reader',2,'assistant','finding',NULL)")
    assert not find()
    record=sql(orders,"INSERT OR IGNORE INTO room_reads")
    db.execute(record,('different','file.csv'))
    db.execute(record,('child','other.csv'))
    assert not find()
    db.execute(record,('child','file.csv'))
    assert find()==('finding',)
    db.execute("UPDATE turns SET replyJob='foreign'")
    assert not find()
    db.execute("CREATE TABLE chat_state(thread,k,v)")
    db.execute("CREATE TABLE turn_runs(thread,seq,job,status)")
    db.execute("INSERT INTO turn_runs VALUES('reader',1,'child','Running')")
    db.execute("INSERT INTO chat_state VALUES('reader','task','snapshot')")
    visit=sql(review,"SELECT t.v FROM chat_state")
    db.execute("INSERT INTO chat_state VALUES('reader','update.visit','replacement')")
    assert not db.execute(visit,("reader","child")).fetchone()
    db.execute("UPDATE chat_state SET v='child' WHERE k='update.visit'")
    assert db.execute(visit,("reader","child")).fetchone()==("snapshot",)
    stop=sql(review,"UPDATE turn_runs SET status='Interrupted'")
    for wrong in [("writer","child","Running"),("reader","parent","Running"),("reader","child","Paused")]:
        assert db.execute(stop,wrong).rowcount==0
    assert db.execute(stop,("reader","child","Running")).rowcount==1
    assert db.execute(stop,("reader","child","Running")).rowcount==0
    db.close()
print("PASS exact interrupted reviewer, stale visit and no replay")
print("PASS review SQL: exact save, unique child, durable single lease, cancellation and path-bound evidence")
