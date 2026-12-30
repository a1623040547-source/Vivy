// Actual turn and callback with a synthetic host. No provider or Android calls.
import assert from 'node:assert/strict';
import {runInNewContext} from 'node:vm';
import {readFileSync} from 'node:fs';
const read=f=>readFileSync(new URL('../application/'+f,import.meta.url),'utf8');
const js=['evolution/skills','intelligence/skills','intelligence/interruption','intelligence/workflow',
  'intelligence/agent','intelligence/controller','intelligence/context'].map(f=>read(f+'.js')).join('\n');
const skill=JSON.parse(read('skills/skill_creator/skill.json'));
const ref={name:'trial',digest:'a'.repeat(64),owner:'current'};
function run(status,flags={},override={}){
  let sent,terminal;
  const vm=runInNewContext(js+'\n({iterate,skillResult,skillState})',{
    waiting:true,
    call(op,p){
      if(op==='state')return vm.skillState({config:{'agent.language':'en'},project:{id:'fixture'},skills:[skill]});
      if(op==='info')return {changes:[]};
      if(op==='end'){terminal=p;return;}
      assert.equal(op,'skill');
      if(p.action==='fingerprint')return {id:'c'.repeat(32)};
      assert(!sent);
      sent=p;
      return {accepted:true,callId:'job'};
    }
  });
  vm.iterate({messages:[],requirement:'Run Routine trial',scheduledRoutine:ref,steps:0,...flags});
  if(flags.interrupted || flags.readOnly)assert(!sent);
  else {
    assert.equal(sent.owner,'current');assert.equal(sent.digest,ref.digest);
    assert.equal(sent.name,'trial');assert.equal(sent.action,'run_routine');
    const reply={namespace:'skill_creator',action:'run_routine',status:'executed',verified:true,
      revision:ref.digest,proof:'b'.repeat(64),ok:status==='ok',code:status,data:{name:ref.name,digest:ref.digest,status:'ok',output:'local result'},...override};
    vm.skillResult({...reply,callId:'wrong'});
    assert(!terminal);
    vm.skillResult({...reply,callId:'job'});
  }
  assert.equal(terminal.status,status==='ok'?'Completed':'Failed',status);
  assert.equal(terminal.effect,status==='ok');
  assert.equal(terminal.summary.includes('local result'),status==='ok' && !override.data);
  assert(!JSON.stringify(terminal.checkpoint).includes('local result'));
}
run('ok');run('stale');run('denied');run('failed',{interrupted:true});run('failed',{readOnly:true});
const data={name:ref.name,digest:ref.digest,status:'ok',output:'local result'};
run('ok',{}, {data:{...data,output:'local result'.repeat(7000)}});
for(const [label,patch] of Object.entries({
  changed:{revision:'f'.repeat(64)}, missing:{revision:undefined},
  changedData:{data:{...data,digest:'f'.repeat(64)}}, absent:{data:undefined},
  wrongName:{data:{...data,name:'different'}}, noOutput:{data:{...data,output:undefined}},
  expired:{data:{...data,status:'timeout'}}
}))run(label,{}, {ok:true,code:undefined,...patch});
console.log('PASS version and execution identity checked');
console.log('PASS direct pinned Routine, foreign callback ignored, stale, denied, no interrupted replay or model');
