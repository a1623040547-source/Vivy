// Exercise the shipped Skill dispatcher, including its treatment of blank fields.
const fs = require("node:fs"), vm = require("node:vm"), assert = require("node:assert/strict");
const source = fs.readFileSync("application/intelligence/skills.js","utf8");
const spec = JSON.parse(fs.readFileSync("application/skills/web/skill.json")).actionSpecs.fetch;
const request = vm.runInNewContext(source + "\nskillRequest");
const fetch = (pointer,s=spec) => request("web","fetch",s,{url:"https://example.org/",pointer});
for (const pointer of ["","/","/a ","/a~1b/~0x","/0","/题目"]) assert.equal(fetch(pointer).pointer,pointer);
for (const bad of [false,null,0,{},["x"],"/\n"]) assert.throws(()=>fetch(bad));
assert.throws(()=>fetch("",{fields:["url"]}));
assert.equal(request("web","fetch",spec,{url:" https://example.org/ "}).url,"https://example.org/");
console.log("PASS exact JSON pointers, stale catalog, invalid input, unchanged URL normalization");
