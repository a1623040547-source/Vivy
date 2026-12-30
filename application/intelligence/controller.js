// Adaptive sessions renew only on changed tool evidence. Plans, progress
// messages, retries, current-state counters and self-reported success do not
// advance the window. A user-selected ceiling is never extended.
function creditProgress(s, result, failed, row) {
  const window = s.state.idleWindow;
  if (!window || !s.lastOp || !s.steps || failed || !result ||
      result.ok === false || result.error || result.passed === false) return false;
  const edited = !!result.saved?.length && s.revision > 0;
  if (!edited) {
    // Batch inspection can include clocks, changing counters and progress
    // from this very request. Credit only file observations or real writes.
    if (s.lastOp === "batch" && !JSON.parse(s.lastAction).actions?.every(a =>
        /^(?:filesystem\.)?(?:read|search|stat|diff|list)$/.test(a.op))) return false;
    if (result.passed !== true && result.changed !== true &&
        !["read","search","stat","batch","project","history","skill","knowledge","diff"].includes(s.lastOp))
      return false;
  }
  // A short in-memory fingerprint keeps long reads out of checkpoints.
  // Receipt identity excludes the model's arguments for observational tools.
  const evidence = edited ? s.lastAction : s.skillAttempt ? JSON.stringify(result) : row;
  let hash = 0;
  for (let i = 0; i < evidence.length; i++) hash = (Math.imul(hash,31) + evidence.charCodeAt(i)) | 0;
  const key = s.lastOp + "/" + evidence.length + "/" + hash;
  const seen = s.evidenceKeys ||= new Set();
  if (seen.has(key)) return false;
  seen.add(key);
  if (seen.size > 512) seen.delete(seen.values().next().value);
  s.progressStep = s.steps;
  s.limit = s.steps + window;
  return true;
}

function diagnostic(text) {
  return String(text || "").replace(/[\u0000-\u001f\s]+/g, " ")
    .replace(/\b(?:sk-[\w-]+|Bearer\s+\S+|data:\S+)/gi, "[redacted]").trim().slice(0, 480);
}
function rememberFailure(result) {
  const s = session;
  const reason = diagnostic(result?.error || result?.evidence || result?.reason ||
    result?.instruction || "The operation returned no result.");
  const stage = result?.stage || s.lastOp || s.work.phase;
  s.failure = { step: s.steps, revision: s.revision, stage, reason };
  const key = JSON.stringify([s.revision, stage, reason, s.skillAttempt || s.lastAction]);
  const count = (s.failures.get(key) || 0) + 1;
  s.failures.set(key, count);
  return count;
}

