// Cross-build replay. The frozen model tape and fixture must stay identical.
import assert from 'node:assert/strict';
import fs from 'node:fs';
const rows = file => fs.readFileSync(file,'utf8').trim().split('\n').map(JSON.parse);
const [old,updated] = process.argv.slice(2).map(rows);
assert.equal(old.length,updated.length);
assert.ok(old.length>=16);
for (let i=0;i<old.length;i++) {
 const a=old[i], b=updated[i];
 for (const key of ['id','mode','taskHash','index']) assert.equal(a[key],b[key]);
 assert.equal(a.mode,'replay');
 assert.notEqual(a.worker,b.worker);
 assert.equal(b.leak,false);
 if (a.id==='incident') {
  assert(a.rangeError && !b.rangeError && b.read.length && b.noDraft);
 } else {
  assert.equal(b.pass,true,b.id);
  if (b.id==='dependency') assert(b.linked && b.compiled);
  if (b.id==='repair') assert(b.failedChecks && b.checks>1);
  if (b.id==='resume') assert(b.restored);
 }
}
for(const data of [old,updated]){
 const scored=data.filter(r=>r.pass!=null);
 console.log(JSON.stringify({worker:data[0].worker,n:scored.length,passed:scored.filter(r=>r.pass).length,
  completion:scored.reduce((s,r)=>s+r.fraction,0)/scored.length,
  ...Object.fromEntries(['errors','repeated','confirmations','ms'].map(k=>[k,data.reduce((s,r)=>s+r[k],0)]))}));
}
