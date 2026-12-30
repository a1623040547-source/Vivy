"""Exercise the actual notification routing queries against synthetic room records."""
from pathlib import Path
import re
import sqlite3
import unittest

SOURCE = (Path(__file__).resolve().parents[1] / "android/kernel/TaskNotice.java").read_text()


def query(name):
    return re.search(name + r' = """(.*?)"""', SOURCE, re.S).group(1)


class RoomNoticeTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.executescript("""
        CREATE TABLE room_orders(room,origin,source,thread,job,state,goal);
        CREATE TABLE turn_runs(job,thread,seq,status);
        CREATE TABLE turns(thread,seq,role,body,startJob);
        CREATE TABLE room_turns(scope,origin,thread,seq,job);
        CREATE TABLE room_agents(scope,thread);
        CREATE TABLE room_revisions(previous);
        CREATE TABLE room_reviews(job);
        INSERT INTO room_orders VALUES('r','u/slot','{}','worker','j','accepted','inspect');
        INSERT INTO turn_runs VALUES('j','worker',1,'Answered');
        INSERT INTO turns VALUES('worker',1,'user','inspect','j');
        INSERT INTO turns VALUES('front',7,'user','request','source');
        INSERT INTO room_turns VALUES('r','u','front',7,'source');
        INSERT INTO room_agents VALUES('r/concurrent','front');
        """)

    def route(self, job="j", worker="worker"):
        return self.db.execute(query("ROOM_ROUTE"), (job, worker)).fetchone()

    def source(self, room="r", uid="u", thread="front"):
        return self.db.execute(query("SOURCE"), (room, uid, thread)).fetchone()

    def test_current_assignment_only(self):
        self.assertEqual(self.route(), ("r", "u/slot", "{}", "Answered"))
        self.assertIsNone(self.route(job="other"))
        self.assertIsNone(self.route(worker="front"))
        for sql in ("INSERT INTO room_revisions VALUES ('j')", "INSERT INTO room_reviews VALUES ('j')",
                    "UPDATE room_orders SET state='forgotten'", "UPDATE turns SET body='changed'",
                    "UPDATE turn_runs SET seq=2"):
            with self.subTest(sql=sql):
                self.db.execute(sql)
                self.assertIsNone(self.route())
                self.db.rollback()

    def test_exact_source_after_switch_or_clear(self):
        self.assertTrue(self.source())
        self.assertIsNone(self.source(room="other"))
        self.assertIsNone(self.source(uid="other"))
        self.assertIsNone(self.source(thread="worker"))
        self.db.execute("UPDATE room_agents SET scope='r'")
        self.assertTrue(self.source())
        self.db.execute("UPDATE turns SET startJob='another'")
        self.assertIsNone(self.source())
        self.db.rollback()
        self.db.execute("DELETE FROM room_turns")
        self.assertIsNone(self.source())


if __name__ == "__main__":
    unittest.main()
