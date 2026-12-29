// Package assets stay data. Only a reviewed workspace change can install
// source into the running app or register a worker module.
const skillRoot = "application/skills/";
const skillId = /^[a-z][a-z0-9_]{0,30}$/;
const reservedActions = new Set(["list","describe","run","validate","inject","assets","resource","fingerprint"]);
const skillPlain = value => !!value && typeof value === "object" && !Array.isArray(value);
const skillText = (value,limit = 320) => typeof value === "string" && !!value.trim() && value.length <= limit;
const skillName = key => typeof key === "string" && skillId.test(key) && key !== "constructor";
const skillField = key => skillName(key) &&
  !/^(?:op|namespace|action|scope|ok|status|instruction|error|code|tool|password|token|secret|authorization|cookie|credentials?|apikey|headers?)$/i.test(key);
const skillFormats = ["https","instruction","ownerRepo","json","upper"];
const receiptFormats = ["boolean","count","id","path","revision","origin","slug","choices","data"];

function validSkillAction(name,spec) {
  if (!skillName(name) || reservedActions.has(name) || !skillPlain(spec) || !skillText(spec.description) ||
      !["read","localWrite","externalWrite"].includes(spec.effect) ||
      (name === "status" && (spec.effect !== "read" || spec.fields?.length !== 0)) ||
      !Array.isArray(spec.fields) || spec.fields.length > 16 || !spec.fields.every(skillField) ||
      new Set(spec.fields).size !== spec.fields.length) return false;
  if (spec.required !== undefined && (!Array.isArray(spec.required) ||
      !spec.required.every(field => spec.fields.includes(field)))) return false;
  if (spec.identity !== undefined && (!Array.isArray(spec.identity) || !spec.identity.length ||
      new Set(spec.identity).size !== spec.identity.length ||
      !spec.identity.every(key => spec.fields.includes(key)) ||
      !(spec.required || []).every(key => spec.identity.includes(key)))) return false;
  if (spec.format !== undefined && (!skillPlain(spec.format) ||
      !Object.entries(spec.format).every(([key,value]) => spec.fields.includes(key) && skillFormats.includes(value)))) return false;
  if (spec.outputs !== undefined && (!skillPlain(spec.outputs) || Object.keys(spec.outputs).length > 16 ||
      !Object.entries(spec.outputs).every(([key,value]) => skillField(key) && receiptFormats.includes(value)))) return false;
  if (spec.expected !== undefined && (!Array.isArray(spec.expected) || !spec.expected.length ||
      spec.expected.length > 16 || !spec.expected.every(skillName))) return false;
  if (spec.hint !== undefined && !skillText(spec.hint)) return false;
  if (spec.evidence !== undefined && !["receipt","userReported"].includes(spec.evidence)) return false;
  if (spec.effect === "externalWrite" && spec.evidence !== "receipt") return false;
  if (spec.evidence === "receipt" && (!spec.expected || !skillField(spec.proof) ||
      spec.outputs?.verified !== "boolean" || !["revision","id"].includes(spec.outputs?.[spec.proof]))) return false;
  return spec.link === undefined || (skillText(spec.link) &&
    /^https:\/\/[A-Za-z0-9.-]+\/(?:[A-Za-z0-9._/-]|\{[a-z][a-z0-9_]*\})+$/.test(spec.link) &&
    (spec.link.match(/\{\w+\}/g) || []).every(key => ["id","slug","revision"].includes(spec.outputs?.[key.slice(1,-1)])));
}

