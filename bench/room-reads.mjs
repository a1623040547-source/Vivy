// Exercise the same project adapter and bounded reader used by a room worker.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';
const source = path => readFileSync(new URL('../application/'+path, import.meta.url), 'utf8');
const files = {one:'first',two:'second',large:'x'.repeat(12001),bad:'changed'};
const project = {id:'p',revision:'rev',files:Object.keys(files)};
const session = {projectId:'p',researchOnly:true,readOnly:true,state:{project},seen:new Set()};
let calls=0;
const decide=runInNewContext(source('evolution/workspace.js')+'\n'+source('intelligence/project.js')+
    '\nprojectDecision',{environment:{register(){}},session,next:x=>x,call:(name,{action,path,paths,revision,also,query})=>{
  assert.equal(name,'project');
  if(action==='search')return {query,also,revision};
  assert.equal(action,'read');
  if(paths){
    assert.equal(revision,'rev');
    return {files:paths.map(path=>({path,revision})),partial:true};
  }
  calls++;
  if(!Object.hasOwn(files,path))return {error:'missing'};
  return {path,body:files[path],revision:path==='bad'?'new':'rev'};
}});
assert.match(decide({op:'list'}).instruction,/Inspect/);
const group=paths=>decide({op:'project',action:'read',paths});
const bound=group(['one','two']);
assert.equal(bound.files[0].path,'one');
assert.equal(bound.partial,true);
assert.equal(session.seen.size,0);
assert.throws(()=>decide({op:'write',path:'one',body:'replace'}),/inspection only/);
const search=()=>decide({op:'project',action:'search',query:'open',also:['close']});
assert.equal(search().revision,'rev');
assert.equal(search().also[0],'close');
assert.equal(session.seen.size,0);
session.researchOnly=false;
assert.equal(search().also,undefined);
const result=group(['one','two','one']);
assert.equal(calls,2);
assert.equal(result.files.length,2);
assert.equal(result.files[0].body,'first');
assert.equal(result.files[1].body,'second');
assert.equal(result.partial,undefined);
session.seen.clear();
for(const end of ['bad','missing']){
  assert.throws(()=>group(['one',end]),/Revision changed|missing/);
  assert.equal(session.seen.size,0);
}
const page=group(['large','one']);

assert.equal(page.files[0].next,12000);
assert.equal(session.seen.has('large'),false);
session.readOnly=true;
assert.throws(()=>decide({op:'write',path:'one',body:'replace'}),/inspection only/);
console.log('Grouped read, deduplication, pagination, revision failure and read-only boundary passed.');
// A review can only read this exact file once per request. Reserve the repeat flag.
const pack=runInNewContext(source('intelligence/context.js')+'\npackObservation');
const overhead=JSON.stringify({path:'one',body:'',revision:'rev',repeat:true}).length;
for(const extra of [0,1]){
  files.one='x'.repeat(10500-overhead+extra);
  const read=decide({op:'project',action:'read',path:'one'});
  const receipt=JSON.parse(pack({history:[{...read,repeat:true}],lastObservation:1,observations:new Map([[1,read]])},10500));
  if(extra) assert.equal(receipt.partial,true);
  else assert.equal(receipt.body,files.one);
}
console.log('PASS exact 10500 observation and one-unit overflow through projectRead + packObservation');
