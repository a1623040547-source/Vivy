"""Check the detached command's transaction predicate with synthetic room data."""
import re
import sqlite3
import unittest
from pathlib import Path


class ProjectLease(unittest.TestCase):
    def test_assignment(self):
        source = (Path(__file__).resolve().parents[1] / "android/environment/SharedSpace.java").read_text()
        query = source.split('db.rawQuery("SELECT 1 FROM room_orders o JOIN turn_runs r',1)[1].split('new String[]',1)[0]
        sql = 'SELECT 1 FROM room_orders o JOIN turn_runs r' + ''.join(query.split('"')[::2])
        db = sqlite3.connect(':memory:')
        db.executescript("""
            CREATE TABLE room_orders(thread,job,room,origin,state);
            CREATE TABLE room_revisions(previous);
            CREATE TABLE turn_runs(thread,job,status);
            CREATE TABLE space_context(thread,scope,project);
            INSERT INTO room_orders VALUES('t','a','m','chat','accepted');
            INSERT INTO turn_runs VALUES('t','a','Running');
            INSERT INTO space_context VALUES('t','@device','/local/app');
        """)
        args = ['t','a','m','chat','@device','/local/app']
        self.assertTrue(db.execute(sql,args).fetchone())
        for i in range(len(args)):
            wrong = args.copy()
            wrong[i] += '2'
            self.assertFalse(db.execute(sql,wrong).fetchone())
        for action in ["UPDATE turn_runs SET status='Cancelled'", "UPDATE room_orders SET state='cancelled'",
                       "INSERT INTO room_revisions VALUES('a')"]:
            db.execute(action)
            self.assertFalse(db.execute(sql,args).fetchone())
            db.rollback()
        db.close()


if __name__ == "__main__":
    unittest.main()