function checkpoint() {
  const s = session;
  const changes = call("info").changes;
  const saved = {
    goal: s.goal,
    replies: s.replies.map(({ question, reply }) => ({ question, reply })),
    work: s.work,
    turn: turnCheckpoint(s),
    receipts: s.receipts,

    acceptance: s.acceptance,
    revision: s.revision,
    ...(s.projectId ? {project: {
      id: s.projectId, revision: s.state.project.revision, paths: s.lastSaved || [],
    }} : {}),
    changed: changes.length,
    changes: changes.slice(0, 16),
    budget: { used: s.steps, limit: s.limit, progressStep: s.progressStep },
    verification: s.verification,
    failure: s.failure,
    stop: s.stop,
    acceptanceParent:s.acceptanceParent,
    results: (s.priorResults || []).concat(s.history.filter(r => !r?.interrupted).slice(-4).map((r) => {
      if (r?.tool === "skill") return skillReceipt(r.namespace,r.action,r);
      if (r?.passed !== undefined || r?.evidence)
        return { passed: r.passed, stage: r.stage, evidence: diagnostic(r.evidence) };
      if (r?.error) return { error: diagnostic(r.error) };
      if (r?.saved?.length) return { saved: r.saved.slice(0, 3) };
      return r?.path ? { read: String(r.path).slice(0, 200) } : { observed: true };
    })).slice(-4),
  };
  // Android also escapes slashes. Keep the latest decision, diagnostics and
  // original criteria, even when the previous conversation was very long.
  const oversized = () => wireSize(saved) > 19000;
  if (oversized()) {
    saved.work = { ...s.work, recent: [], steps: s.work.steps.map(step => excerpt(step, 96)) };
    saved.receipts = s.receipts.slice(-3);
    saved.results = saved.results.slice(-1);
    saved.changes = changes.slice(0, 3);
    saved.acceptance = diagnostic(saved.acceptance);
  }
  trimReplies(saved.replies, oversized);
  while (oversized() && saved.goal.length > 500) saved.goal = shorten(saved.goal);
  if (oversized()) {
    saved.turn.files = [];
    saved.receipts = [];
    saved.results = [];
    saved.work.targets = [];
    saved.work.steps = [];
    saved.changes = [];
    if (saved.project) saved.project.paths = [];
  }
  // Retain the failed sample identities and explicit limits even when a
  // legacy checkpoint contains very large verification detail.
  if (oversized()) {
    const v = saved.verification;
    if (v) saved.verification = {
      revision:v.revision, stage:diagnostic(v.stage), passed:v.passed,
      evidence:diagnostic(v.evidence), requiresInstall:v.requiresInstall,
      sampleIndices:v.sampleIndices?.filter(Number.isInteger).slice(0, 128), gaps:v.gaps?.slice(0, 8),
    };
    saved.goal = excerpt(saved.goal, 440);
    saved.replies = saved.replies.slice(-1).map(({question,reply}) =>
      ({question:excerpt(question,160),reply:excerpt(reply,240)}));
    saved.work = {
      active:s.work.active, phase:s.work.phase,
      criteria:s.work.criteria.slice(0,8).map(c => excerpt(c,180)),
      outcome:s.work.outcome, repairs:s.work.repairs,
      targets:[], steps:[], recent:[],
    };
  }
  if (oversized()) {
    const tools = hostOperations.map(([name]) => name);
    const safe = names => (names || []).filter(name => tools.includes(name) ||
      /^skill(?:\.[a-z][a-z0-9_]{0,30}\.[a-z][a-z0-9_]{0,30}(?:\.[0-9a-f]{32})?)?$/.test(name));
    return {
      goal: diagnostic(saved.goal), revision: s.revision, project: saved.project, budget: saved.budget,
      work: {active:!!s.work.active, steps:[], targets:[],
        criteria:saved.work.criteria.map(c => diagnostic(c).slice(0,180))},
      turn: {
        targetKey:saved.turn.targetKey, decisions:saved.turn.decisions, readOnly:s.readOnly,
        draftQuestion:!!s.draftQuestion, clarifying:s.clarifying, originalGoal:saved.turn.originalGoal,
        declined:safe(saved.turn.declined), completed:safe(saved.turn.completed),
        uncertain:safe([...new Set([...saved.turn.uncertain,
          ...Object.keys(saved.turn.skillReceipts || {}).filter(name => saved.turn.skillReceipts[name]?.userReported)])]),
        deliveryAttempted:true,
      },
    };
  }
  return saved;
}

function pause(cause) {
  session.stop = {cause, phase:session.work.phase, step:session.steps};
  end("", false, "Paused");
}

