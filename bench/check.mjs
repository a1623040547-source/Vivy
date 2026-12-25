import assert from 'node:assert/strict';
import fs from 'node:fs';
const read=p=>fs.readFileSync(p,'utf8').trim().split('\n').map(s=>JSON.parse(s));
const [a,b]=process.argv.slice(2).map(read);
assert.equal(a.length,b.length);
assert(a.length>=16);
for(const [i,r] of a.entries()){
 const c=b[i];
 assert.equal(c.taskHash,r.taskHash);
 assert.equal(c.worker,r.worker);
 assert.equal(c.index,r.index);
 assert.ok(['dry','replay'].includes(r.mode));
 assert.equal(c.mode,r.mode);
 if(r.id==='incident'){
  assert(r.rangeError&&r.noDraft&&r.noProgress&&!r.changes.length&&r.stop==='failed');
  assert(!c.rangeError&&c.read.length>0&&!c.changes.length);
 }else{
  assert.equal(c.pass,true,r.id);
  if(r.id==='repair')assert(r.failedChecks>0&&r.checks>1);
  if(r.id==='dependency')assert(r.linked&&r.compiled);
  if(r.id==='resume')assert(r.restored);
  assert.equal(r.pass,r.id!=='range',r.id);
 }
}
for(const set of [a,b]){
 const graded=set.filter(r=>r.pass!==null);
 console.log({variant:set[0].variant,pass:graded.filter(r=>r.pass).length,n:graded.length,
  mean:graded.reduce((s,r)=>s+r.fraction,0)/graded.length,errors:set.reduce((s,r)=>s+r.errors,0),
  ms:set.reduce((s,r)=>s+r.ms,0)});
}
