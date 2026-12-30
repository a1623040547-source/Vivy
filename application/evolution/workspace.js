const editable = (path) =>
  typeof path === "string" &&
  path !== "application/tests/conversation.json" &&
  (/^(?:(?:android|application)\/(?:[\w-]{1,48}\/){0,6})?[.]skill\/skills[.]json$/.test(path) ||
    /^(AGENTS|ARCHITECTURE|CONTRIBUTING|README)[.]md$/.test(path) || /^(android|application)\/(?:[\w-]{1,48}\/){0,6}AGENTS[.]md$/.test(path) ||
    /^application\/(?:skills\/[a-z][a-z0-9_]{0,30}\/){1,8}(?!skills\/)(?:AGENTS\.md|\.skill\/skills\.json|(?:[\w-]{1,48}\/){0,3}[\w-]{1,48}\.(js|json))$/.test(path) ||
    /^application\/(?:[\w-]{1,48}\/){0,5}[\w-]{1,48}\.(js|json)$/.test(path) ||
    /^application\/(?:skills\/[a-z][a-z0-9_]{0,30}\/){1,8}[\w-]{1,48}\.(?:svg|png)$/.test(path) ||
    /^application\/(?:skills\/[a-z][a-z0-9_]{0,30}\/){1,8}native\/(?:[a-zA-Z_][a-zA-Z0-9_]{0,63}[.](?:java|kt)|AndroidManifest[.]xml)$/.test(path) ||
    /^android\/(?:[a-zA-Z0-9_]{1,48}\/){1,6}[a-zA-Z_][a-zA-Z0-9_]{0,63}[.](java|kt)$/.test(path) ||
    /^android\/app\/res\/[a-z][a-zA-Z0-9_-]{0,63}\/[a-z][a-z0-9_]{0,63}[.](xml|png|webp|jpg)$/.test(path) ||
    /^application\/presentation\/[a-zA-Z0-9_-]{1,48}\.compose$/.test(path) ||
    path === "android/app/AndroidManifest.xml");

function files() {
  return call("list").filter(editable);
}
function readSource(path) {
  return call("read", { path });
}

