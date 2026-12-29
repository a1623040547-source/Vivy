// Compare dispatch and ownership against the exact same packages under two layouts.
const fs = require('node:fs'), assert = require('node:assert/strict');
const read = name => fs.readFileSync('application/'+name, 'utf8');
const script = JSON.parse(read('worker.json')).map(read).join('\n;\n');
const {skillCatalog,scopedSkillFiles,skillPackage} =
  new Function(script+'\nreturn {skillCatalog,scopedSkillFiles,skillPackage}')();
const original = JSON.parse(fs.readFileSync(process.argv[2]));
const base = 'application/skills/';
const parents = new Map();
for (const [path,text] of Object.entries(original)) {
  if (!path.startsWith(base) || !path.endsWith('/skill.json')) continue;
  const {id,members} = JSON.parse(text);
  for (const member of members || []) parents.set(member,id);
}
const flatten = path => path.replace(/^(application\/)(?:skills\/\w+\/)+skills\//,'$1skills/');
const remap = (source,fn) => Object.fromEntries(Object.entries(source).map(([path,v])=>[fn(path),v]));
const flat = remap(original,flatten);
const nested = remap(flat,path=>{
  const parent = parents.get(path.split('/')[2]);
  return parent && path.startsWith(base) ? base+parent+'/skills/'+path.slice(base.length) : path;
});
const expected = skillCatalog(flat);
assert.ok(parents.size && expected.length > parents.size);
assert.deepEqual(skillCatalog(nested),expected);
for (const {id} of expected) {
  assert.deepEqual(remap(scopedSkillFiles(nested,id),flatten),scopedSkillFiles(flat,id));
  assert.deepEqual(skillPackage(nested,id).info,skillPackage(flat,id).info);
}
const [child,parent] = parents.entries().next().value;
const path=base+parent+'/skill.json', manifest=JSON.parse(nested[path]);
const duplicate=base+child+'/skill.json';
assert.throws(()=>skillCatalog({...nested,[duplicate]:flat[duplicate]}),/Duplicate Skill id/);
assert.throws(()=>skillCatalog({...nested,[path]:JSON.stringify({...manifest,members:undefined})}),/Undeclared child/);
console.log('Equivalent direct lookup, dispatch and scoped files:',expected.length,'packages,',parents.size,'children');
