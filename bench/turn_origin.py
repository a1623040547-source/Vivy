"""Exercise the actual trace SQL across legacy data, restart, cancellation and repair."""
from pathlib import Path
import re
import sqlite3
import tempfile

kernel = Path(__file__).resolve().parents[1] / "android/kernel"
trace = (kernel / "TraceLinks.java").read_text()
sessions = (kernel / "Sessions.java").read_text()


def sql(prefix, source=trace):
    return next(s for s in re.findall(r'"([^"\n]+)"', source) if s.startswith(prefix))


def migrate(db):
    cols = {row[1] for row in db.execute("PRAGMA table_info(turns)")}
    for col in re.findall(r'"((?:start\w+|recordedAt|deliveryReply) (?:TEXT|INTEGER))"', trace):
        if col.split()[0] not in cols:
            db.execute("ALTER TABLE turns ADD COLUMN " + col)


with tempfile.TemporaryDirectory() as root:
    path = Path(root) / "test.db"
    db = sqlite3.connect(path)
    db.executescript("""
        CREATE TABLE chats(id TEXT PRIMARY KEY);
        CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT,PRIMARY KEY(thread,seq));
        CREATE TABLE turn_runs(thread TEXT,seq INTEGER,job TEXT,base INTEGER);
        INSERT INTO turns VALUES ('legacy',1,'user','old');
        INSERT INTO turn_runs VALUES ('legacy',1,'old-job',4);
    """)
    for prefix in ["CREATE TABLE IF NOT EXISTS trace_alias", "CREATE TABLE IF NOT EXISTS repair_link",
                   "CREATE TRIGGER IF NOT EXISTS forget_trace"]:
        db.execute(sql(prefix))
    migrate(db)
    insert = sql("INSERT INTO turns(", sessions)
    assert db.execute("SELECT recordedAt FROM turns WHERE thread='legacy'").fetchone() == (None,)
    start = sql("UPDATE turns SET startJob")
    mount = sql("UPDATE turns SET startMount")
    snapshot = (kernel.parent / "environment/DocumentSnapshot.kt").read_text()
    source = re.search(r'"""(SELECT u.startMount.*?)"""', snapshot, re.S)[1]
    db.execute(sql("CREATE TABLE IF NOT EXISTS room_turns", sessions))
    export = sql("SELECT t.thread,t.seq,")
    own = sql("SELECT COALESCE(r.job,")
    with db:
        db.execute("INSERT INTO chats VALUES ('chat')")
        db.execute(insert, ("chat", 1, "user", "first", "2026-12-13T09:10+08:00"))
        db.execute(mount, ("A", "chat", 1))
        db.execute("INSERT INTO room_turns VALUES ('room','origin','chat','first',1)")
        db.execute(start, ("first", "project", 1, "chat", 1))
    assert db.execute(own, ("chat", 1)).fetchone()[:5] == ("first", 1, "project", None, None)
    assert db.execute(own, ("legacy", 1)).fetchone()[:3] == ("old-job", 4, None)
    db.execute(insert, ("chat", 3, "user", "rollback", "2026-12-13T09:10+08:00"))
    db.execute(start, ("lost", "project", 2, "chat", 3))
    db.rollback()
    db.close()
    db = sqlite3.connect(path)
    migrate(db)
    with db:
        db.execute("INSERT INTO turn_runs VALUES ('chat',1,'first',9)")
        db.execute(start, ("changed", "elsewhere", 9, "chat", 1))
        db.execute("INSERT INTO trace_alias VALUES ('chat',1,'first','project','provider','native')")
        db.execute(insert, ("chat", 3, "user", "cancelled", "2026-12-13T09:10+08:00"))
        db.execute(start, ("second", "project", 2, "chat", 3))
        db.execute("INSERT INTO turn_runs VALUES ('chat',3,'second',10)")
    db.execute(mount, ("B", "chat", 1))
    assert db.execute(source, ("room", "origin")).fetchone() == ("A",)
    assert not db.execute(source, ("other", "origin")).fetchone()
    assert not db.execute(source, ("room", "other")).fetchone()
    refs = {r[1]: r for r in db.execute(export) if r[0] == "chat"}
    assert refs[1][3:8] == (1, "first", "project", "provider", "native")
    assert refs[3][2:8] == ("second", 2, None, "project", None, None)
    db.execute(sql("INSERT INTO repair_link(", sessions), ("reader", 87, "chat", 3, "second"))
    read = sql("SELECT job,base,project,")
    assert db.execute(read, ("chat", 3, "stranger")).fetchone() is None
    assert db.execute(read, ("chat", 3, "reader")).fetchone() == ("second", 2, "project", None, None, 87)
    db.execute("DELETE FROM chats WHERE id='chat'")
    assert db.execute(read, ("chat", 3, "reader")).fetchone() is None
    db.close()
print("Origin SQL: migration, in-flight, rollback, reopen, rebase, cancellation, scoped repair and revocation passed")
