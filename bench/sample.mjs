import assert from 'node:assert/strict';
import fs from 'node:fs';
const dir=process.argv[2],rows=fs.readFileSync(dir+'/sample.jsonl','utf8').trim().split('\n').map(s=>JSON.parse(s));
assert.equal(rows.length,11);
for(const r of rows)assert(r.id==='trace'&&r.pass&&r.android.pass&&r.android.calls===2&&r.android.rss>0);
const log=fs.readFileSync(dir+'/sample.log','utf8');
const pid=log.match(/PortCore\(\s*(\d+)\): reaped=true/g)?.at(-1);
assert(pid&&log.split(pid).length===12);
const out={samples:rows.length};
for(const k of ['initMs','threadMs','elapsed','rss','peak']){
 const a=rows.map(r=>r.android[k]).sort((x,y)=>x-y);
 out[k]={min:a[0],median:a[5],max:a.at(-1)};
}
console.log(JSON.stringify(out));
