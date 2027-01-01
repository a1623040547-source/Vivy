"""Run from any directory with Python 3. Timings are observations, not UI budgets."""
from pathlib import Path
import re
import sqlite3
import time

android = Path(__file__).resolve().parents[1] / 'android'
menu = (android / 'app/ChatDirectory.kt').read_text()
history = (android / 'environment/SpaceHistory.java').read_text()
sessions = (android / 'kernel/Sessions.java').read_text()
headers = menu.split('CHAT_HEADERS="""', 1)[1].split('"""', 1)[0]
heads = ''.join(re.findall(r'"([^"]+)"', history.split('String HEADS =', 1)[1].split(';', 1)[0]))
db = sqlite3.connect(':memory:')
# No turns, blobs, attachments or source snapshots. A directory read must not
# silently acquire a dependency on any of these tables.
db.executescript("""
CREATE TABLE chats(id TEXT PRIMARY KEY,title TEXT,updated INTEGER,n INTEGER);
CREATE TABLE room_agents(scope TEXT PRIMARY KEY,thread TEXT UNIQUE NOT NULL);
CREATE TABLE chat_state(thread TEXT,k TEXT,v TEXT,PRIMARY KEY(thread,k));
CREATE TABLE space_context(thread TEXT PRIMARY KEY,scope TEXT,project TEXT);
CREATE TABLE space_nodes(scope TEXT,rev TEXT,item TEXT,parent TEXT,merged TEXT,title TEXT,
                         at INTEGER,data TEXT,sent INTEGER,PRIMARY KEY(scope,rev));
""")
for sql in re.findall(r'"(CREATE INDEX IF NOT EXISTS (?:chat_handoffs|chat_pins|chats_recent|space_\w+) [^"]+)"', sessions + history):
    db.execute(sql)

# Exercise the parked branch of the real relation query before paging headers.
relations = (android / 'kernel/ChatRelations.java').read_text()
parked = re.search(r"(SELECT thread,.*? FROM chat_state WHERE k='workspace[.]link')", relations)[1]
db.executemany("INSERT INTO chat_state VALUES(?,'task','pending')", [(str(i),) for i in range(10000)])
db.execute("INSERT INTO chat_state VALUES('7','workspace.link','origin')")
assert any('chat_handoffs' in r[3] for r in db.execute("EXPLAIN QUERY PLAN " + parked))
assert list(db.execute(parked)) == [('7', 'handoff', 'origin', '', '', '')]
db.execute("DELETE FROM chat_state WHERE k='workspace.link'")
assert not list(db.execute(parked))

# Identical timestamps cross page boundaries. Pinned rows span more than one page.
rows = [(str(i), 'Same title', i // 4, i % 3) for i in range(10000)]
db.executemany('INSERT INTO chats VALUES(?,?,?,?)', rows)
pins = {i for i in range(len(rows)) if i % 129 == 0}
db.executemany("INSERT INTO chat_state VALUES(?,'pin','1')", [(str(i),) for i in pins])
order = sorted(range(len(rows)), key=lambda i: (i in pins, rows[i][2], i), reverse=True)
expected = [(str(i), int(i in pins)) for i in order]
start = time.perf_counter()
for offset in range(0, len(rows), 65):
    actual = [(r[0], r[6]) for r in db.execute(headers, ('65', str(offset)))]
    if not offset:
        print('first 65 headers (ms)', round(1000 * (time.perf_counter() - start), 3))
    assert actual == expected[offset:offset + 65]
assert [r[0] for r in db.execute(headers, ('-1', '65'))] == [r[0] for r in expected[65:]]

# Pin the same title across a page boundary, then undo it. The row keeps its
# identity, unrelated pins survive and reserved room threads never enter the list.
db.execute("INSERT INTO chats VALUES('room','Same title',99999,2)")
db.execute("INSERT INTO room_agents VALUES('owner','room')")
pin_sql = re.search(r'"(INSERT OR REPLACE INTO chat_state SELECT id,.*?FROM chats WHERE id=\?)"',sessions)[1]
for target in ('room','1','1'):
    db.execute(pin_sql,(target,))
page = [(r[0],r[6]) for r in db.execute(headers,('-1','0'))]
after = pins | {1}
order = sorted(range(len(rows)), key=lambda i: (i in after, rows[i][2], i), reverse=True)
assert page == [(str(i), int(i in after)) for i in order]
db.execute("DELETE FROM chat_state WHERE thread=? AND k='pin'",('1',))
assert [(r[0],r[6]) for r in db.execute(headers,('-1','0'))] == expected
print('Pin/unpin: exact restoration, stable IDs, private room excluded')

# Independent siblings, a merge, and a parent in another scope with the same id.
db.executemany("INSERT INTO space_nodes(scope,rev,item,parent,merged) VALUES('local',?,'app/test',?,?)",
               [(str(i), str(i - 1), '') for i in range(3000)] +
               [('a', '2999', ''), ('b', '2999', ''), ('c', '2999', ''), ('m', 'a', 'b')])
db.execute("INSERT INTO space_nodes(scope,rev,item,parent,merged) VALUES('remote','d','app/test','c','')")
sql = "SELECT rev FROM space_nodes n WHERE scope='local' AND item='app/test'" + heads
start = time.perf_counter()
assert sorted(r[0] for r in db.execute(sql)) == ['c', 'm']
print('heads (ms)', round(1000 * (time.perf_counter() - start), 3))
for row in db.execute('EXPLAIN QUERY PLAN ' + sql):
    print(row[3])
