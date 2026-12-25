import fs from 'node:fs';
import assert from 'node:assert/strict';
const read=p=>fs.readFileSync(p+'.jsonl','utf8').trim().split('\n').map(s=>JSON.parse(s));
let all=[];
for(const [x,y] of [['base','android'],['candidate','android2'],['hold','androidhold'],['hold2','androidhold2']]){
 const a=read(x),b=read(y);assert.equal(a.length,b.length);assert(a.length);
 const total=(s,k)=>s.reduce((n,r)=>n+r[k],0);
 for(const [i,r] of a.entries()){
  const t=b[i];assert(t.android?.pass&&t.android.calls===t.steps&&t.android.peak>0);
  for(const k of ['id','variant','index','worker','taskHash','ops','read','diff','failedChecks','errors','repeated','stop','pass','fraction'])assert.deepEqual(r[k],t[k],r.id+' '+k);
 }
 const scored=b.filter(r=>r.pass!==null);
 console.log(x,{runs:b.length,pass:scored.filter(r=>r.pass).length,graded:scored.length,errors:total(b,'errors'),repeat:total(b,'repeated'),referenceMs:total(a,'ms'),androidMs:total(b,'ms')});
 all.push(...b);
}
const kb=all.map(r=>r.android.peak).sort((a,b)=>a-b);
console.log({sessions:all.length,calls:all.reduce((n,r)=>n+r.steps,0),peakKB:[kb[0],kb[Math.floor(kb.length/2)],kb.at(-1)]});
