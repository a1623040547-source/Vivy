'use strict';
const { readFileSync } = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');

const files = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const manifest = 'application/worker.json';
const required = JSON.parse(files['application/intelligence/replay.json']);
const list = JSON.parse(files[manifest]).map(name => 'application/' + name);
const imports = new Set(list);
assert.equal(imports.size, list.length, 'Duplicate worker import');
const worker = { [manifest]: files[manifest] };
for (const path of list) {
  assert.ok(files[path], 'Missing worker module ' + path);
  worker[path] = files[path];
}
for (const path of Object.keys(files)) {
  if (path.startsWith('application/skills/')) worker[path] = files[path];
  if (/^application\/(?:intelligence|core|evolution)\/.*\.js$/.test(path))
    assert.ok(imports.has(path), 'Unregistered worker module ' + path);
}
for (const path of Object.keys(files).filter(p => /^application\/quality\/.*\.json$/.test(p))) {
  const ids = new Set();
  for (const rule of JSON.parse(files[path]).rules) {
    assert.ok(!ids.has(rule.id), 'Duplicate quality rule ' + rule.id);
    ids.add(rule.id);
    if (rule.op !== 'requires') continue;
    assert.ok(files[rule.path] && files[rule.requires], 'Missing dependency for ' + rule.id);
    if (imports.has(rule.path) && rule.requires.endsWith('.js'))
      assert.ok(imports.has(rule.requires) && list.indexOf(rule.requires) < list.indexOf(rule.path),
        'Wrong load order for ' + rule.id);
  }
}

const script = list.map(path => worker[path]).join('\n;\n');
const methods = new Set();
const commands = files['android/bridge/Commands.java'];
const catalog = files['android/bridge/UiCatalog.java'];
for (const [, name] of commands.matchAll(/\bcase\s+"(\w+)"\s*:/g)) methods.add(name);
for (const [, field] of commands.matchAll(/\bcase\s+UiCatalog\.(\w+)\s*:/g)) {
  const value = catalog.match(new RegExp('\\b' + field + '\\s*=\\s*"(\\w+)"'));
  assert.ok(value, 'Missing UI command ' + field);
  methods.add(value[1]);
}
const run = code => vm.runInNewContext(code, Object.create(null), {timeout: 10000});
const registered = run('(()=>{' + script + '\n;return hostOperations.map(([name])=>name)})()');
const used = new Set(registered);
for (const [, name] of script.matchAll(/(?<![\w$.])call\(\s*["'](\w+)["']/g)) used.add(name);
for (const name of used) assert.ok(methods.has(name), 'Missing Android bridge command ' + name);

const replay = run('(()=>{' + worker['application/intelligence/replay.js'] +
    '\n;return replayCandidate(JSON.parse(' + JSON.stringify(JSON.stringify({source:worker})) + '))})()');
const result = JSON.parse(replay);
assert.ok(result.passed && required.length && new Set(required).size === required.length);
assert.deepEqual(result.cases, required, 'Incomplete agent replay');
assert.ok(required.every(label => label.length <= 80), 'Replay label exceeds the Android limit');
console.log('Verified %d worker modules, %d bridge calls and %d scenarios', list.length, used.size, required.length);

// Exercise actual transaction and fallback snapshot, including the reported wrong path.
const workspaceProbe = run('(()=>{' + script + '\n' + `
  const right = "android/compiler/DeviceSigner.java", wrong = "android/mobile/DeviceSigner.java";
  const sample = {[right]:"class DeviceSigner {}"};
  call = op => {
    if (op === "snapshot") return {source:sample,original:{},facts:{}};
    if (op === "info") return {changes:[]};
    throw Error("Unavailable");
  };
  session = {state:{},memory:{},seen:new Set(),conflicts:[]};
  const first=workspaceAction({op:"read",path:wrong});
  if(first.path!==right || first.source!==sample[right] || !session.seen.has(right) || session.seen.has(wrong)) return false;
  if(workspaceAction({op:"read",paths:[wrong]}).files[0].path!==right) return false;
  if(workspaceAction({op:"batch",actions:[{op:"read",path:wrong,start:1}]}).correctedPaths[0]!==right) return false;
  try {runBatch([{op:"remove",path:wrong}]);return false;} catch {}
  sample["android/other/DeviceSigner.java"]="other";
  try {workspaceAction({op:"read",path:wrong});return false;} catch (e) {return String(e).includes(right);}
})()`);
assert.equal(workspaceProbe,true);

const scoped = run('(()=>{' + script + '\n;return scopedSkillFiles({"application/skills/git/a":1,"application/skills/web/b":2,"src/c":3},"git")})()');
assert.deepEqual(Object.keys(scoped).sort(),["application/skills/git/a","src/c"]);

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
  return reviews===1 && ends===6;
})()`);
assert.equal(consistency,true);
