// No secrets in worker state, subprocess environments, error output or receipts.
const key=process.env.VIVY_BENCH_DEEPSEEK_KEY;
delete process.env.VIVY_BENCH_DEEPSEEK_KEY;
let calls=0,reserved=0;
export const configured=!!key;
export async function live(messages,r,offlineAction){
 if(offlineAction!==undefined){
  if(!Array.isArray(messages))throw Error('prompt');
  const request=payload(messages);
  if(JSON.parse(request).messages.length!==messages.length)throw Error('serialization');
  return decode({choices:[{message:{content:JSON.stringify(offlineAction)}}]},r,false);
 }
 if(!key||!Array.isArray(messages))throw Error('unconfigured');
 if(calls>=12)throw Error('budget');
 const cap=Buffer.byteLength(JSON.stringify(messages))+2048;
 if(reserved+cap>160000)throw Error('budget');
 reserved+=cap;calls++;
 const response=await fetch('https://api.deepseek.com/chat/completions',{
   method:'POST',redirect:'error',signal:AbortSignal.timeout(45000),
   headers:{'Content-Type':'application/json',Authorization:'Bearer '+key},
   body:payload(messages)
 });
 if(!response.ok)throw Error('provider');
 return decode(await response.json(),r,true);
}
function payload(messages){
 return JSON.stringify({model:'deepseek-v4-flash',messages,temperature:0,max_tokens:1536,
   thinking:{type:'disabled'},response_format:{type:'json_object'}});
}
function decode(body,r,billed){
 if(billed){
 if(!Number.isSafeInteger(body.usage?.total_tokens))throw Error('usage');
 r.tokens+=body.usage.total_tokens;
 r.inTokens+=body.usage.prompt_tokens;r.outTokens+=body.usage.completion_tokens;
 if(Number.isFinite(body.usage.cost))r.cost=(r.cost||0)+body.usage.cost;
 }
 const text=body.choices[0].message.content;
 if(typeof text!=='string'||(key&&text.includes(key)))throw Error('response');
 const result=JSON.parse(text);
 if(!result||Array.isArray(result)||typeof result.op!=="string")throw Error("response");
 return result;
}
