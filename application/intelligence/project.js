function projectCall(args) {
  const reply = call("project", args);
  if (reply.error) throw Error(reply.error);
  return reply;
}

function projectRead(path, offset = 0) {
  if (!Number.isInteger(offset) || offset < 0) throw Error("Expected a file offset.");
  const row = projectCall({action: "read", path, offset});
  if (row.revision !== session.state.project.revision)
    throw Error("Revision changed. Inspect the current project again.");
  if (row.body.length > 12000) {
    const size = /[\ud800-\udbff]/.test(row.body[11999]) ? 11999 : 12000;
    row.body = row.body.slice(0, size);
    row.next = offset + size;
  }
  if (!session.offsets) session.offsets = new Map();
  if (offset === 0 || session.offsets.get(path) === offset) {
    if (row.next != null) session.offsets.set(path, row.next);
    else {
      session.offsets.delete(path);
      session.seen.add(path);
    }
  }
  return row;
}

function projectEdit(changes) {
  const s = session;
  if (s.readOnly) throw Error("This request is inspection only.");
  if (!Array.isArray(changes) || !changes.length) throw Error("Supply a list of file edits.");
  const edits = changes.map(change => {
    const {op, path, body, value, text, find, replace} = change;
    if (!["patch", "write", "remove"].includes(op) || typeof path !== "string")
      throw Error("Use patch, write or remove on a project path.");
    if (!inTarget(path)) throw Error("Use a project path under the working directory.");
    if (op !== "patch" && s.state.project.files.includes(path) && !s.seen.has(path))
      throw Error("Read the existing file before replacing or deleting it: " + path);
    if (op === "write") return { op, path, body: body ?? value ?? text };
    return op === "patch" ? { op, path, find, replace } : { op, path };
  });
  phase("edit");
  const saved = projectCall({action: "edit", revision: s.state.project.revision, changes: edits});
  if (!saved.saved || !saved.revision) throw Error("Revision not saved.");
  s.revision++;
  s.lastSaved = saved.paths.slice(0, 8);
  s.work.active = true;
  s.failure = null;
  s.seen.clear();
  phase("review");
  const result = { saved: saved.paths, revision: saved.revision, built: false, readback: [] };
  const current = call("state").project;
  if (current?.id !== s.projectId || current.revision !== saved.revision)
    throw Error("Saved, but the project advanced. Recheck the latest files.");
  s.state.project = current;
  s.observedRevision = current.revision;
  s.offsets = null;
  for (const path of s.lastSaved) {
    if (!current.files.includes(path)) result.readback.push({ path, removed: true });
    else {
      const { body, next } = projectRead(path);
      const partial = body.length > 2000 || next != null;
      if (partial) {
        s.seen.delete(path);
        s.offsets.delete(path);
      }
      result.readback.push({ path, body: body.slice(0, 2000), partial });
    }
  }
  return next(result);
}

function projectDecision(action) {
  const s = session;
  const p = s.state.project;
  if (!p || p.id !== s.projectId || p.unavailable) throw Error("Project disconnected.");
  if (s.observedRevision !== p.revision) {
    s.seen.clear();
    s.offsets = null;
    s.observedRevision = p.revision;
  }
  const op = action.op === "project" ? action.action : action.op;
  switch (op) {
    case "install":
    case "export":
      if (!action.receipt || s.readOnly) throw Error("No project delivery receipt.");
      return next(action.receipt);
    case "list":
    case "plan":
    case "state":
      return next({ project: p, instruction: s.readOnly ? "Inspect relevant sources only." :
        "Read relevant files and address all requested changes." });
    case "history":
      return next(historyPage(action));
    case "search":
      if (s.researchOnly && s.readOnly && action.also !== undefined)
        return next(projectCall({action:op, query:action.query, also:action.also, revision:p.revision}));
      return next(projectCall({action: op, query: action.query}));
    case "read":
      if (s.researchOnly && s.readOnly && action.paths !== undefined)
        return next(projectCall({action:"read", paths:action.paths, revision:p.revision}));
      return next(action.paths !== undefined ? readGroup(action) : projectRead(action.path, action.offset));
    case "batch":
    case "edit":
    case "patch":
    case "write":
    case "remove":
      if (action.revision !== undefined && action.revision !== p.revision)
        throw Error("Stale project revision. Inspect the current files.");
      return projectEdit(op === "batch" ? action.actions : op === "edit" ? action.changes : [action]);
    case "clarify":
    case "answer":
    case "finish":
    case "blocked": {
      const text = action.text || action.summary || action.reason;
      if (typeof text !== "string" || !text.trim()) throw Error("Supply a response.");
      if (op === "clarify") return end(text, false, "Waiting");
      return answer(text, op === "blocked" ? "Failed" : "Completed", action);
    }
    default:
      throw Error("Use the available project tools for this workspace.");
  }
}