function installLocal(env, source) {
  installTools(env);
  toolset(new Map(Object.entries(source))).install(env);
}
function localCatalog(source = {}, extensionsOnly = false) {
  let offset = 0;
  return transaction(
    { source: {}, original: {}, facts: {} },
    editable,
    env => {
      if (extensionsOnly) offset = env.discover().length;
      installLocal(env, source);
    },
    (env) => env.discover().slice(offset),
    {},
    [],
  ).result;
}
function batchSnapshot(actions) {
  const reads = actions.every(a =>
    ["read", "filesystem.read", "stat", "filesystem.stat"].includes(a?.op) &&
    a.side === undefined && typeof a.path === "string");
  if (!reads) return call("snapshot");
  // The regular transaction still owns line validation, full-read tracking and
  // result limits. Only file contents needed by these operations cross the bridge.
  const source = Object.create(null);
  for (const {path} of actions) {
    if (path in source) continue;
    try {
      source[path] = readSource(path);
    } catch {
      // A missing path or a snapshot-only host still uses the original errors.
      return call("snapshot");
    }
    if (typeof source[path] !== "string") return call("snapshot");
  }
  return {source, original: {}, facts: {}};
}
function runBatch(actions) {
  if (!Array.isArray(actions) || !actions.length || actions.length > 64)
    throw Error("Use 1 to 64 operations.");
  const snapshot = batchSnapshot(actions);
  const memory = JSON.parse(JSON.stringify(session.memory));
  // Recover only read-only native source lookups against this exact revision.
  // Never redirect writes, conflict reads, external projects or ambiguous basenames.
  const corrected = {};
  if (!session.projectId && actions.every(a => ["read","filesystem.read","stat","filesystem.stat"].includes(a?.op)
      && a.side === undefined)) {
    actions = actions.map((a,i) => {
      const path = a.path;
      if (typeof path !== "string" || Object.prototype.hasOwnProperty.call(snapshot.source,path) ||
          !/^(?:android\/(?:[A-Za-z0-9_]+\/)*)?[A-Za-z0-9_]+\.(?:kt|java)$/.test(path)) return a;
      const suffix = "/" + path.split("/").pop();
      const matches = Object.keys(snapshot.source).filter(p => p.startsWith("android/") &&
          p.endsWith(suffix) && editable(p) && inTarget(p));
      if (matches.length !== 1) return a;
      corrected[i] = matches[0];
      return {...a,path:matches[0]};
    });
  }
  const outcome = transaction(
    snapshot,
    editable,
    env => {
      installTools(env);
      // Core edits must still work when an unfinished tool is malformed.
      if (actions.some(a => a?.op === "discover" || a?.op?.startsWith?.("local.")))
        toolset(new Map(Object.entries(snapshot.source))).install(env);
    },
    (env) =>
      actions.map((a) => {
        if (typeof a?.op !== "string") throw Error("Each action needs op.");
        if (a.side !== undefined && ["read","filesystem.read"].includes(a.op)) {
          const value = conflictSource(a);
          if (a.side === "current" && value !== null && !a.end && (!a.start || a.start === 1))
            env.fs.read(a.path);
          return value;
        }
        const name = Object.prototype.hasOwnProperty.call(env.fs, a.op)
          ? "filesystem." + a.op
          : a.op;
        const result = env.execute(name, a);
        if (a.op !== "search") return result;
        // Exact results remain distinct from bounded suggestions. Search never
        // authorizes a write and does not silently redirect any edit.
        const hits = result.slice();
        // Compare nearby conditions without another full model round trip.
        // Read ranges from the same snapshot. A search never grants edit access.
        if (session.researchOnly && hits.length > 1) {
          let budget = 3600;
          for (const hit of hits.slice(0, 12)) {
            if (!budget) break;
            if (hit.line <= 1 || !hits.some(other => other !== hit && other.path === hit.path)) continue;
            const start = Math.max(1, hit.line - 12);
            const before = env.fs.read(hit.path, start, hit.line - 1);
            if (before.length > Math.min(1200, budget)) continue;
            hit.before = before;
            hit.start = start;
            budget -= before.length;
          }
        }
        const settings = session.state.runtimeUI;
        const order = (x,y)=> Number(y.path===settings)-Number(x.path===settings);
        if (!hits.length && typeof a.pattern === "string") {
          const terms = [...new Set(a.pattern.trim().split(/\s+/))];
          if (terms.length > 1) {
            for (const term of terms.filter(t=>t.length>=2).slice(0,4)) {
              for (const hit of env.fs.search(term, a.root, 120).sort(order).slice(0,6)) {
                if (!hits.some(row => row.path===hit.path && row.line===hit.line))
                  hits.push({...hit, matched:term});
              }
            }
          }
        }
        for (const row of hits) if (row.path === settings) row.kind = "screen setting definition";
        return hits.sort(order);
      }),
    memory,
    session.seen,
  );
  if (Object.keys(corrected).length) outcome.corrected = corrected;
  return outcome;
}
function runProgram(code) {
  if (typeof code !== "string" || !code.trim() || code.length > 64000)
    throw Error("Use a short JavaScript function body.");
  // Only the Android sandbox compiles the supplied code. No eval in the agent.
  const program =
    "input=>JSON.stringify((" +
    transaction +
    ")(input,(" +
    editable +
    "),env=>{(" +
    installTools +
    ")(env);(" + toolset + ")(new Map(Object.entries(input.source))).install(env)},function(env){\n" +
    code +
    "\n},JSON.parse(" +
    JSON.stringify(JSON.stringify(session.memory)) +
    ")," +
    JSON.stringify([...session.seen]) +
    "))";
  call("program", { program });
}
function commit(outcome) {
  if (
    !outcome ||
    typeof outcome !== "object" ||
    !outcome.edits ||
    !Array.isArray(outcome.seen) ||
    !outcome.memory ||
    typeof outcome.memory !== "object" ||
    Array.isArray(outcome.memory)
  )
    throw Error("Invalid transaction result.");
  const saved = Object.keys(outcome.edits);
  if (JSON.stringify(outcome.memory).length > 110000)
    throw Error("Keep temporary data below 110k characters.");
  let evidence;
  if (saved.length) {
    if (
      !saved.every(editable) ||
      saved.some(
        (k) =>
          outcome.edits[k] !== null && typeof outcome.edits[k] !== "string",
      )
    )
      throw Error("Changes include a protected or invalid file.");
    if (!saved.every(path => inTarget(path)))
      throw Error("Keep every edit under the working directory. Use complete source paths.");
    if (session.readOnly)
      throw Error("Inspection only. Return findings without changing the project.");
    evidence = call("apply", { edits: outcome.edits });
    session.conflicts = session.conflicts.filter(path => !saved.includes(path));
    session.tested = false;
    session.files = files();
  }
  session.seen = new Set(outcome.seen.filter(editable));
  session.memory = outcome.memory;
  const value = JSON.stringify(outcome.result ?? null);
  const result =
    value.length > 48000
      ? {
          partial: value.slice(0, 46000),
          characters: value.length,
          tip: "Return a smaller result or read specific lines.",
        }
      : outcome.result;
  return { result, saved, changes: call("info").changes, ...(evidence?.diff ? {evidence} : {}) };
}
function conflictSource({path, side, start = 1, end}) {
  if (!session.conflicts.includes(path) || !["base", "current", "branch"].includes(side))
    throw Error("Read a reported conflict path using side base, current or branch.");
  if (!Number.isInteger(start) || start < 1 ||
      end != null && (!Number.isInteger(end) || end < start)) throw Error("Use 1-based line numbers.");
  const source = call("read", {path, side});
  if (source === null) return null;
  if (typeof source !== "string") throw Error("This conflict version is unavailable.");
  return source.split("\n").slice(start - 1, end).join("\n");
}
// Batch independent reads under the same grants and read-before-write
// checks as single reads. An overlarge batch grants no replacement rights.
function readGroup(a) {
  const paths = a.paths;
  if (a.path != null || a.side != null || a.offset != null || a.start != null || a.end != null ||
      !Array.isArray(paths) || !paths.length || paths.length > 8 ||
      paths.some(path => typeof path !== "string" || !path || path.length > 400))
    throw Error("Supply 1–8 paths only. For a range use a single path.");
  const unique = [...new Set(paths)];
  if (session.projectId) {
    const seen = new Set(session.seen), offsets = new Map(session.offsets);
    try {
      const rows = unique.map(path => projectRead(path));
      if (JSON.stringify({files:rows}).length > 10486) throw Error("Read fewer files or page one path.");
      return {files:rows};
    } catch (error) {
      session.seen = seen;
      session.offsets = offsets;
      throw error;
    }
  }
  const outcome = runBatch(unique.map(path => ({op:"read",path})));
  const rows = unique.map((path,i) => ({path:outcome.corrected?.[i] || path,source:outcome.result[i]}));
  if (JSON.stringify({files:rows}).length > 10486) throw Error("Use batch with smaller line ranges.");
  commit(outcome);
  return {files:rows};
}
// A search suggestion carries no read or write grant. Keep only scoped paths,
// never source, across misses within this revision.
function searchReceipt(a, hits) {
  const scope = JSON.stringify([session.revision, a.root || ""]);
  if (session.searchScope !== scope) {
    session.searchScope = scope;
    session.searchPaths = [];
    session.lastMiss = null;
  }
  const exact = hits[0]?.matched ? [] : hits;
  const search = {literal:a.pattern, matches:exact.length, alternatives:exact.length ? [] : hits};
  if (hits.length) {
    session.searchPaths = [...new Set(hits.map(h=>h.path).concat(session.searchPaths))].slice(0,6);
    session.lastMiss = null;
  } else {
    search.previousPaths = session.searchPaths;
    search.repeated = session.lastMiss === a.pattern;
    search.hint = "Read a previous matching file or search for an existing shorter literal. A proposed replacement may not exist yet.";
    session.lastMiss = a.pattern;
  }
  return {result:exact, search};
}
function workspaceAction(a) {
  // A single range never grants multi-file access.
  if (a.op === "read" && Array.isArray(a.paths) && a.paths.length === 1 &&
      a.path === undefined && a.side === undefined && a.offset === undefined &&
      (a.start != null || a.end != null)) {
    const {paths, ...range} = a;
    a = {...range, path: paths[0]};
  }
  if (a.op === "read" && a.paths !== undefined) return readGroup(a);
  if (a.op === "list" && !a.root) return { files: files() };
  if (a.op === "git_diff" || a.op === "git_grep") {
    if (!editable(a.path) || !inTarget(a.path) || !session.seen.has(a.path))
      throw Error("Read the file in this workspace first.");
    return {path:a.path,output:call("read",{path:a.path,git:a.op,pattern:a.pattern})};
  }
  const raw = runBatch(a.op === "batch" ? a.actions : [a]);
  const outcome = commit(raw);
  if (raw.corrected) outcome.correctedPaths = raw.corrected;
  if (a.op !== "batch" && Array.isArray(outcome.result))
    outcome.result = outcome.result[0];
  if (a.op === "read") return { path: raw.corrected?.[0] || a.path, side: a.side, start:a.start, end:a.end, source: outcome.result };
  if (Array.isArray(outcome.result)) {
    if (a.op === "search") Object.assign(outcome, searchReceipt(a,outcome.result));
    if (a.op === "batch") outcome.result = outcome.result.map((value,i) =>
      a.actions[i].op === "search" && Array.isArray(value) ? searchReceipt(a.actions[i],value) : value);
  }
  return outcome;
}
for (const [op, args, description] of [
  ["list", {}, "Editable files. Use filesystem.list with root for all files."],
  ["inspect", { area: "state" }, "Read environment facts"],
  ["discover", {}, "Discover local operations"],
  [
    "read",
    { path: "application/presentation/screen.json" },
    "Read draft, optional start/end lines. For unresolved conflicts set side to base, branch or current.",
  ],
  ["stat", {path: "application/worker.json"}, "Get draft file size, lines and worker editability."],
  ["search", { pattern: "literal" }, "Find lines across Android and runtime code. Optional root and limit."],
  [
    "patch",
    { path: "...", find: "unique literal", replace: "text" },
    "Edit draft",
  ],
  ["git_diff", {path:"..."}, "Git diff of a previously read source file."],
  ["git_grep", {path:"...",pattern:"literal"}, "Git grep in a previously read source file."],
  ["write", { path: "...", value: "text" }, "Create or replace after reading"],
  ["observe", {}, "Inspect current checks and changes"],
  [
    "batch",
    {
      actions: [
        { op: "inspect", area: "app" },
        { op: "read", path: "application/presentation/screen.json" },
      ],
    },
    "Execute a sequence of local operations atomically",
  ],
])
  environment.register(op, args, description, workspaceAction);