function next(result, failed = false) {
  const s = session;
  if (!s) return;
  if (s.manual) return end(
    result?.evidence || result?.error || "The local change could not be verified.",
    false, "Failed",
  );
  try {
    if (s.steps) {
      const outcome = failed ? (result?.passed === false || result?.code === "check_failed") ? "check_failed" : "operation_failed"
        : undefined;
      const metrics = {};
      if (!failed && result) {
        if (s.lastOp==="read" && typeof result.source==="string") {
          metrics.sourceChars = result.source.length;
          const prior = (s.recentReads || []).lastIndexOf(JSON.stringify(result));
          if (prior >= 0) metrics.sameAs = s.steps + (s.priorDecisions || 0) - s.recentReads.length + prior;
        }
        if (result.saved?.length) metrics.savedFiles = result.saved.length;
        if (s.lastOp==="search" && Array.isArray(result.result)) metrics.matched = result.result.length;
      }
      progress(localText("Preparing context…","正在整理上下文…"),"prepare",outcome,metrics);
    }
    if (s.steps || s.restored || s.clarifying) s.state = call("state");
    if (s.targetKey !== targetKey(s.state))
      return stopWithNotice(localText("Reopen the original workspace.", "请重新打开本轮原有的工作空间。"));
    if (s.projectId && (s.state.project?.id !== s.projectId || s.state.project.unavailable))
      throw Error("Project disconnected.");
  } catch (error) {
    if (!s.projectId) throw error;
    return stopWithNotice(localText("Reopen the project in Workspace.", "请在工作空间中重新打开项目。"));
  }
  const count = failed ? rememberFailure(result) : 0;
  // Distinct resource probes can legitimately return the same diagnostic.
  // Track each request separately while retaining the inactivity window.
  if (result !== undefined) {
    observeStep(s,result);
    const receipt = JSON.stringify(s.skillAttempt ? [s.skillAttempt,result] : result);
    // Project search may return identical empty receipts for different queries.
    // Distinguish those probes without renewing the evidence budget.
    const projectAction = s.projectId && s.lastAction &&
      (s.lastOp === "project" || s.lastOp === "search") ? JSON.parse(s.lastAction) : null;
    const row = projectAction && (s.lastOp === "search" || projectAction.action === "search") ?
      JSON.stringify(String(projectAction.query ?? "").trim()) + receipt : receipt;
    const reading = !failed && ["read","search","list","git_diff","git_grep"].includes(s.lastOp);
    if (!reading) {
      s.repeatedReads = 0;
      s.recentReads = [];
    } else {
      const reads = s.recentReads ||= [];
      s.repeatedReads = reads.includes(row) ? (s.repeatedReads || 0)+1 : 0;
      const previous = reads.lastIndexOf(row);
      if (previous >= 0) result = {...result,repeat:true,
        unchanged:true,
        previousStep:(s.priorDecisions || 0)+s.steps-(reads.length-previous)};
      reads.push(row);
      if (reads.length>5) reads.shift();
    }
    const advanced = creditProgress(s, result, failed, receipt);
    s.repeats = s.previous === row && !failed && !advanced ? (s.repeats || 0) + 1 : 0;
    s.previous = row;
    if (s.repeats || count >= 2) result = {...result, repeat:true};
    s.history.push(result);
    while (s.history.length > 1 && (s.history.length > 12 || JSON.stringify(s.history).length > 96000))
      s.history.shift();
  }
  if (count >= 3 || s.repeats >= 2 || s.repeatedReads >= 2) return pause("repeated");
  if (s.steps >= s.limit) return pause(s.state.idleWindow ? "stalled" : "budget");
  dispatchStep(s, ++s.steps, 0);
}

function dispatchStep(active, step, retry) {
  if (session !== active || session.steps !== step) return;
  try {

    let extensions;
    if (step === 1 && !active.readOnly) {
      extensions = [];
      if (!active.projectId) {
        const modules = {};
        for (const path of active.files)
          if (path.startsWith("application/tools/") && path.endsWith(".json") && !path.endsWith("/.skill/skills.json")) modules[path] = readSource(path);
        try { extensions = localCatalog(modules, true); }
        catch { extensions = localCatalog({}, true); } // malformed draft modules must remain repairable
      }
      for (const app of active.state.skills || []) {
        for (const action of app.actions) {
          const {description,effect,fields,required,format} = app.specs[action];
          extensions.push({skill:app.id,action,help:JSON.stringify({description,effect,fields,required,format})});
        }
        for (const name of [...(app.tools || []),...(app.scripts || [])])
          extensions.push({skill:app.id,action:"run",entry:name,help:"Run installed tool with named args."});
        for (const name of Object.keys(app.resources || {}))
          extensions.push({skill:app.id,action:"resource",entry:name,help:app.resources[name]});
      }
      for (const [operation,help] of Object.entries(active.projectId ? {} : active.state.operations || {}))
        if (!operation.startsWith("attachment.")) extensions.push({operation,help});
    }
    call("request", {
      extensions, inspect: !!(active.readOnly || active.draftQuestion),
      step,
      checkpoint: checkpoint(),
      observation: active.history.length ? packObservation(active, 10500) : "{}",

    });
  } catch (error) {
    if (retry < 2)
      return setTimeout(() => dispatchStep(active, step, retry + 1), 160 * (retry + 1));
    rememberFailure({ stage: "request", error: error.message });
    pause("dispatch");
  }
}
