// Disposable official app-server protocol runs. Never inherit a model account.
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {strict as assert} from 'node:assert';
import {readdirSync, readFileSync} from 'node:fs';
import {join} from 'node:path';
const option = name => process.argv.slice(2).find(x=>x.startsWith('--'+name+'='))?.split('=').slice(1).join('=');
const task = option('task') ?? 'trace';
const began = Date.now();
if (task==='trace' || task==='resume') {
  const result=spawnSync('python3',[fileURLToPath(new URL('./native-resume.py',import.meta.url)), task],
    {env:{PATH:process.env.PATH},timeout:60000,encoding:'utf8'});
  assert.equal(result.status,0,result.stderr);
  assert.match(result.stdout,/PASS/);
  console.log(JSON.stringify({task,mode:'scripted-provider',engine:'codex app-server',requests:result.stdout.match(/^model /gm)?.length,
    ms:Date.now()-began,passed:true}));
} else if(task==='device') {
  // Read only synthetic Chat Completions bodies from a disposable device run.
  const dir=option('captures');
  const rows=readdirSync(dir).filter(f=>f.endsWith('.req')).sort((a,b)=>a.localeCompare(b,'en',{numeric:true})).map(f=>JSON.parse(readFileSync(join(dir,f))));
  assert(rows.length>1);
  const actions=new Map(), receipts=new Set(), names=new Set();
  let selected=false, revoked=false;
  for (const {messages,tools} of rows) {
    const current=new Set(tools.map(t=>t.function.name));
    if (selected && !current.has('selected_app')) revoked=true;
    selected ||= current.has('selected_app');
    for (const m of messages) {
      for(const t of m.tool_calls??[]) {
        assert(t.id && t.function.name);
        if (actions.has(t.id)) assert.deepEqual(actions.get(t.id),t.function);
        actions.set(t.id,t.function);
        names.add(t.function.name);
      }
      if(m.role==='tool') {
        assert(actions.has(m.tool_call_id) && m.content.length);
        receipts.add(m.tool_call_id);
      }
    }
  }
  assert(actions.size && receipts.size===actions.size);
  if(option('skills')==='required') assert(selected && revoked && names.has('selected_app'));
  console.log(JSON.stringify({task,mode:'captured',requests:rows.length,calls:actions.size,receipts:receipts.size,revoked,passed:true}));
} else throw Error('Expected trace, resume or device');
