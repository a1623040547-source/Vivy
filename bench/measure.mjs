import fs from 'node:fs';
import assert from 'node:assert/strict';
const dir=process.argv[2];
const read=p=>fs.readFileSync(p+'.jsonl','utf8').trim().split('\n').map(s=>JSON.parse(s));
const stats={};
const all=[];
for(const id of ['base','candidate','hold','hold2','401','7117','livewire']){
 const rows=read(dir+'/'+id);
 const expected=id==='livewire'?read('v2base').filter(r=>r.id==='repair'&&!r.index):read('v2'+id);
 assert.equal(rows.length,expected.length);
 assert(rows.length>0);
 for(const [i,r] of rows.entries()){
  assert(r.android?.pass&&r.android.calls===r.steps&&r.android.peak>=r.android.rss&&r.android.rss>0);
  for(const k of ['id','seed','variant','index','worker','taskHash','ops','read','diff','failedChecks','errors','repeated','stop','pass','fraction','restored','leak','denied','rangeError','noProgress'])
   assert.deepEqual(r[k],expected[i][k],id+' '+r.id+' '+k);
  all.push(r);
 }
 stats[id]={runs:rows.length,graded:rows.filter(r=>r.pass!==null).length,passed:rows.filter(r=>r.pass).length};
}
function distribution(key){
 const xs=all.map(r=>r.android[key]).sort((a,b)=>a-b);
 return [xs[0],xs[Math.floor(xs.length/2)],xs[Math.ceil(xs.length*.95)-1],xs.at(-1)];
}
const log=fs.readFileSync(dir+'/install.log','utf8');
assert(log.includes('PASS=true')&&log.includes('reaped=true')&&log.includes('target=36'));
const size=Object.fromEntries([...log.matchAll(/(page|apk|elf|appBytes|dataBytes|cacheBytes|uid)=(\d+)/g)].map(m=>[m[1],Number(m[2])]));
assert(size.appBytes>0&&size.uid>10000&&[4096,16384].includes(size.page));
assert(!fs.readFileSync(dir+'/forward-after.txt','utf8').includes('tcp:37645'));
console.log(JSON.stringify({stats,size,count:all.length,calls:all.reduce((n,r)=>n+r.steps,0),init:distribution('initMs'),thread:distribution('threadMs'),rss:distribution('rss'),peak:distribution('peak'),total:distribution('elapsed')},null,2));
