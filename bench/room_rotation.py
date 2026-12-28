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
db.execute("INSERT INTO turns VALUES('chat',1,'user','ask')")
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
