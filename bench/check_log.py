"""Verify a synthetic Android session export locally, without model or endpoint access."""
import json,sys,pathlib
root=pathlib.Path(sys.argv[1])
data=(root/'session.jsonl').read_text()
rows=[json.loads(x) for x in data.splitlines()]
assert all(x not in data for x in ['Bearer','synthetic-private','reasoning_content','Authorization','api_key','Gateway.java','page transitions'])
assert len(set(r['session'] for r in rows))==1
assert all(a['seq']<b['seq'] for a,b in zip(rows,rows[1:]))
assert all(r['parent']==(r['session'] if r['kind']=='turn' else r['turn']) for r in rows)
events=[r for r in rows if r['kind']=='tool' and r['status']!='start']
assert [(r['code'],r['exitCode']) for r in events]==[('rg',127),('find+grep+sed',0)]
failed=[r for r in rows if r['kind']=='model' and r['status']=='error']
assert len(failed)==1 and failed[0]['http']==400 and failed[0]['seq']>events[-1]['seq']
assert failed[0]['code']=='tool_format/invalid_request_error'
for name in ['editreply0','whyreply0']:
 text=(root/(name+'.xml')).read_text()
 assert text.count('HTTP 400')==1 and text.count('Save log')==1 and 'synthetic-private' not in text
print(len(rows),'scoped events, ordered exits, error, privacy, one card before and after follow-up OK')
