'use strict';
const { readFileSync } = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const files = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const list = JSON.parse(files['application/worker.json']).map(name => 'application/' + name);
const script = list.map(path => files[path]).join('\n;\n');
const run = code => vm.runInNewContext(code, Object.create(null), {timeout: 10000});

// The same literal and scope must yield the same evidence inside a batch.
const consistency = run('(()=>{' + script + '\n' + `
  const file="application/presentation/probe.json", source={[file]:"luminous river"};
  call=op=>op==="snapshot"?{source,original:{},facts:{}}:{changes:[file]};
  session={state:{},memory:{},seen:new Set(),conflicts:[]};
  const a={op:"search",pattern:"unknown luminous",root:"application/"};
  const b={op:"search",pattern:"river",root:"application/"};
  const one=workspaceAction(a), two=workspaceAction(b);
  const batch=workspaceAction({op:"batch",actions:[a,b]});
  for (const [i,single] of [one,two].entries()) {
    for(const k of ["search","result"]) if(JSON.stringify(batch.result[i][k])!==JSON.stringify(single[k]))return false;
  }
  if(!one.search.alternatives.length || one.result.length || !two.result.length)return false;
  const absent={...b,pattern:"missing"};
  workspaceAction(absent);
  const repeat=workspaceAction(absent).search;
  if(!repeat.repeated || !repeat.previousPaths.includes(file) || session.seen.has(file))return false;
  if(workspaceAction({...absent,root:"android/"}).search.previousPaths.length)return false;
  let reviews=0,ends=0;
  next = value=>{ if(value.draftReview && value.draftReview.changes[0]===file)reviews++; };
  end = ()=>{ends++};
  session={state:{delivery:{canBuildCurrent:true}},editedRevision:1,steps:3,limit:10,declined:new Set()};
  answer("pending");answer("end");
  if(reviews!==1 || ends!==1)return false;
  for(const extra of [{editedRevision:0},{manual:true},{deliveryAttempted:true},{readOnly:true},{declined:new Set(["blocked"])}]){
    session={state:{delivery:{canBuildCurrent:true}},editedRevision:1,steps:3,limit:10,declined:new Set(),...extra};
    answer("end");
  }
  if (reviews!==1 || ends!==6) return false;
  const past=JSON.parse(recentConversation([{role:"user",text:"question"},{role:"assistant",text:"answer"},
      {role:"user",text:"/local command"}]));
  if (past.length!==2 || past[1].text!=="answer") return false;
  try { environment.invoke({op:"prompt_trace",action:"unexpected"}); return false; }
  catch(error) { if(!error.message.includes("module"))return false; }
  session={state:{delivery:{canBuildCurrent:true}},profile:{format:"turns"},
      receipts:[{op:"list"}],steps:3,limit:10,declined:new Set()};
  let outcome;
  end=(_,proposal,status)=>{outcome=status};
  answer("inspect");
  if(reviews!==2||outcome)return false;
  session.verification={passed:false};
  answer("review");answer("again");
  if(reviews!==3||outcome!=="Failed")return false;
  session.verification=null;
  session.receipts=[];
  answer("conversation");
  return reviews===3 && outcome==="Completed";
})()`);
assert.equal(consistency,true);
console.log('Scoped search consistency and bounded draft review passed');
