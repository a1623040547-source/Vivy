import assert from 'node:assert/strict';
import {runInNewContext} from 'node:vm';
import {readFileSync} from 'node:fs';
import {createHash} from 'node:crypto';
const read=f=>readFileSync(new URL('../application/'+f,import.meta.url),'utf8');
const js=['evolution/skills','intelligence/skills','intelligence/interruption','intelligence/workflow','intelligence/agent','intelligence/evidence'].map(f=>read(f+'.js')).join('\n');
const manifest=JSON.parse(read('skills/skill_creator/skill.json'));
const action={namespace:'skill_creator',action:'run_routine',name:'echo',owner:'current',digest:'a'.repeat(64),input:{stdin:'fixture'},then:[{name:'count',digest:'b'.repeat(64),repeat:2}]};
let fails=0;
const baseline=process.argv.includes('--baseline');
function test(label,code,flags={},expectResume=true){
 const calls=[];
 const vm=runInNewContext(js+'\n({iterate,skillResult,skillAction,skillState,turnCheckpoint,get:()=>session,set:s=>session=s})',{
  call(name,p){
   if(name==='info')return {changes:[]};
   if(name==='state')return state;
   assert.equal(name,'skill');
   if(p.action==='fingerprint')return {id:createHash('sha256').update(p.value).digest('hex').slice(0,32)};
   calls.push(p);return {accepted:true,callId:'c'+calls.length};
  },waiting:'wait',next:x=>x,localText:s=>s,workNote(){},dialogueContext:()=>({}),stopWithNotice:s=>s,diagnostic:x=>x
 });
 const state=vm.skillState({config:{'agent.language':'en'},skills:[manifest],project:{id:'project',revision:1},target:{id:'project',path:'/project'}});
 vm.set({state,declined:new Set(),completedTools:new Set()});
 vm.skillAction(action);
 const op=vm.get().pendingSkill.key;
 const start={messages:[],steps:0,interrupted:true,resumeChain:true,interruptedOp:op,checkpoint:{project:{id:'project',revision:1},turn:{}},...flags};
 for(const k of ['declined','completed'])if(start.checkpoint.turn?.[k])start.checkpoint.turn[k]=[op];
 vm.iterate(start);
 const resumed=calls.length===2;
 let replay=false;
 if(baseline)expectResume=false;
 if(resumed){
  assert.deepEqual(Object.keys(calls[1]).sort(),['action','effectId','namespace','resumeChain']);
  assert.equal(calls[1].effectId,calls[0].effectId);
  const p={namespace:action.namespace,action:action.action,callId:'c2',ok:!code,code,proof:'d'.repeat(64),revision:'f'.repeat(64),verified:true,status:'executed'};
  vm.skillResult({...p,callId:'c1'});
  assert.equal(vm.get().pendingSkill.callId,'c2');
  vm.skillResult(p);
 }
 const before=calls.length;
 try{vm.skillAction(action)}catch(e){assert.match(e.message,/repeat|declined|read actions/)}
 replay=calls.length!==before;
 let ok=resumed===expectResume&&!replay;
 if(!ok)fails++;
 console.log(ok?'PASS':'FAIL',label,'resume='+resumed,'same effect reissued='+replay);
}
test('no host signal',null,{resumeChain:false},false);
test('different revision',null,{checkpoint:{project:{id:'project',revision:0}}},false);
test('completed',null);
test('already completed',null,{checkpoint:{turn:{completed:['OP']}}},false);
test('declined',null,{checkpoint:{turn:{declined:['OP']}}},false);
test('read-only checkpoint',null,{checkpoint:{turn:{readOnly:true}}},false);
for(const c of ['partial','unconfirmed','denied','approval_required','provider_unavailable','stale'])test(c,c);
test('read-only',null,{readOnly:true},false);
test('draft',null,{draftQuestion:true},false);
process.exitCode=Number(fails>0);
