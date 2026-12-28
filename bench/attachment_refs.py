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
    db.close()
print("Attachment SQL: legacy aliases, message slots, queue claim, other chats and restart passed")
