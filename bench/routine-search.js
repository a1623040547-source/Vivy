const fs=require("node:fs"),vm=require("node:vm"),assert=require("node:assert/strict");
const specs=JSON.parse(fs.readFileSync("application/skills/skill_creator/skill.json")).actionSpecs;
const spec=specs.routine;
const request=vm.runInNewContext(fs.readFileSync("application/evolution/skills.js","utf8")+"\n"+fs.readFileSync("application/intelligence/skills.js","utf8")+"\nskillRequest");
const lookup=(args,s=spec)=>request("skill_creator","routine",s,args);
const page={owner:"skill/example",query:"声音",offset:"48."+"a".repeat(64)};
assert.deepEqual({...lookup(page)},{namespace:"skill_creator",action:"routine",...page});
assert.equal(lookup({offset:12}).offset,"12");
assert.equal(lookup({name:"example"}).name,"example");
for(const query of [0,{},null," ","a".repeat(121),"a\nb"])assert.throws(()=>lookup({query}));
assert.throws(()=>lookup({...page,name:"example"}));
assert.throws(()=>lookup(page,{fields:["owner","offset"]}));
for (const action of ["save_routine","run_routine"]) {
  const args={owner:"root",name:"example",digest:"a".repeat(64)};
  if (action==="save_routine") args.document={description:"test",prompt:"test"};
  assert.equal(request("skill_creator",action,specs[action],args).name,"example");
  for (const bad of [{query:"example"},{offset:"0"}])
    assert.throws(()=>request("skill_creator",action,specs[action],{...args,...bad}),/read-only/);
}
console.log("PASS Routine request discovery, cursor, validation and legacy reads");
