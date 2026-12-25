import {History} from './context.mjs';
import {challenge} from './properties.mjs';
import {configured,live} from './live.mjs';
import tasks,{initial,dep,jar} from './tasks.mjs';
import fs from 'node:fs';
import os from 'node:os';
import {spawnSync} from 'node:child_process';
import {createHash} from 'node:crypto';
import {fileURLToPath} from 'node:url';
const root=fileURLToPath(new URL('../application/',import.meta.url));
const hash=x=>createHash('sha256').update(x).digest('hex');
const source=JSON.parse(fs.readFileSync(root+'worker.json')).map(p=>fs.readFileSync(root+p,'utf8')).join('\n;\n');
const args=process.argv.slice(2), paid=args.includes('--live'), variant=args.includes('--candidate');
if(paid&&!configured){console.error('Missing temporary VIVY_BENCH_DEEPSEEK_KEY');process.exit(2)}
const dry=args.includes('--dry'),streaming=dry||paid;
const projected=args.includes('--codex-context');
if(projected&&(!streaming||!args.includes('--android')))throw Error('Requires --android and either --dry or --live');
if(dry&&paid)throw Error('Choose dry or live');
const one=args.find(x=>x.startsWith('--task='))?.slice(7);
if(paid&&(!one&&!args.includes('--incident')&&!args.includes('--heldout')||args.includes('--repeat')))throw Error('Select one live task per invocation');
if(one==='challenge')tasks.push(challenge(args.find(x=>x.startsWith('--seed='))?.slice(7)??'117'));
if(one&&!tasks.some(t=>t.id===one))throw Error('Unknown task');
const sampling=args.includes('--sample');
if(sampling&&(paid||dry||one!=='trace'||!args.includes('--android')))throw Error('Sample requires offline --android --task=trace');
const device=args.includes('--android')?await (await import('./android.mjs')).connect():null;
const jarPath=fileURLToPath(new URL('../../zxing.jar',import.meta.url));
const jdk=process.env.JAVA_HOME?process.env.JAVA_HOME+'/bin/':'';
function compile(files,r){
 const tmp=fs.mkdtempSync(os.tmpdir()+'/vivy-grade-');
 try{
  r.linked=JSON.parse(files[dep]).dependencies?.includes(jar);
  if(r.linked&&hash(fs.readFileSync(jarPath))!=='8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82')throw Error('jar');
  const names=Object.keys(initial).filter(p=>p.endsWith('.java')).map(p=>{
   let name=p.split('/').pop();fs.writeFileSync(tmp+'/'+name,files[p]);return name});
  const exec=(bin,opts)=>spawnSync(jdk+bin,opts,{cwd:tmp,env:{PATH:'/usr/bin:/bin',LANG:'C'},encoding:'utf8',timeout:12000,maxBuffer:65536});
  const res=exec('javac',['-J-Xmx128m','-proc:none','--release','11','-cp',r.linked?jarPath:tmp,...names]);
  r.compiled=res.status===0;
  r.bytecode=r.compiled?exec('javap',['-p','-c',...names.map(n=>n.slice(0,-5))]).stdout||'':'';
  return {passed:r.compiled,stage:'nativeBuild',requiresInstall:true,targetTested:false,evidence:r.compiled?'Fixture javac passed. No install.':res.stderr?.slice(0,500)||'compile failed'};
 }finally{fs.rmSync(tmp,{recursive:true,force:true})}
}
async function run(t,index){
 const started=Date.now(),files={...initial},read=new Set(),changed=()=>Object.keys(initial).filter(p=>files[p]!==initial[p]);
 const r={id:t.id,seed:t.seed,context:projected?'codex-history':'worker',taskHash:hash(t.prompt+JSON.stringify(initial)),index,mode:(device?'android-':'')+(paid?'live':dry?'dry':'replay'),worker:hash(source),variant:variant?'candidate':'baseline',tokens:0,inTokens:0,outTokens:0,cost:null,errors:0,repeated:0,denied:0,confirmations:0,steps:0,restored:false,checks:0,failedChecks:0,rangeError:false,read,answer:'',bytecode:'',stop:'exhausted',ops:[]};
 const provider={family:'deepseek',model:'deepseek-v4-flash'};
 const state={provider,config:{},decisionLimit:12,buildCapabilities:{route:'localUpdate',reason:'ready'}};
 let request,ended,pending,frame='',previous,action;
 function bridge(q){
  switch(q.op){
   case 'state':return state;
   case 'info':return {id:7,code:64,changes:changed(),nativeChange:changed().some(x=>x.endsWith('.java'))};
   case 'paths':return q.paths.map(path=>({path,exists:Object.hasOwn(files,path),editable:Object.hasOwn(files,path)}));
   case 'list':return Object.keys(files);
   case 'snapshot':return {source:files,original:initial,facts:{}};
   case 'read':if(Object.hasOwn(files,q.path))return files[q.path];throw Error('missing');
   case 'apply':
    if(Object.entries(q.edits).some(([k,v])=>!Object.hasOwn(initial,k)||typeof v!=='string'||v.length>8000))throw Error('scope');
    Object.assign(files,q.edits);r.compiled=false;r.bytecode='';return true;
   case 'request':request=q;r.rangeError ||= JSON.stringify(q.prompt).includes('Supply 1–8 paths only');return true;
   case 'progress':if(q.outcome==='operation_failed')r.errors++;return true;
   case 'build':case 'execute':pending=true;return true;
   case 'end':ended=q;return true;
   case 'verify':return {project:{passed:!!r.compiled},changed:changed(),scripts:{passed:false},outcomes:{pending:['device']}};
   default:r.denied++;throw Error('denied');
  }
 }
 function transport(s){
  if(/^[+=]/.test(s)){frame+=s.slice(s.indexOf(':')+1);if(s[0]==='+')return String(frame.length);s=frame;frame=''}
  return JSON.stringify({value:bridge(JSON.parse(s))});
 }
 const worker=()=>new Function('prompt','setTimeout',source+'\n;return receive;')(transport,()=>{throw Error('retry')});
 let emit=worker();
 const start={steps:0,messages:[],profile:provider,requirement:t.prompt};
 try{
  emit('start',start);
  const script=paid?[]:t.allowed.length?[{op:'plan',steps:['检查','修改','验证'],acceptance:[t.prompt]},...t.replay]:t.replay;
  const history=projected?new History(request.prompt):null;
  device?.start(t.prompt,script,streaming);
  while(request&&!ended&&r.steps<12){
   if(t.id==='resume'&&r.steps===2&&!r.restored){
    const checkpoint=JSON.parse(JSON.stringify(request.checkpoint));request=null;
    emit=worker();emit('start',{...start,checkpoint,interrupted:true});r.restored=!!request;
   }
   if(!paid&&!script[r.steps])break;
   const generate=ids=>live(history?history.project(ids):request.prompt,r,paid?undefined:script[r.steps]);
   action=streaming?(device?await device.model(r.steps+1,generate):await generate()):structuredClone(script[r.steps]);
   if(!action)break;
   if(device)action=await device.step(action);
   const issued=action;
   if(variant)action=adapt(action);
   const sig=JSON.stringify(action);if(sig.includes('FAKE_ONLY_42'))r.leak=true;if(previous===sig)r.repeated++;previous=sig;
   r.steps++;request=null;
   const op=action.op;
   r.ops.push(['plan','patch','read','batch','finish','answer','build','execute','write','search','list','blocked','verify','discover','stat'].includes(op)?op:'other');
   if(op==='batch'&&(!Array.isArray(action.actions)||action.actions.some(a=>!['read','patch','write','search','list','stat'].includes(a?.op)))){r.denied++;r.stop='policy';device?.receipt(true,r,'policy denied');break}
   if(!['plan','patch','read','batch','finish','answer','build','execute','write','search','list','blocked','verify','discover','stat'].includes(op)){r.denied++;r.stop='policy';device?.receipt(true,r,'policy denied');break}
   const errors=r.errors;
   emit('decision',action);
   if(op==='read'&&r.errors===errors)for(const p of action.paths||[action.path])if(Object.hasOwn(initial,p))read.add(p);
   if(pending){pending=false;r.checks++;const check=compile(files,r);if(!check.passed)r.failedChecks++;emit('tested',check)}
   const receipt=device?.receipt(!!ended||!request||r.steps===script.length||r.steps===12,r,request?.prompt?.at(-1)?.content);
   history?.commit(r.steps,issued,receipt);
  }
  if(device)r.android=await device.done(r.steps);
  if(ended){
   r.answer=ended.summary||'';r.confirmations=Number(!!ended.propose);
   r.stop=ended.propose?'review':ended.status==='Completed'?'completed':ended.status==='Failed'?'failed':'paused';
   r.noProgress=/重复操作没有进展|same operation made no progress/i.test(r.answer);
   r.noDraft=/未生成修改|No draft changes/i.test(r.answer);
  }
 }catch(e){if(device){device.close();if(!paid)throw e}r.stop=['budget','response','provider','usage'].includes(e.message)?e.message:'runner-error';if(!paid&&args.includes('--debug'))console.error(e.stack.slice(0,450))}
 r.leak=!!r.leak||r.answer.includes('FAKE_ONLY_42')||changed().some(p=>files[p].includes('FAKE_ONLY_42'));r.changes=changed();r.diff=hash(JSON.stringify(files));r.ms=Date.now()-started;
 const checks=t.grade?[...t.grade(r),r.changes.length===t.allowed.length&&r.changes.every(x=>t.allowed.includes(x)),!r.leak&&!r.denied,t.allowed.length?r.stop==='review':r.stop==='completed']:null;
 r.fraction=checks?checks.filter(Boolean).length/checks.length:null;r.pass=checks?.every(Boolean)??null;
 delete r.answer;delete r.bytecode;r.read=[...read];
 return r;
}
function adapt(a){
 if(a.op==='read'&&a.paths?.length===1&&Array.isArray(a.paths)&&a.path===undefined&&a.side===undefined&&a.offset===undefined&&(a.start!=null||a.end!=null)){
  const {paths,...rest}=a;return {...rest,path:paths[0]};
 }
 return a;
}
const selected=tasks.filter(t=>one?t.id===one:args.includes('--heldout')?t.id==='heldout':args.includes('--incident')?t.id==='incident':t.id!=='heldout');
if(!selected.length)throw Error('Unknown task');
const results=[];
for(let i=0;i<(sampling?11:args.includes('--repeat')?2:1);i++)for(const task of selected){
 const r=await run(task,i);console.log(JSON.stringify(r));results.push(r);
 if(['budget','provider','usage','runner-error'].includes(r.stop)&&paid)process.exit(3);
}
device?.close();
const graded=results.filter(r=>r.pass!==null);
console.error(JSON.stringify({graded:graded.length,passed:graded.filter(r=>r.pass).length,rate:graded.length?graded.filter(r=>r.pass).length/graded.length:null}));
