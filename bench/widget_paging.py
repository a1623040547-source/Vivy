"""Exercise the shipped widget queries on synthetic host tables. Run from the project root."""
import re,sqlite3,tempfile
from pathlib import Path

k=Path('android/kernel')
code=Path('android/bridge/WidgetRoute.java').read_text()
def sql(n):
 raw=code.split('String '+n+' = ',1)[1].split(';',1)[0]
 return ''.join(sql('SOURCE') if bit=='SOURCE' else bit[1:-1] for bit in re.findall(r'"[^"]+"|SOURCE',raw))
lookup,listing=sql('LOOKUP'),sql('LIST')
def find(thread,seq,job):return db.execute(lookup,(thread,str(seq),job)).fetchone()
with tempfile.TemporaryDirectory() as tmp:
 path=Path(tmp)/'test.db'
 db=sqlite3.connect(path)
 for table in ('chats','turns','room_agents','room_turns','room_orders','turn_runs'):
  source=(k/{'turn_runs':'TurnStore.java','room_orders':'RoomOrders.java'}.get(table,'Sessions.java')).read_text()
  ddl=re.search(r'"CREATE TABLE IF NOT EXISTS '+table+r'\(.*?\)"',source,re.S)[0]
  db.execute(re.sub(r'"\s*\+\s*"', '',ddl)[1:-1])
 db.execute('ALTER TABLE turns ADD COLUMN startJob TEXT')
 for t in ('A','B','private','delegate','room'):
  db.execute('insert into chats values(?,?,10,122)',(t,'Identical names'))
  for seq in range(1,123):
   db.execute('insert into turns values(?,?,?,?,?)',(t,seq,'user' if seq%2 else 'assistant','test','run'+str(seq)))
   if seq<121:db.execute("insert into turn_runs(thread,seq,job,status) values(?,?,?,'Answered')",(t,seq,'run'+str(seq)))
 db.execute("insert into room_agents values('module','private')")
 db.execute("insert into room_orders(thread) values('delegate')")
 db.execute("insert into room_turns(thread) values('room')")
 rows=[]
 limit=9223372036854775807
 for off in range(0,122,40):
  batch=db.execute(listing,(str(limit),)).fetchall()[:40]
  rows+=batch
  limit=batch[-1][-1]
  if off==0:
   db.execute("update chats set updated=222,n=123 where id='A'")
   db.execute("insert into turns values('A',123,'user','new','run123')")
   db.execute("update turn_runs set status='Completed' where seq=1")
 assert rows[-1][2]==1 and rows[-1][-1]==1 and not any(row[2]==123 for row in rows)
 assert db.execute(listing,('9223372036854775807',)).fetchone()[2]==123
 print('PASS changing chat order, appending a new user message and completing an old task during pagination')
 assert len(rows)==122 and len(set(x[:3] for x in rows))==122 and {x[0] for x in rows}=={'A','B'}
 assert find('A',121,'run121')==(None,) and find('A',3,'run3')==('Answered',) and find('B',3,'run3')==('Answered',)
 assert not find('A',2,'run2') and not find('A',3,'run5') and not find('private',3,'run3')
 print('PASS 122 public tasks over 4 pages, identical names and job IDs, active startJob, old turn, assistant excluded, three private room types excluded')
 db.execute("update turn_runs set job='replacement' where thread='A' and seq=3")
 db.commit();db.close();db=sqlite3.connect(path)
 assert find('A',3,'run3') is None and find('A',3,'replacement')==('Answered',)
 db.execute("delete from chats where id='A'")
 assert not find('A',3,'replacement') and find('B',3,'run3')
 print('PASS replacement, cold database reopen, deleted chat no fallback')
 db.close()
