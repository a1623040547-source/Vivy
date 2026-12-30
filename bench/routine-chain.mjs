// Exercise the installed action catalog and JS dispatch without a provider or Android service.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';
import {createHash} from 'node:crypto';
const read=path=>readFileSync(new URL('../application/'+path,import.meta.url),'utf8');
const skill=JSON.parse(read('skills/skill_creator/skill.json'));
let calls=0, request;
const env={waiting:true, call(name,args) {
  assert.equal(name,'skill');
  if (args.action==='fingerprint')
    return {id:createHash('sha256').update(args.value).digest('hex').slice(0,32)};
  calls++;
  request=args;
  return {accepted:true,callId:'call'};
}};
const tools=runInNewContext(read('evolution/skills.js')+'\n'+read('intelligence/skills.js')+
  '\n({skillAction,skillState,skillReceipt,skillObservation})',env);
const state=tools.skillState({skills:[skill]});
function invoke(then) {
  env.session={state, declined:new Set(),completedTools:new Set()};
  const before=calls;
  const args={namespace:'skill_creator',action:'run_routine',owner:'current',name:'echo',digest:'a'.repeat(64),
    input:{stdin:'a\nb\n'}};
  if(then!==undefined)args.then=then;
  tools.skillAction(args);
  assert.equal(calls,before+1);
  return request.effectId;
}
const b={name:'count',digest:'b'.repeat(64)},c={name:'trim',digest:'c'.repeat(64)};
const single=invoke(), id=invoke([b,c]);
assert.equal(request.then[0].digest,b.digest);
assert.equal(request.input.stdin,'a\nb\n');
assert.notEqual(single,id);
const gated=invoke([{...b,when:'empty'},c]);
assert.equal(request.then[0].when,'empty');
assert.notEqual(gated,id);
assert.notEqual(invoke([{...b,when:'empty',repeat:2},c]),gated);
assert.equal(request.then[0].repeat,2);
assert.notEqual(invoke([{...b,when:'nonempty'},c]),gated);
assert.notEqual(invoke([c,b]),id);
assert.equal(invoke([{digest:b.digest,name:b.name},c]),id);
const raw={ok:true,status:'executed',proof:'e'.repeat(64),revision:'f'.repeat(64),verified:true,data:{output:'2',steps:[b,c]}};
assert.equal(tools.skillObservation('skill_creator','run_routine',raw).data.output,'2');
assert.equal(tools.skillReceipt('skill_creator','run_routine',raw).data,undefined);
assert.throws(()=>invoke(null),/step list/);
state.skills[0].specs.run_routine.fields.pop();
assert.throws(()=>invoke([b]),/step list/);
console.log('PASS Routine skill dispatch, ordered identity, volatile output and stale catalog rejection');
