// Pure tools are data: their steps can only read a supplied source map. This
// function also runs in the Android isolate, without access to worker globals.
function toolset(source) {
  const modules = new Map();
  const prefix = "application/tools/";
  for (const path of source.keys()) {
    if (!path.startsWith(prefix) || !path.endsWith(".json") || path.endsWith("/.skill/skills.json")) continue;
    const key = path.slice(prefix.length, -5);
    modules.set("local." + key, path);
  }
  const types = {
    string: value => typeof value === "string",
    boolean: value => typeof value === "boolean",
    integer: Number.isSafeInteger,
    number: Number.isFinite,
  };
  const plain = value => !!value && typeof value === "object" && !Array.isArray(value);
  const has = (obj, key) => Object.prototype.hasOwnProperty.call(obj, key);
  const name = /^[a-z][a-z0-9_]{0,47}$/;
  const operations = new Set([
    "filesystem.read", "filesystem.stat", "filesystem.list", "filesystem.search",
    "json.parse", "json.get", "text.lines", "text.join", "size", "url.origin",
  ]);
  function load(op) {
    const path = modules.get(op);
    if (!name.test(op.slice(6))) throw Error("Invalid tool filename " + path);
    const spec = JSON.parse(source.get(path));
    if (!plain(spec) || typeof spec.description !== "string" || !spec.description.trim() ||
        spec.description.length > 240 || !plain(spec.inputs) ||
        !Array.isArray(spec.steps) || !spec.steps.length || spec.steps.length > 16 ||
        !Array.isArray(spec.tests) || !spec.tests.length || spec.tests.length > 16)
      throw Error(op + " requires description, inputs, 1–16 steps and 1–16 tests.");
    for (const [field, kind] of Object.entries(spec.inputs)) {
      if (!name.test(field) || field === "op" || !has(types, kind))
        throw Error(op + " needs named string, boolean, integer or number inputs.");
    }
    for (const step of spec.steps) {
      if (!plain(step) || !operations.has(step.op))
        throw Error(op + " has an unknown or non-read-only step.");
      for (const value of Object.values(step)) {
        if (value === null || typeof value !== "object") continue;
        if (plain(value) && Object.keys(value).length === 1 &&
            (typeof value.$arg === "string" && has(spec.inputs, value.$arg) ||
             Number.isInteger(value.$step) && value.$step >= 0 && value.$step < spec.steps.indexOf(step))) continue;
        throw Error(op + " step arguments must be scalars, {$arg:input} or {$step:earlierIndex}.");
      }
    }
    return spec;
  }
  function run(op, args, fs) {
    const spec = load(op);
    if (!plain(args)) throw Error(op + " requires named arguments.");
    for (const key of Object.keys(args))
      if (key !== "op" && !has(spec.inputs, key)) throw Error(op + " unknown input " + key);
    for (const [field, type] of Object.entries(spec.inputs))
      if (!has(args, field) || !types[type](args[field])) throw Error(op + " expects " + type + " " + field);
    const results = [];
    const resolve = value => !plain(value) ? value : has(value,"$arg") ? args[value.$arg] : results[value.$step];
    function evaluate({op: kind, path, root, start, end, pattern, limit, value, key, separator}) {
      switch (kind) {
        case "filesystem.stat": return fs.stat(path);
        case "filesystem.read": return fs.read(path, start, end);
        case "filesystem.list": return fs.list(root);
        case "filesystem.search": return fs.search(pattern, root, limit);
        case "json.parse": if (typeof value === "string") return JSON.parse(value); break;
        case "url.origin": {
          const match = typeof value === "string" && /^https:\/\/([a-z0-9.-]+(?::\d{1,5})?)(?=[/?#]|$)/i.exec(value);
          if (match) return "https://" + match[1].toLowerCase();
          break;
        }
        case "json.get":
          if ((plain(value) || Array.isArray(value)) && (typeof key === "string" || Number.isInteger(key)) &&
              has(value, key)) return value[key];
          break;
        case "text.lines": if (typeof value === "string") return value.split("\n"); break;
        case "text.join":
          if (Array.isArray(value) && value.every(item => typeof item === "string") &&
              typeof separator === "string" && separator.length * value.length <= 96000)
            return value.join(separator);
          break;
        case "size": if (typeof value === "string" || Array.isArray(value)) return value.length; break;
      }
      throw Error(op + " invalid " + kind + " input at step " + results.length);
    }
    for (const step of spec.steps) {
      const value = evaluate(Object.fromEntries(Object.entries(step).map(([k,v]) => [k, resolve(v)])));
      if (JSON.stringify(value).length > 128000) throw Error(op + " step result too large");
      results.push(value);
    }
    return results[results.length - 1];
  }
  function install(env, selected = modules.keys()) {
    // A malformed draft must not prevent the next read, patch or removal.
    for (const op of selected) {
      let spec;
      try { spec = load(op); }
      catch (error) {
        if (!name.test(op.slice(6))) continue;
        spec = { description: "Fix invalid tool. " + error.message, inputs: {} };
      }
      env.register(op, spec.description + " " + JSON.stringify(spec.inputs), args => run(op, args, env.fs));
    }
  }
  return { names: Array.from(modules.keys()).sort(), load, install, run };
}

// Invoked by the host on the candidate worker. Tests run against synthetic
// files, never the user's application data, device state or current workspace.
function qualityCatalog(files = {}, baseline = {}) {
  const candidate = toolset(new Map(Object.entries(files)));
  const catalog = localCatalog(files);
  const equal = (a,b) => a === b || !!a && !!b &&
    typeof a === "object" && typeof b === "object" && Array.isArray(a) === Array.isArray(b) &&
    Object.keys(a).length === Object.keys(b).length &&
    Object.keys(a).every(k => Object.prototype.hasOwnProperty.call(b,k) && equal(a[k],b[k]));
  for (const op of candidate.names) {
    const path = "application/tools/" + op.slice(6) + ".json";
    const tests = candidate.load(op).tests.slice();
    const current = tests.length;
    let prior;
    if (baseline[path] && baseline[path] !== files[path]) {
      prior = toolset(new Map([[path, baseline[path]]]));
      tests.push(...prior.load(op).tests);
    }
    for (const [index, sample] of tests.entries()) {
      try {
        if (!sample || !Object.prototype.hasOwnProperty.call(sample, "expect"))
          throw Error("Supply the expected return value.");
        const source = sample.source ?? {};
        if (!source || Array.isArray(source) || typeof source !== "object" ||
            Object.entries(source).some(([k,v]) => k.startsWith("application/tools/") || typeof v !== "string"))
          throw Error("Use synthetic path-to-text fixtures outside application/tools.");
        const fixture = { source, original: {}, facts: {} };
        const value = transaction(fixture, editable, env => candidate.install(env, [op]),
          env => env.execute(op, sample.args), {}, []).result;
        if (equal(value, sample.expect)) continue;
        // A changed goal needs a passing assertion on the original input, plus
        // proof that the old implementation actually gave the recorded result.
        const replacement = index >= current && tests.slice(0, current).find(t =>
          typeof t.reason === "string" && t.reason.trim() && equal(t.args, sample.args) &&
          equal(t.source ?? {}, source) && equal(t.replaces, sample.expect) && equal(t.expect, value));
        if (!replacement) throw Error("Result does not match expect. For changed behavior keep the input and specify replaces and reason.");
        const before = transaction(fixture, editable, env => prior.install(env, [op]),
          env => env.execute(op, sample.args), {}, []).result;
        if (!equal(before, sample.expect)) throw Error("Previous implementation did not pass its original assertion.");
      } catch (error) {
        throw Error(op + " test " + (index + 1) + " failed. " + error.message);
      }
    }
  }
  return [...new Set([...environment.catalog().map(t => t.example.op), ...catalog.map(t => t.name)])];
}
