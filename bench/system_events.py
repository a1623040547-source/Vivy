"""Offline SQLite replay of the production event fences. Android observations are synthetic.
Run python3 bench/system_events.py. Also run node bench/scheduled-routine.mjs.
"""
import json
import re
import sqlite3
import tempfile
from pathlib import Path

src = (Path(__file__).resolve().parents[1] / 'android/kernel/Schedules.kt').read_text()
def sql(pattern):
    return re.search(pattern, src)[1].replace('$TABLE', 'agent_schedule')

create = sql(r'"(CREATE TABLE IF NOT EXISTS \$TABLE[^"]*)"')
add_ref = sql(r'"(ALTER TABLE \$TABLE ADD COLUMN routineRef TEXT)"')
match = sql(r'update\(TABLE,values,"([^"]+waiting[^"]+)"')
claim = sql(r'update\(TABLE,values,"([^"]+armed[^"]+)"')
result = sql(r'"(UPDATE \$TABLE SET last=[^"]+)"')
power, online = re.findall(r'const val (?:POWER|ONLINE)="([^"]+)"', src)
with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp)/'rules.db'
    db = sqlite3.connect(path)
    db.execute(create)
    def subscribe(event, thread='one', state='waiting'):
        return db.execute("INSERT INTO agent_schedule(thread,event,state,due,period) VALUES(?,?,?,10,0)",
                          (thread, event, state)).lastrowid
    old = subscribe('named')
    db.execute(add_ref)
    hot, net, deleted, paused = (subscribe(power), subscribe(online,'two'), subscribe(power), subscribe(power))
    ref = json.dumps(dict(owner='current',name='trial',digest='b'*64))
    db.execute("UPDATE agent_schedule SET routineRef=? WHERE id=?", (ref, hot))
    db.commit()
    db.close()
    db = sqlite3.connect(path)
    def observe(i, event, thread='one', rev=1):
        return db.execute("UPDATE agent_schedule SET state='armed',revision=revision+1,due=11 WHERE "+match,
                          (i,thread,rev,event)).rowcount
    def take(i, rev):
        return db.execute("UPDATE agent_schedule SET state='done',revision=revision+1,job='run' WHERE "+claim,
                          (i,rev)).rowcount
    assert not observe(old,power) and not observe(net,power,'two') and not observe(hot,power,'two')
    assert not take(hot,1)
    db.execute('DELETE FROM agent_schedule WHERE id=?',(deleted,))
    db.execute("UPDATE agent_schedule SET state='paused',revision=revision+1 WHERE id=?",(paused,))
    assert not observe(deleted,power) and not observe(paused,power) and not observe(paused,power,rev=2)
    assert observe(hot,power) and not observe(hot,power)
    assert observe(net,online,'two')
    db.execute('DELETE FROM agent_schedule WHERE id=?',(net,))
    db.commit()
    db.close()
    db = sqlite3.connect(path)
    assert not take(net,2) and not take(hot,1)
    assert take(hot,2) and not take(hot,2)
    assert db.execute(result,('Completed','run')).rowcount==1
    assert db.execute("SELECT last,job,due,routineRef FROM agent_schedule WHERE id=?",(hot,)).fetchone()==('Completed','run',11,ref)
    assert db.execute("SELECT state,routineRef FROM agent_schedule WHERE id=?",(old,)).fetchone()==('waiting',None)
    db.close()
print('PASS SQLite migration, cold reopen before/after match, wrong event/thread, pause, delete before/after match, duplicate claim and result')