function checkSkillContract(m,actions,root,source,asset,fail) {
  const nativeFiles = Object.keys(source).some(path => path.startsWith(root+"native/"));
  if (m.schema === 1) {
    if (actions.length || nativeFiles || m.nativeEntry || m.extensions || m.actionSpecs)
      fail("Use schema 2 for app extensions and compiled entry points.");
    return;
  }
  if (m.hostApi !== 1 || !["compiled","runtime"].includes(m.runtime))
    fail("Declare hostApi 1 and a supported runtime.");
  const compiled = m.runtime === "compiled";
  if (compiled ? typeof m.nativeEntry !== "string" || !/^[A-Za-z_][A-Za-z0-9_]{0,63}$/.test(m.nativeEntry) :
      m.nativeEntry !== undefined || nativeFiles || actions.length)
    fail("A native module and native actions require a compiled app with a nativeEntry.");
  if (!skillPlain(m.actionSpecs ?? {}) || Object.keys(m.actionSpecs || {}).length !== actions.length ||
      !actions.every(name => validSkillAction(name,m.actionSpecs?.[name])))
    fail("Declare one complete actionSpec per compiled action, including input fields and side effects.");
  if (m.requires !== undefined && (!Array.isArray(m.requires) || m.requires.length > 32 ||
      !m.requires.every(key => typeof key === "string" && /^[a-z][a-zA-Z0-9]*(?:[.][a-z][a-zA-Z0-9]*)+$/.test(key))))
    fail("Declare capabilities by their service names.");
  for (const key of ["agentGuide","agentGuideZh"])
    if (m[key] !== undefined && !skillText(m[key],900)) fail("Keep app guidance short.");
  for(const key of ["members","hostTools"]) if(m[key]!==undefined &&
      (!Array.isArray(m[key]) || !m[key].length || !m[key].every(skillName) || new Set(m[key]).size!==m[key].length))
    fail("Invalid or duplicate "+key);
  if(m.ui!==undefined && m.ui!==false && (!skillPlain(m.ui)||!Array.isArray(m.ui.pages)||!m.ui.pages.every(skillName)||
    new Set(m.ui.pages).size!==m.ui.pages.length||!m.ui.pages.includes(m.ui.home))) fail("Invalid UI routes");
  if (m.extensions === undefined) return;
  if (!Array.isArray(m.extensions) || m.extensions.length > 16) fail("Invalid extension list.");
  const ids = new Set();
  for (const ext of m.extensions) {
    if (!skillName(ext?.id) || ids.has(ext.id) || ext.target !== "text" ||
        !Array.isArray(ext.on) || !ext.on.length || new Set(ext.on).size !== ext.on.length ||
        !ext.on.every(s => ["message","draft","selection"].includes(s)) ||
        !skillText(ext.label,40) || (ext.labelZh !== undefined && !skillText(ext.labelZh,40)) ||
        ext.service !== "model.text" || !m.requires?.includes(ext.service))
      fail("Use distinct text extensions, valid surfaces and a declared model.text capability.");
    ids.add(ext.id);
    const prompt = JSON.parse(asset(ext.prompt));
    if (!skillText(prompt?.instruction,2000) ||
        (prompt.instructionZh !== undefined && !skillText(prompt.instructionZh,2000)))
      fail("Declare a short instruction in the local extension prompt.");
  }
}

