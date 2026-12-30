"""Exercise the production retention eligibility query against synthetic state."""
import sqlite3
import sys

db = sqlite3.connect(":memory:")
db.executescript("""
CREATE TABLE turns(thread,seq,role,startJob,startProject);
CREATE TABLE turn_runs(thread,seq,job,status);
CREATE TABLE repair_link(source,job,reader);
INSERT INTO repair_link VALUES ('source','source','reader');
""")
for name in ("ok", "unknown", "running", "paused", "failed", "source", "reader", "elsewhere"):
    status = {"running": "Running", "paused": "Paused", "failed": "Failed"}.get(name, "Completed")
    db.execute("INSERT INTO turn_runs VALUES (?,1,?,?)", (name, name, status))
    if name != "unknown":
        db.execute("INSERT INTO turns VALUES (?,1,'user',?,?)",
                   (name, name, "q" if name == "elsewhere" else "p"))
assert db.execute(sys.argv[1], ("p",)).fetchall() == [("ok", "ok")]
print("Successful turns only, both repair references retained")
