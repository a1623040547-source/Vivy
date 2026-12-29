// Scope is checked by both the mounted worker and the installed host. A writable
// draft path says nothing about whether that draft can be installed.
function capabilities(paths = []) {
  if (!Array.isArray(paths) || paths.length > 8 ||
      paths.some(p => typeof p !== "string" || !p.length || p.length > 400))
    throw Error("Provide up to eight project paths.");
  const state = call("state");
  const builder = state.buildCapabilities || {route: "unknown"};
  const rows = paths.length ? call("paths", {paths: [...new Set(paths)]}) : [];
  const nativeAccess = {};
  for (const path of paths) {
    const root = path.match(/^(application(?:\/skills\/[a-z][a-z0-9_]{0,30}){1,8})\/native\//)?.[1];
    if (!root || nativeAccess[root]) continue;
    const manifest = root + "/skill.json";
    try {
      // Never load credentials or render an entire manifest as instructions.
      const owners = JSON.parse(readSource(manifest)).nativeAccess;
      if (owners && typeof owners === "object")
        nativeAccess[root] = JSON.stringify(owners).length <= 1800 ? owners : {read:manifest};
    } catch { /* A missing manifest is not a permission grant. */ }
  }
  return {
    ...(Object.keys(nativeAccess).length ? {nativeAccess} : {}),
    build: state.build,
    builder,
    files: rows.map(row => {
      const writable = row.editable && editable(row.path) && inTarget(row.path,state);
      const route = !writable ? "protected" : row.native ? builder.route : "runtime";
      return {...row, editable: writable, route:inTarget(row.path,state) ? route : "outsideTarget"};
    }),
  };
}

// Keep real, scoped failures separate from model-generated explanations,
// tool arguments and text returned by user-defined scripts.
function recordHostFailure(tool, result) {
  const message = diagnostic(result?.error || result?.message || result?.evidence);
  const denied = result?.code === "declined" || /\b(declined|cancelled|canceled)\b/i.test(message);
  if (denied) session.declined.add(tool);
  if (message || denied) session.hostFailure = {
    revision: session.revision, step: session.steps, tool, denied, message,
  };
}

function repairLocation(message) {
  const match = /(?:^|[\s/])((?:android|application(?:\/skills\/[\w-]+){1,8}\/native)\/[\w/-]+\.[a-z]+):(\d+)(?::(\d+))?/.exec(message);
  if (!match || !session.files.includes(match[1])) return;
  const line = Number(match[2]);
  if (!Number.isSafeInteger(line) || line < 1) return;
  const start = Math.max(1, line - 3);
  return {op: "read", path: match[1], start, end: line + 3};
}