// Icons are inert, package-local assets. Native rendering checks geometry.
// Keep artwork out of the JSON loader used for executable recipes.
function validSkillIcon(source,root,file,sampling) {
  if (typeof file === "string" && /^[\w-]{1,48}\.png$/.test(file)) {
    const png = source[root + file];
    return (sampling === undefined || sampling === "smooth" || sampling === "nearest") &&
      typeof png === "string" && png.length <= 96000 && png.length % 4 === 3 &&
      /^base64:iVBORw0KGgoAAAANSUhEUg[A-Za-z0-9+/]+={0,2}$/.test(png);
  }
  if (sampling !== undefined) return false;
  if (typeof file !== "string" || !/^[\w-]{1,48}\.svg$/.test(file)) return false;
  const value = source[root + file];
  if (typeof value !== "string" || value.length > 16384 || !/<\/svg>\s*$/.test(value) ||
      /<!|<\?|&|(?:^|\s)(?:on[\w:-]+|[\w:-]*href|style)\s*=|url\s*\(/i.test(value)) return false;
  const box = /^\s*<svg\b[^>]*\sviewBox\s*=\s*(["'])([^"']+)\1/.exec(value)?.[2]
    .trim().split(/\s*,\s*|\s+/).map(Number);
  if (box?.length !== 4 || !box.every(Number.isFinite) ||
      box[2] !== box[3] || box[2] < 1 || box[2] > 8192) return false;
  const shapes = value.match(/<(?:path|circle|ellipse|line|rect|polyline|polygon)\b/g);
  return !!shapes?.length && shapes.length <= 64 &&
    !/<\/?(?!(?:svg|g|path|circle|ellipse|line|rect|polyline|polygon)(?:\s|\/?>))[a-z]/i.test(value);
}

// The mount path defines file ownership. Lookup and dispatch use the stable id.
function skillIndex(source) {
  const roots = new Map();
  for (const path of Object.keys(source)) {
    if (!path.startsWith(skillRoot)) continue;
    if (!editable(path)) throw Error("Invalid package path " + path);
    const parts = path.slice(skillRoot.length).split("/");
    let index = 0;
    while (parts[index + 1] === "skills") index += 2;
    const id = parts[index], root = skillRoot + parts.slice(0,index+1).join("/") + "/";
    if (!skillName(id) || index > 14 || !source[root+"skill.json"])
      throw Error("Missing Skill manifest at " + root);
    if (roots.has(id) && roots.get(id) !== root) throw Error("Duplicate Skill id: " + id);
    roots.set(id,root);
  }
  return roots;
}

function skillDestinations(source,roots = skillIndex(source)) {
  const owners = new Map();
  for (const [id,root] of roots) {
    const path = root+"skill.json";
    for (const target of Object.keys(JSON.parse(source[path])?.sources || {})) {
      const key = target.toLowerCase(), prior = owners.get(key);
      if (prior) throw Error("Conflicting installation target " + target + " in " + prior + " and " + id);
      owners.set(key,id);
    }
  }
}

function scopedSkillFiles(source,id) {
  const root = skillIndex(source).get(id);
  return Object.fromEntries(Object.entries(source).filter(([path]) =>
    !path.startsWith(skillRoot) || (root && path.startsWith(root) && !path.startsWith(root+"skills/"))));
}

function skillPackage(source, id, roots = skillIndex(source)) {
  if (!skillName(id)) throw Error("Choose a registered skill namespace.");
  const root = roots.get(id);
  if (!root) throw Error("Missing Skill: " + id);
  const fail = reason => { throw Error("Skill " + id + " · " + reason); };
  const plain = value => value && typeof value === "object" && !Array.isArray(value);
  const short = value => typeof value === "string" && value.trim() && value.length <= 320;
  function asset(path) {
    if (typeof path !== "string" || path.startsWith("skills/") || !/^(?:[\w-]{1,48}\/){0,3}[\w-]{1,48}\.json$/.test(path) ||
        typeof source[root + path] !== "string") fail("Missing or invalid asset " + path);
    return source[root + path];
  }
  const m = JSON.parse(asset("skill.json"));
  const actions = m?.actions === undefined ? [] : m.actions;
  if (![1,2].includes(m?.schema) || m.id !== id || !short(m.name) || !short(m.description) ||
      !/^\d+\.\d+\.\d+$/.test(m.version) || !Array.isArray(actions) ||
      actions.length > 24 || !actions.every(skillName) || new Set(actions).size !== actions.length)
    fail("Check the schema, id, version, name, description and actions.");
  checkSkillContract(m,actions,root,source,asset,fail);
  if ((m.icon !== undefined || m.iconSampling !== undefined) && !validSkillIcon(source,root,m.icon,m.iconSampling))
    fail("Use a local static SVG or PNG. Only PNG accepts smooth or nearest iconSampling.");
  if (m.projectRootOnly !== undefined && typeof m.projectRootOnly !== "boolean") fail("Invalid directory requirement.");
  if (m.minApi !== undefined && (!Number.isInteger(m.minApi) || m.minApi < 1)) fail("Invalid Android API requirement.");
  if (m.scope !== undefined && !["host","project"].includes(m.scope)) fail("Invalid skill scope.");
  const resources = new Map();
  if (m.resources !== undefined && (m.schema !== 2 || !plain(m.resources) || Object.keys(m.resources).length > 32))
    fail("Expected a map of resource names to package files.");
  for (const [key,path] of Object.entries(m.resources || {})) {
    const doc = JSON.parse(asset(path));
    if (!skillName(key) || !short(doc?.description) || !Array.isArray(doc.entries) ||
        !doc.entries.length || doc.entries.length > 512 || !doc.entries.every(e =>
          short(e?.title) && skillText(e.text,1600) && Object.keys(e).every(k => ["title","text"].includes(k))))
      fail("Supply a resource description and a list of title/text entries for " + key);
    resources.set(key,doc);
  }
  const names = new Set();
  const files = {};
  const scripts = new Map();
  const entries = [];
  for (const kind of ["tools","scripts","sources"]) {
    if (m[kind] !== undefined && (!plain(m[kind]) || Object.keys(m[kind]).length > 16))
      fail("Expected up to 16 " + kind + " per package.");
  }
  for (const [key, path] of Object.entries(m.tools || {})) {
    if (!skillName(key)) fail("Invalid tool name.");
    names.add(key);
    files["application/tools/" + key + ".json"] = asset(path);
  }
  const tools = toolset(new Map(Object.entries(files)));
  for (const name of names) {
    const {description,inputs} = tools.load("local." + name);
    entries.push({name,kind:"tool",description,inputs});
  }
  for (const [name, path] of Object.entries(m.scripts || {})) {
    const script = JSON.parse(asset(path));
    if (!skillName(name) || names.has(name) || !short(script.description) || !plain(script.inputs) ||
        !Array.isArray(script.steps) || !script.steps.length || script.steps.length > 16 ||
        !Array.isArray(script.tests) || !script.tests.length || script.tests.length > 16)
      fail("Invalid script " + name);
    for (const [key,type] of Object.entries(script.inputs))
      if (!skillName(key) || !["string","boolean","number","integer"].includes(type))
        fail("Invalid script input " + key);
    const output = new Set();
    for (const step of script.steps) {
      if (!names.has(step?.tool) || !plain(step.args) || !skillName(step.as) || output.has(step.as))
        fail("Use package tools and distinct output names in " + name);
      output.add(step.as);
    }
    scripts.set(name, script);
    entries.push({name,kind:"script",description:script.description,inputs:script.inputs});
  }
  if (!Array.isArray(m.rules || []) || (m.rules || []).length > 16) fail("Invalid rules");
  const staged = new Map();
  for (const [target,path] of Object.entries(m.sources || {})) {
    if (!editable(target) || target.toLowerCase().startsWith(skillRoot) || target.toLowerCase() === "application/worker.json")
      fail("Invalid injection target " + target);
    const raw = asset(path);
    const body = target.endsWith(".json") ? raw : JSON.parse(raw).text;
    if (typeof body !== "string" || !body.trim()) fail("Missing source text for " + target);
    staged.set(target, body);
  }
  for (const path of m.rules || []) {
    const doc = JSON.parse(asset(path));
    if (!Array.isArray(doc.rules) || !doc.rules.length || !Object.entries(m.sources || {}).some(
      ([target,asset]) => target.startsWith("application/quality/") && path === asset))
      fail("Each rule package must map to application/quality/.");
  }
  if (!Array.isArray(m.modules || []) || !(m.modules || []).every(path =>
      staged.has(path) && path.startsWith("application/") && path.endsWith(".js")))
    fail("Each registered worker module must be a declared source.");
  const info = {
    id, version:m.version, name:m.name, description:m.description, actions, entries,
    resources:Object.fromEntries([...resources].map(([key,doc]) => [key,doc.description])),
    members:m.members || [], hostTools:m.hostTools || [], ui:m.ui,
    runtime:m.runtime || "runtime", requires:m.requires || [],
    extensions:(m.extensions || []).map(({id,target,on,service}) => ({id,target,on,service})),
    rules:m.rules || [], sources:[...staged.keys()], modules:m.modules || [],
  };
  function run(name, args, snapshot) {
    const script = scripts.get(name);
    if (!script && !names.has(name)) fail("Choose a listed entry.");
    const result = transaction({source:scopedSkillFiles(snapshot,id),original:{},facts:{}}, editable, () => {}, env => {
      const invoke = (key, input) => tools.run("local." + key, input, env.fs);
      if (!script) return invoke(name, args);
      if (!plain(args) || Object.keys(args).length !== Object.keys(script.inputs).length)
        fail("Check the inputs for " + name);
      for (const [field,type] of Object.entries(script.inputs))
        if (!(type === "integer" ? Number.isSafeInteger(args[field]) : typeof args[field] === type))
          fail("Expected " + type + " input " + field);
      const result = Object.create(null);
      function resolve(value) {
        if (value === null || typeof value !== "object") return value;
        if (Object.keys(value).length === 1) {
          if (Object.prototype.hasOwnProperty.call(args,value.$arg)) return args[value.$arg];
          if (Object.prototype.hasOwnProperty.call(result,value.$step)) return result[value.$step];
        }
        fail("Unknown argument or earlier step reference in " + name);
      }
      for (const step of script.steps) {
        const input = Object.fromEntries(Object.entries(step.args).map(([k,v]) => [k,resolve(v)]));
        result[step.as] = invoke(step.tool, input);
        if (JSON.stringify(result).length > 48000) fail("Narrow the script result.");
      }
      return result;
    }, {}, []).result;
    if (JSON.stringify(result).length > 48000) fail("Narrow the tool result.");
    return result;
  }
  function validate() {
    qualityCatalog(files);
    for (const [name, script] of scripts)
      for (const test of script.tests) {
        const fixture = test.source || {};
        if (!plain(fixture) || Object.values(fixture).some(v => typeof v !== "string") ||
            JSON.stringify(run(name,test.args || {},fixture)) !== JSON.stringify(test.expect))
          fail("Failed script test " + name);
      }
    return info;
  }
  function inject(snapshot, replace) {
    validate();
    skillDestinations(snapshot.source);
    if (!staged.size) fail("No injection targets declared.");
    const modules = "application/worker.json";
    if (info.modules.length) {
      const current = JSON.parse(snapshot.source[modules]);
      const additions = info.modules.map(path => path.slice("application/".length)).filter(path => !current.includes(path));
      if (current.length + additions.length > 48) fail("Worker module limit reached.");
      if (additions.length) staged.set(modules,JSON.stringify([...current,...new Set(additions)],null,2) + "\n");
    }
    return transaction(snapshot,editable,() => {},env => {
      for (const [path,text] of staged) {
        if (snapshot.source[path] === text) continue;
        if (snapshot.source[path] !== undefined && path !== modules &&
            (!replace || !session.seen.has(path))) fail("Read the existing target and resolve conflicts before replace:true · " + path);
        if (snapshot.source[path] !== undefined) env.fs.read(path);
        env.fs.write(path,text);
      }
      return {skill:id, targets:[...staged.keys()], live:false};
    },session.memory,session.seen);
  }
  return {info,run,validate,inject,resource:name => resources.get(name)};
}

function skillCatalog(source) {
  const roots = skillIndex(source), ids = [...roots.keys()].sort();
  skillDestinations(source,roots);
  const packages=new Map(ids.map(id=>[id,skillPackage(source,id,roots)]));
  for (const [id,root] of roots) {
    const segments = root.split("/");
    if (segments.length <= 4) continue;
    const parent = segments[segments.length-4];
    if (!packages.get(parent)?.info.members.includes(id)) throw Error("Undeclared child: " + id);
  }
  const visiting=new Set(), done=new Set();
  function visit(id){
    if(done.has(id))return;
    if(visiting.has(id))throw Error("Skill composition cycle: "+id);
    if(!packages.has(id))throw Error("Missing Skill member: "+id);
    visiting.add(id);
    for(const child of packages.get(id).info.members)visit(child);
    visiting.delete(id);
    done.add(id);
  }
  for(const id of ids)visit(id);
  return [...packages.values()].map(item=>item.validate());
}
