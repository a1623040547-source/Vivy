// Scope is checked by both the mounted worker and the installed host. A writable
// draft path says nothing about whether that draft can be installed.
function capabilities(paths = []) {
  if (!Array.isArray(paths) || paths.length > 8 ||
      paths.some(p => typeof p !== "string" || !p.length || p.length > 400))
    throw Error("Provide up to eight project paths.");
  const state = call("state");
  const builder = state.buildCapabilities || {route: "unknown"};
  const rows = paths.length ? call("paths", {paths: [...new Set(paths)]}) : [];
  return {
    build: state.build,
    builder,
    files: rows.map(row => {
      const writable = row.editable && editable(row.path) && inTarget(row.path,state);
      const route = !writable ? "protected" : row.native ? builder.route : "runtime";
      return {...row, editable: writable, route:inTarget(row.path,state) ? route : "outsideTarget"};
    }),
  };
}

// Resolve only project filenames, never a device path or document URI.
function relatedPaths(text, changes) {
  const names = session.files;
  const paths = new Set();
  const matches = String(text || "").match(/(?:[\w-]+\/)*[\w-]+\.(?:java|kt|json|compose|js|xml)\b/g) || [];
  for (const name of matches.slice(0, 12)) {
    const hits = names.filter(p => p === name || p.endsWith("/" + name));
    if (hits.length === 1) paths.add(hits[0]);
    else if (/^(android|application)\//.test(name)) paths.add(name);
  }
  for (const name of [...changes, ...session.work.targets]) paths.add(name);
  return [...paths].slice(0, 8);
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
  const match = /(?:^|[\s/])((?:android|application\/skills\/[\w-]+\/native)\/[\w/-]+\.[a-z]+):(\d+)(?::(\d+))?/.exec(message);
  if (!match || !session.files.includes(match[1])) return;
  const line = Number(match[2]);
  if (!Number.isSafeInteger(line) || line < 1) return;
  const start = Math.max(1, line - 3);
  return {op: "read", path: match[1], start, end: line + 3};
}

function unresolved(info, proof) {
  const draft = info.changes.length > 0;
  const failure = session.hostFailure;
  const stopped = failure?.revision === session.revision && failure.denied;
  const actual = proof && !proof.passed ? proof.evidence
    : failure?.revision === session.revision ? failure.message : "";
  const summary = stopped
    ? localText("You cancelled this operation. I stopped it.", "你已取消这项操作，我已停止。")
    : actual
      ? localText("I couldn't finish this change. Last diagnostic: ", "未完成这次修改。最近一次检查结果为 ") + actual
      : localText("I couldn't complete the change or confirm a technical blocker.",
          "我没能完成这次修改，也没有查到能证实的技术限制。");
  session.stop = {cause: stopped ? "declined" : actual ? "diagnostic" : "unconfirmed",
    phase: session.work.phase, step: session.steps};
  return end(summary + (draft ? localText(" Draft saved, not applied.", " 草稿已保存，未应用。") : ""),
    false, draft ? "Paused" : "Failed");
}

// A premature answer cannot stand in for an edit or for a proven limitation.
// Only read-only probes run automatically. A new operation is a new decision.
function continueWork(text, info, options) {
  const s = session;
  const proof = s.currentCheck && s.currentCheck.revision === s.revision ? s.currentCheck : null;
  if (s.tested && proof?.passed) {
    if (proof.requiresInstall || needsObservation(proof) || s.steps >= s.limit) return reviewVerified();
    if (s.redirects++ === 0 && s.steps < s.limit) return next({
      reviewRequired:true, lastCheck:proof,
      instruction:"Review the tested draft. Finish only if the requested work is complete. Otherwise fix the gap or identify the unmet criterion.",
    });
    return end(localText("Review incomplete. Saved the unsubmitted draft.", "复核尚未完成，修改已保留在草稿中。"), false, "Paused");
  }
  if (s.declined.size) return unresolved(info, proof);
  if (s.steps >= s.limit) {
    if (!closeDraft()) return unresolved(info, proof);
    return;
  }
  const host = s.hostFailure?.revision === s.revision ? s.hostFailure : null;
  const budget = host || proof ? 1 : 2;
  if (s.redirects >= budget) return unresolved(info, proof);
  const claimed = Array.isArray(options.paths) ? options.paths.filter(p => typeof p === "string") : [];
  const paths = relatedPaths([claimed.slice(0,8).join(" "), text, s.goal, proof?.evidence].join(" "), info.changes);
  const probe = capabilities(paths);
  const hasEdits = info.changes.length > 0;
  const incomplete = !proof;
  s.redirects++;
  phase(proof || host ? "repair" : "inspect");
  return next({
    incomplete, capabilityCheck: probe, repairRequired: !!(host || proof),
    lastCheck: proof || undefined, hostFailure: host || undefined,
    suggestedRead: repairLocation(proof?.evidence || ""),
    changes: info.changes, next: route(s, info.changes).next,
    instruction: proof || host
      ? "Identify the cause using the actual diagnostic. Repair and retest the same draft. Never repeat a denied action. Use a different viable route for missing capabilities."
      : hasEdits
        ? "Run execute on the existing draft. Supply meaningful probes where possible. Missing assertions can remain pending. Do not repeat the edit."
        : "No change has been made. Use the fresh file permissions and build route. Inspect the implementation, then edit. Readable and editable are separate from installable. Do not infer a missing permission.",
    ...inspectProject(),
  });
}
