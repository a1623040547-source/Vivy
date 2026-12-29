"""Run the phone's attachment index SQL without Android, grants or user data."""
import hashlib
import json
from pathlib import Path
import re
import sqlite3
import tempfile

android = Path(__file__).resolve().parents[1] / "android"
files = (android / "app/AttachmentFiles.kt").read_text()
queue = (android / "kernel/TaskQueue.kt").read_text()
picker = (android / "app/Attachments.kt").read_text()


def sql(prefix, source=files):
    return next(q for q in re.findall(r'"([^"\n]+)"', source) if q.startswith(prefix))


manifest = sql("SELECT info,position FROM imports")
exact = sql("SELECT info FROM imports WHERE thread=? AND seq=? AND position=? AND sha=?")
legacy = sql("SELECT info,seq,position FROM imports")
insert = sql("INSERT INTO imports VALUES", picker)
claim = sql("INSERT INTO imports SELECT", queue)
sha = hashlib.sha256(b"same pixels").hexdigest()
other = hashlib.sha256(b"different pixels").hexdigest()
image = json.dumps(dict(name="plot.png", format="IMAGE", sha256=sha))
binary = json.dumps(dict(name="plot.bin", format="BIN", sha256=sha))


with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp) / "index.db"
    db = sqlite3.connect(path)
    for prefix in ("CREATE TABLE IF NOT EXISTS imports", "CREATE INDEX IF NOT EXISTS imports"):
        db.execute(sql(prefix, picker))
    db.execute(sql("CREATE TABLE IF NOT EXISTS queue_files", queue))
    db.execute(insert, ("A", 1, 0, sha, image))
    db.execute(insert, ("A", 3, 0, sha, image))
    assert len(db.execute(legacy, ("A", sha)).fetchall()) == 1
    db.execute(insert, ("A", 3, 1, sha, binary))
    db.execute(insert, ("A", 3, 2, other, image.replace(sha, other)))
    db.execute(insert, ("B", 1, 0, sha, binary))
    db.execute(sql("INSERT INTO queue_files VALUES", queue),
               ("job", "A", 0, sha, binary, "plot.bin", "BIN", None))
    assert db.execute(claim, (5, "job", "B")).rowcount == 0
    assert db.execute(claim, (5, "job", "A")).rowcount == 1
    db.commit()
    db.close()
    db = sqlite3.connect(path)
    assert db.execute(manifest, ("A", 3)).fetchall() == [
        (image, 0), (binary, 1), (image.replace(sha, other), 2)]
    assert {row[0] for row in db.execute(legacy, ("A", sha))} == {image, binary}
    for seq, pos, expected in [(1, 0, image), (3, 0, image), (3, 1, binary), (5, 0, binary)]:
        assert db.execute(exact, ("A", seq, pos, sha)).fetchone() == (expected,)
    assert db.execute(exact, ("A", 3, 2, sha)).fetchone() is None
    assert db.execute(exact, ("B", 3, 1, sha)).fetchone() is None
    assert db.execute(exact, ("B", 1, 0, sha)).fetchone() == (binary,)
    # A composer selection can own bytes without granting any turn access.
    for prefix in ("CREATE TABLE IF NOT EXISTS task_queue", "CREATE TRIGGER IF NOT EXISTS queue_cleanup"):
        db.execute(sql(prefix, queue))
    db.execute(sql("CREATE TABLE IF NOT EXISTS draft_files", picker))
    draft = sql("INSERT INTO draft_files VALUES", picker)
    discard = sql("DELETE FROM draft_files", picker)
    restore = sql("SELECT thread,sha,info,pages,thumb", picker)
    sweep = sql("SELECT thread,sha FROM imports")
    reclaim = sql("SELECT sha FROM imports WHERE thread=?")
    for chat in ("C", "D"):
        db.execute(draft, (chat, 0, sha, image, 0, b"thumb"))
    db.execute(draft, ("C", 1, sha, binary, 0, None))
    db.commit()
    db.close()
    db = sqlite3.connect(path)
    assert db.execute(restore).fetchall() == [
        ("C", sha, image, 0, b"thumb"), ("C", sha, binary, 0, None), ("D", sha, image, 0, b"thumb")]
    assert not db.execute(legacy, ("C", sha)).fetchall()
    assert {("C", sha), ("D", sha)} <= set(db.execute(sweep))

    # Remove one alias, then interrupt an enqueue before its commit.
    db.execute(discard, ("C",))
    db.execute(draft, ("C", 0, sha, binary, 0, None))
    db.commit()
    for commit in (False, True):
        db.execute("INSERT INTO task_queue(id,thread) VALUES('pending','C')")
        db.execute(sql("INSERT INTO queue_files VALUES", queue),
                   ("pending", "C", 0, sha, binary, "plot.bin", "BIN", None))
        db.execute(discard, ("C",))
        if commit:
            db.commit()
        db.close()
        db = sqlite3.connect(path)
        assert [r[0] for r in db.execute(restore)] == (["D"] if commit else ["C", "D"])
        assert db.execute(reclaim, ("C",)*3).fetchall() == [(sha,)]
    db.execute("DELETE FROM task_queue WHERE id='pending'")
    assert not db.execute(reclaim, ("C",)*3).fetchall()
    assert ("D", sha) in set(db.execute(sweep))
    with db:
        db.execute(discard, ("D",))
        db.execute(insert, ("D", 1, 0, sha, image))
    assert not db.execute(restore).fetchall()
    assert db.execute(reclaim, ("D",)*3).fetchall() == [(sha,)]
    db.close()
print("Draft SQL: restart, isolation, aliases, queue rollback, cancellation and send passed")
print("Attachment SQL: legacy aliases, message slots, queue claim, other chats and restart passed")
