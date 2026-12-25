// No secrets in worker state, subprocess environments, error output or receipts.
const key=process.env.VIVY_BENCH_DEEPSEEK_KEY;
delete process.env.VIVY_BENCH_DEEPSEEK_KEY;
let calls=0,reserved=0;
export const configured=!!key;
export async function live(messages,r){
 if(!key||!Array.isArray(messages))throw Error('unconfigured');
 if(calls>=12)throw Error('budget');
 const cap=Buffer.byteLength(JSON.stringify(messages))+2048;
 if(reserved+cap>160000)throw Error('budget');
 reserved+=cap;calls++;
 const response=await fetch('https://api.deepseek.com/chat/completions',{
   method:'POST',redirect:'error',signal:AbortSignal.timeout(45000),
   headers:{'Content-Type':'application/json',Authorization:'Bearer '+key},
   body:JSON.stringify({model:'deepseek-v4-flash',messages,temperature:0,max_tokens:1536,
     thinking:{type:'disabled'},response_format:{type:'json_object'}})
 });
 if(!response.ok)throw Error('provider');
 const body=await response.json();
 if(!Number.isSafeInteger(body.usage?.total_tokens))throw Error('usage');
 r.tokens+=body.usage.total_tokens;
 r.inTokens+=body.usage.prompt_tokens;r.outTokens+=body.usage.completion_tokens;
 if(Number.isFinite(body.usage.cost))r.cost=(r.cost||0)+body.usage.cost;
 const text=body.choices[0].message.content;
 if(typeof text!=='string'||text.includes(key))throw Error('response');
 return JSON.parse(text);
}
