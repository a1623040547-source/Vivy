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
for (const path of Object.keys(files).filter(p => !p.endsWith("/.skill/skills.json") && /^application\/quality\/.*\.json$/.test(p))) {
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

const scoped = run('(()=>{' + script + '\n;return scopedSkillFiles({"application/skills/git/skill.json":"{}","application/skills/git/skills/child/skill.json":"{}","application/skills/web/skill.json":"{}","src/c":3},"git")})()');
assert.deepEqual(Object.keys(scoped).sort(),["application/skills/git/skill.json","src/c"]);

// Explicit replacement must preserve the input and demonstrate both outcomes.
assert.equal(run('(()=>{' + script + `
const file="application/tools/measure.json";
function version(value, test) {
  return {[file]:JSON.stringify({description:"Measure",inputs:{},steps:[{op:"size",value}],tests:[test]})};
}
const old=version("abc",{args:{},expect:3});
const changed={args:{},expect:4,replaces:3,reason:"Include the delimiter"};
qualityCatalog(version("abc,",changed),old);
for (const [next,base] of [
  [version("abc,",{...changed,reason:""}),old],
  [version("abc,",{...changed,source:{x:"different"}}),old],
  [version("abc,",changed),version("a",{args:{},expect:3})],
  [version("x",changed),old]
]) {
  try { qualityCatalog(next,base); return false; } catch {}
}
return true;
})()`),true);
