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
    const root = path.match(/^(application\/skills\/[a-z][a-z0-9_]{0,30})\/native\//)?.[1];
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
    ...(options.op === "blocked" && s.state.skills?.length ? {catalog:recoveryCatalog(s)} : {}),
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

function recoveryCatalog(s) {
  const apps = s.state.skills || [];
  const recent = s.receipts.slice(-4).map(r => r.receipt?.namespace);
  const preferred = new Set([...(s.state.attachedSkills || []), ...recent]);
  return [...apps].sort((a,b) => Number(preferred.has(b.id))-Number(preferred.has(a.id)))
    .slice(0,8).map(({id,actions,resources}) => ({
      id, actions, resources:Object.keys(resources || {}),
      describe:{op:"skill",namespace:id,action:"describe"}
    }));
}

// A request to pause is never consent. Reconsider an unexplained stop once
// before waiting, using only host observations. A second question can still reach the
// user on older models. Do not re-run tools, approvals or effects here.
function reviewStop(action) {
  const s = session;
  const question = action.op === "clarify";
  if ((!question && action.op !== "blocked") || s.manual || s.declined.size ||
      s.hostFailure?.denied || s.steps >= s.limit) return false;
  if (question) {
    const boundary = ["input","conflict","scope","approval","external"].includes(action.reason);
    const missing = typeof action.missingDecision === "string" && action.missingDecision.trim();
    const duplicate = s.replies.some(r => r.reply && r.question.trim() === String(action.text || "").trim());
    if (boundary && missing && !duplicate) return false;
    // A correction must not silence a later, unrelated question.
    if (s.questionReviewed === s.steps - 1) return false;
    s.questionReviewed = s.steps;
  } else {
    // Existing checkOutcome/continueWork already probe build and edit blockers.
    if (s.blockerReviewed || s.hostFailure || s.verification?.passed === false ||
        !s.projectId && (s.work.criteria.length || s.work.outcome || s.work.active ||
        s.state.delivery?.canBuildCurrent && !s.state.skills?.length)) return false;
    s.blockerReviewed = true;
  }
  workNote(localText("Checking available tools and earlier decisions before pausing.",
    "正在核对已有决定和可用工具，检查能否继续。"));
  next({review:action.op, catalog:recoveryCatalog(s), observed:s.receipts.slice(-3), delivery:s.state.delivery,
    instruction:"No permission was granted. Use existing choices within their scope. Continue authorized work or inspect alternatives (skill describe/resource) for technical obstacles. Respect explicit approval gates. For a real missing choice use clarify with reason input, conflict, scope, approval or external, missingDecision and text. For a verified blocker use blocked with the observed cause. Do not repeat uncertain effects."});
  return true;
}
