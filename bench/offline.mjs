import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
process.env.VIVY_BENCH_DEEPSEEK_KEY=randomUUID();
const {live}=await import('./live.mjs');
assert(!process.env.VIVY_BENCH_DEEPSEEK_KEY);
let sent=0;
global.fetch=async (url,request)=>{
 assert.equal(url,'https://api.deepseek.com/chat/completions');
 assert.equal(request.redirect,'error');
 assert(!request.body.includes(request.headers.Authorization.slice(7)));
 sent++;
 return {ok:true,json:async()=>({usage:{total_tokens:15,prompt_tokens:10,completion_tokens:5},choices:[{message:{content:'{"op":"read"}'}}]})};
};
const r={tokens:0,inTokens:0,outTokens:0};
await assert.rejects(live([{role:'user',content:'x'.repeat(161000)}],r),/budget/);
for(let i=0;i<12;i++)assert.equal((await live([{role:'user',content:'synthetic'}],r)).op,'read');
await assert.rejects(live([],r),/budget/);
assert.equal(sent,12);assert.equal(r.tokens,180);
console.log('offline adapter and budget checks passed');
// With the request budget spent, dry-run still must never issue a provider call.
const before=sent;
const result=await live([{role:'user',content:'synthetic'}],r,{op:'answer',text:'ok'});
assert.equal(result.op,'answer');assert.equal(sent,before);
await assert.rejects(live([],r,{}),/response/);
assert.equal(sent,before);
