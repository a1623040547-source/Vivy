// Use the shipped worker. The only synthetic boundaries are the Android transport and model decisions.
const fs=require('node:fs'), assert=require('node:assert/strict');
const input=JSON.parse(fs.readFileSync(0,'utf8'));
const read=path=>fs.readFileSync('application/'+path,'utf8');
const script=JSON.parse(read('worker.json')).map(read).join('\n;\n');
const creator=JSON.parse(read('skills/skill_creator/skill.json'));
const observe=new Function("creator",script+'\n;session={state:{skills:[{id:creator.id,specs:creator.actionSpecs}]}}; return skillObservation;')(creator);
const limited=observe(creator.id,'search_public',{ok:false,code:'rate_limited',data:{http:429,retryAtUnixSeconds:123}});
assert.equal(limited.code,'rate_limit');
assert.equal(limited.data.retryAtUnixSeconds,123);
assert.match(limited.instruction,/requested Skill/);
const approval=observe(creator.id,'run_routine',{ok:false,code:'approval_required',data:{private:'excluded'}});
assert.equal(approval.ok,false);
assert.equal(approval.code,'approval_required');
assert.match(approval.instruction,/Skill Creator → Routines/);
assert.ok(!JSON.stringify(approval).includes('excluded'));
assert.equal(observe(creator.id,'save_routine',approval).code,'unavailable');
const missing={ok:false,code:'shared_workspace_required',data:{private:'excluded'}};
for(const action of ['routine','save_routine','run_routine']){
  const blocked=observe(creator.id,action,missing);
  assert.equal(blocked.code,missing.code);
  assert.equal(blocked.ok,false);
  assert.match(blocked.instruction,/original shared workspace/);
  assert.ok(!JSON.stringify(blocked).includes('excluded'));
}
assert.equal(observe(creator.id,'search_public',missing).code,'unavailable');
assert.equal(observe(creator.id,'save_routine',{ok:false,code:'unconfirmed'}).code,'unconfirmed');
const base='application/skills/formatter/';
const assets={
  [base+'skill.json']:JSON.stringify({schema:2,hostApi:1,runtime:'runtime',id:'formatter',version:'1.0.0',
    name:'Formatter',description:'Process plain text',actions:[],tools:{count:'count.json'},scripts:{report:'report.json'}}),
  [base+'count.json']:JSON.stringify({description:'Length',inputs:{text:'string'},
    steps:[{op:'size',value:{$arg:'text'}}],tests:[{args:{text:'abc'},expect:3}]}),
  [base+'report.json']:JSON.stringify({description:'Count text',inputs:{text:'string'},
    steps:[{as:'length',tool:'count',args:{text:{$arg:'text'}}}],tests:[{args:{text:'abc'},expect:{length:3}}]})
};
const state={provider:{model:'fixture',family:'openai'},config:{},skills:input.entries,decisionLimit:10,fullAccess:true};
if(input.external)state.project={id:'org.example.app',revision:'1',files:[]};
let latest, pending='', sent;
function prompt(frame){
  if(/^[+=]/.test(frame)){
    pending+=frame.slice(frame.indexOf(':')+1);
    if(frame[0]==='+')return String(pending.length);
    frame=pending;pending='';
  }
  const q=JSON.parse(frame);
  let value;
  switch(q.op){
    case 'state':value=state;break;
    case 'info':value={changes:[],id:1,code:1};break;
    case 'list':value=[];break;
    case 'progress':value=true;break;
    case 'request':latest=q;value=true;break;
    case 'skill':
      if(q.action==='fingerprint')value={ok:true,id:'0'.repeat(32)};
      else if(q.action==='assets')value={ok:true,assets,source:{}};
      else if(q.action==='resource'){
        sent=q;
        const ref=input.entries.find(e=>e.id===q.namespace).resources[q.name];
        value={ok:true,resource:JSON.parse(read('skills/vivy_core/skills/ui_preview/'+ref))};
      }
      else {sent=q;value=true;}
      break;
    default:throw Error('Unexpected bridge call '+q.op);
  }
  return JSON.stringify({value});
}
const receive=new Function('prompt','setTimeout',script+'\n;return receive;')(prompt,()=>{throw Error('retry')});
receive('start',{steps:0,profile:state.provider,messages:[],requirement:'Check the layout'});
assert.ok(latest);
const extensions=latest.extensions;
for(const action of input.actions||[]){
  const {testReply,...decision}=action;
  receive('decision',decision);
  if(action.action==='run')assert.match(latest.observation,/"length":6/);
  else if(action.action==='resource'){
    assert.equal(sent.scope,'active');
    assert.equal(sent.namespace,'ui_preview');
    assert.equal(sent.name,'html_review');
    assert.match(latest.observation,/preview_layers[.]py/);
  }
  else if(['routine','save_routine','run_routine'].includes(action.action)){
    assert.equal(sent.namespace,'skill_creator');
    assert.equal(sent.action,action.action);
    assert.equal(sent.owner,'root'); assert.equal(sent.name,'count');
    if(action.action==='run_routine')assert.equal(sent.input.stdin,'one\ntwo\n');
    if(action.action==='save_routine')assert.equal(sent.document.prompt,'Review');
    receive('skill',{namespace:sent.namespace,action:sent.action,...testReply});
    const observation=JSON.parse(latest.observation);
    assert.equal(observation.ok,true);
    assert.equal(observation.revision,'a'.repeat(64));
    assert.deepEqual(observation.data,testReply.data);
    if(sent.action!=='routine'){
      const receipt=Object.values(latest.checkpoint.turn.skillReceipts)[0];
      assert.equal(receipt.revision,observation.revision);
      assert.ok(!('data' in receipt));
      if(sent.action==='run_routine'){
        assert.equal(receipt.status,'executed');
        assert.equal(receipt.proof,testReply.proof);
        assert.match(receipt.proof,/^[0-9a-f]{64}$/);
        assert.equal(observe(creator.id,sent.action,{...testReply,proof:undefined}).code,'uncertain');
      }
    }
  } else if(action.action==='capabilities'){
    assert.equal(sent.namespace,'connection');
    assert.equal(sent.action,'capabilities');
    const data={configured:true,model:{selected:true,declaredInputs:null},imageGeneration:'unsupported'};
    receive('skill',{namespace:sent.namespace,action:sent.action,ok:true,data});
    assert.deepEqual(JSON.parse(latest.observation).data,data);
  } else if(['search_public','search','fetch'].includes(action.action)){
    assert.equal(sent.namespace,action.action==='search_public'?'skill_creator':'web');
    assert.equal(sent.action,action.action);
    assert.equal(sent.query??sent.url,action.query??action.url);
  } else {
    assert.equal(sent.namespace,'ui_preview');
    assert.deepEqual(sent.files,['android/app/Header.kt']);
    assert.equal(sent.component,'test.Header');
  }
}
process.stdout.write(JSON.stringify(extensions));
