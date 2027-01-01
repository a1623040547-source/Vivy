"""Replay the production SQLite predicates with a delayed workspace queue."""
import re
import sqlite3
import unittest
from pathlib import Path


class PublicOwner(unittest.TestCase):
    def test_accepted_steer_consumes_only_matching_input(self):
        source = (Path(__file__).resolve().parents[1] / "android/kernel/Sessions.java").read_text()
        sql = re.search(r'"(DELETE FROM kv WHERE k=\'composer\' AND v=[^"]+)"', source).group(1)
        db = sqlite3.connect(":memory:")
        db.execute("CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT)")
        db.executemany("INSERT INTO kv VALUES (?,?)", [("composer", " first "), ("context.id", "A")])
        for args, count in [((" first ", "B"),0), (("older", "A"),0),
                            ((" first ", "A"),1), ((" first ", "A"),0)]:
            self.assertEqual(db.execute(sql, args).rowcount, count)
        self.assertEqual(db.execute("SELECT v FROM kv").fetchall(), [("A",)])

    def test_resume_uses_original_native_owner(self):
        java = (Path(__file__).resolve().parents[1] / "android/kernel/TurnStore.java").read_text()
        query = java.split('static boolean steeredResume', 1)[1].split(';', 1)[0]
        sql = "".join(re.findall(r'"([^"]+)"', query))
        db = sqlite3.connect(":memory:")
        db.executescript("""
            CREATE TABLE turn_public(thread,seq,job,item,body);
            CREATE TABLE trace_alias(thread,seq,job,project,nativeThread);
            CREATE TABLE turns(thread,seq,role);
            INSERT INTO trace_alias VALUES ('a',1,'x','old','old'),('a',1,'x','p','native');
            INSERT INTO turn_public VALUES ('a',1,'x','steer:id','receipt'),('a',1,'x','comment:q','noise');
            INSERT INTO turns VALUES ('a',1,'user'), ('a',2,'assistant'), ('b',3,'user');
        """)
        for other in [('b',1,'x'),('a',2,'x'),('a',1,'y')]:
            self.assertEqual(db.execute(sql,other).fetchall(),[])
        args=('a',1,'x')
        self.assertEqual(db.execute(sql,args).fetchall(),[('receipt','p','native',0)])
        db.execute("INSERT INTO turns VALUES ('a',4,'user')")
        self.assertEqual(db.execute(sql,args).fetchone()[-1],1)
        db.close()

    def test_cancel_and_reuse(self):
        java = (Path(__file__).resolve().parents[1] / "android/kernel/TurnStore.java").read_text()
        guard = java.split("String owner = ", 1)[1].split(";", 1)[0]
        terms = re.findall(r'"([^"]*)"', guard)
        self.assertEqual(terms[-4:-2], ["partial-", "steer:"])
        owner = "".join(terms[:-4])
        insert = re.search(r'"(INSERT OR IGNORE INTO turn_public[^"]+)"\+owner', java).group(1)
        update = "UPDATE turn_public SET body=? WHERE " + re.search(
            r'update\("turn_public",values,"([^"]+)"\+owner', java).group(1)
        db = sqlite3.connect(":memory:")
        db.executescript("""
            CREATE TABLE turn_public(thread,seq,job,item,body,UNIQUE(thread,job,item));
            CREATE TABLE turns(thread,seq,role,startJob);
            CREATE TABLE turn_runs(thread,seq,job,status);
            INSERT INTO turns VALUES ('a',1,'user','x'),('b',1,'user','y');
        """)

        def publish(thread, job, item):
            args = (thread, 1, job)
            end = terms[-2] if item.startswith(tuple(terms[-4:-2])) else terms[-1]
            return db.execute(insert + owner + end, (*args, item, "original", *args)).rowcount

        self.assertEqual(publish("a", "x", "render"), 1)
        self.assertEqual(publish("b", "x", "comment:wrong"), 0)
        db.execute("INSERT INTO turn_runs VALUES ('a',1,'x','Cancelled')")
        self.assertEqual(publish("a", "x", "comment:late"), 0)
        self.assertEqual(publish("a", "x", "partial-1"), 1)
        args = ("a", 1, "x")
        self.assertEqual(db.execute(update + owner + terms[-1], ("changed", *args, "render", *args)).rowcount, 0)
        db.execute("UPDATE turn_runs SET job='z',status='Running'")
        self.assertEqual(publish("a", "x", "partial-2"), 0)
        self.assertEqual(publish("a", "z", "comment:new"), 1)
        for status in ("Completed", "Provider failed", "Failed", "Cancelled"):
            db.execute("UPDATE turn_runs SET status=?", (status,))
            item = "steer:" + status
            self.assertEqual(publish("a", "z", item), 1, status)
            self.assertEqual(publish("a", "z", item), 0)
            self.assertEqual(publish("b", "z", item), 0)
            self.assertEqual(publish("a", "x", item), 0)
            self.assertEqual(publish("a", "z", "comment:"+status), 0)
        db.close()


if __name__ == "__main__":
    unittest.main()
