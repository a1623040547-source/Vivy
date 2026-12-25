// Only host evidence for the exact revision can create a proposal. The
// protected Android approval and post-activation checks still run separately.
function hasAssertions(checks, live) {
  return Array.isArray(checks) && Array.isArray(live) &&
    (checks.some(s => ["tool", "probe", "fixture"].includes(s?.op) && typeof s.selector === "string" && s.selector.trim()) ||
      [...checks, ...live].some(s => ["visible", "actionable", "absent", "placed", "bound", "retained"].includes(s?.op) ||
      s?.op === "expect" && ("value" in s || s.text)));
}

function sampleKey(step) {
  return JSON.stringify([step.op, step.selector, step.entry, step.input, step.value]);
}

function checkRequest(action) {
  const prior = session.lastSuite;
  const checks = action.checks || [];
  const liveChecks = action.liveChecks || [];
  if (!Array.isArray(checks) || !Array.isArray(liveChecks)) throw Error("Use arrays for checks and liveChecks.");
  if (prior && !checks.length && !liveChecks.length && !action.selectors?.length)
    return prior;
  if (prior && session.failedSuite && !hasAssertions(checks, liveChecks) &&
      hasAssertions(prior.checks, prior.liveChecks))
    throw Error("Keep the failed result checks when retesting. Repair the implementation or correct an invalid test.");
  // Preserve a concrete counterexample through edits, even if a later action
  // offers only unrelated checks. Fixture inputs stay local to this request.
  const required = session.failedSamples || [];
  const correction = typeof action.correctTests === "string" && action.correctTests.trim();
  if (correction) session.failedSamples = required.filter(sample => !checks.some(step =>
    step?.op === sample.op && step.selector === sample.selector && step.entry === sample.entry &&
    step.criterion === sample.criterion && typeof step.input === "string" && typeof step.value === "string" &&
    sampleKey(step) !== sampleKey(sample)));
  const missing = (session.failedSamples || []).filter(sample =>
    !checks.some(step => step && sampleKey(step) === sampleKey(sample)));
  return { selectors: action.selectors || [], checks: [...missing, ...checks], liveChecks };
}

function updateSamples(checks, probes) {
  const samples = checks.filter(step => ["probe", "fixture"].includes(step?.op));
  const observed = probes.filter(p => p.suite === "request");
  const required = new Set((session.failedSamples || []).map(sampleKey));
  samples.forEach((step, i) => {
    if (observed[i]?.status === "failed") required.add(sampleKey(step));
  });
  session.failedSamples = [];
  const indices = [];
  checks.forEach((step, i) => {
    if (step && required.delete(sampleKey(step))) {
      session.failedSamples.push(step);
      indices.push(i);
    }
  });
  return indices;
}

function needsObservation(proof) {
  return !!(proof?.gaps?.length || proof?.unobserved?.length);
}

// Evaluate the exact run independently of whether this action also requested submission.
function verifiedRuntime(run, result, audit) {
  const s = session;
  const c = result.coverage;
  if (run.native || s.conflicts.length || s.declined.size ||
      !s.tested || s.testedRevision !== run.revision || s.revision !== run.revision ||
      result.stage !== "runtimePreview" || result.requiresInstall !== false || result.targetTested !== true ||
      !c?.revision || c.revision !== audit.verification?.coverage?.revision ||
      c.baseVersion !== run.base || c.hostBuild !== run.build ||
      c.preflight !== true || c.syntax !== "passed" || c.agentReplay?.passed === false ||
      !["passed", "not requested"].includes(c.toolContracts)) return false;
  const empty = rows => Array.isArray(rows) && rows.length === 0;
  if (!empty(c.gaps) || !empty(c.unobserved) || !empty(c.outcomes?.pending) ||
      !empty(audit.outcomes?.pending) || !empty(audit.scripts?.pending) ||
      audit.scripts?.passed !== true || audit.project.pending?.some(name => name !== "liveVerification") ||
      !Array.isArray(c.probes) || c.probes.some(p => p.status !== "passed")) return false;
  if (![result.changes, audit.changed].every(paths => Array.isArray(paths) &&
      paths.length === run.paths.length && run.paths.every(path => paths.includes(path)))) return false;

  const criteria = s.work.criteria;
  if (!criteria.length || JSON.stringify(c.criteria) !== JSON.stringify(criteria) ||
      !Array.isArray(c.witnesses) || c.witnesses.length < criteria.length) return false;
  const ids = new Set(), covered = new Set();
  for (const w of c.witnesses) {
    if (!w.id || ids.has(w.id) || w.status !== "passed" || w.scope !== "request" ||
        !Number.isInteger(w.criterion) || w.criterion < 1 || w.criterion > criteria.length) return false;
    const bound = s.lastSuite.checks.some(step =>
      step?.op === w.op && hasAssertions([step], []) &&
      String(step.selector).replace(/^#/, "") === w.selector &&
      (step.criterion ?? (criteria.length === 1 ? 1 : 0)) === w.criterion);
    if (!bound) return false;
    ids.add(w.id);
    covered.add(w.criterion);
  }
  return covered.size === criteria.length;
}

function proposalMode(requested) {
  const s = session;
  if (requested !== true || s.state.fullAccess !== true || s.manual || s.readOnly || s.draftQuestion ||
      !s.tested || s.verifiedRuntimeRevision !== s.revision || s.declined.size || s.conflicts.length ||
      s.verification?.pending?.length || needsObservation(s.verification)) return "review";
  return call("state", {accessOnly:true}).fullAccess === true ? "apply" : "review";
}

function verify(action) {
  const info = call("info");
  if (session.conflicts.length) throw Error("Resolve remaining merge conflicts before testing.");
  if (session.feedbackRevision === session.revision)
    throw Error("Apply the latest requested revision to the selected draft before resubmitting.");
  if (!info.changes.length) throw Error("No draft changes to verify.");
  if (!session.manual && !session.work.criteria.length) {
    return next({
      repairRequired: true,
      error: "Missing acceptance criteria for this draft.",
      instruction: "Keep the existing draft. Plan all requested outcomes with plan, then use execute to test them together.",
      ...inspectProject(),
    }, true);
  }
  const request = checkRequest(action);
  const compileOnly = !!info.nativeChange && !session.manual && (action.op !== "build" || action.compileOnly === true);
  const signature = JSON.stringify([session.revision, request, compileOnly]);
  if (signature === session.rejected)
    throw Error("These checks already failed on this revision. Repair the cause before retesting.");
  if (session.tested && signature === session.accepted)
    return next(session.verification);
  session.tested = false;
  session.proposal = String(action.summary || "").slice(0, 400);
  session.lastSuite = request;
  session.checkAttempt = session.revision;
  phase("test");
  session.runningCheck = {
    revision: session.revision, signature, native: info.nativeChange,
    base: info.id, build: info.code, paths: info.changes,
  };
  // A final edit can also establish the plan. Bind both in the same request,
  // before Android reads the criteria and assigns observations to them.
  call(info.nativeChange ? "build" : "execute", session.manual ? request : {...request, compileOnly, checkpoint:checkpoint()});
}

function submit(action) {
  if (action.checks || action.liveChecks || action.selectors) return verify(action);
  if (!session.tested || session.testedRevision !== session.revision)
    return verify(action);
  const text = String(action.summary || session.proposal || "").trim();
  if (!text) throw Error("Describe the change for review.");
  end(text, proposalMode(action.apply));
}

function tested(result) {
  const run = session.runningCheck;
  if (!run || run.revision !== session.revision) return;
  session.runningCheck = null;
  if (session.manual) {
    if (result.passed === true) return end(session.proposal, "review");
    return next(result, true);
  }
  if (result.compilation?.compiled && result.compilation.signed === false) {
    session.tested = false;
    session.verification = {revision:session.revision, stage:"compileOnly",
      compilation:result.compilation, targetTested:false};
    return next(session.verification);
  }
  const audit = inspectProject();
  const ok = result.passed === true && audit.project?.passed === true;
  const evidence = diagnostic(!audit.project?.passed && audit.project?.errors?.length
    ? audit.project.errors[0].issue || audit.project.errors[0]
    : result.evidence);
  const pending = audit.outcomes?.pending || session.state.outcomes?.pending || [];
  const gaps = (result.coverage?.gaps || []).filter(Number.isInteger).slice(0, 8);
  const unobserved = (result.coverage?.unobserved || []).slice(0, 8).map(item => diagnostic(item).slice(0, 120));
  const measurements = result.coverage?.probes || [];
  const sampleIndices = updateSamples(session.lastSuite.checks, measurements);
  const probes = measurements.slice(0, 8).map(p => ({
    selector: diagnostic(p.selector).slice(0, 100), status: p.status, criterion: p.criterion,
  }));
  session.verification = {
    revision: session.revision, stage: result.stage, passed: ok,
    evidence, requiresInstall: !!result.requiresInstall,
    gaps, probes, unobserved, sampleIndices,
    targetTested: result.targetTested,
    externalEffectsTested: result.externalEffectsTested === true,
    pending: pending.slice(0, 8).map(item => diagnostic(item.operation || item).slice(0, 100)),
  };
  session.currentCheck = session.verification;
  session.tested = ok;
  session.failedSuite = !ok;
  if (ok) {
    session.accepted = run.signature;
    session.testedRevision = session.revision;
    session.failure = null;
  } else {
    session.rejected = run.signature;
    session.work.repairs++;
  }
  const enrich = ok && !result.requiresInstall && needsObservation(session.verification);
  phase(!ok ? "repair" : enrich ? "observe" : "review", { test: result.stage, passed: ok, gaps });
  const verified = ok && verifiedRuntime(run, result, audit);
  session.verifiedRuntimeRevision = verified ? run.revision : null;
  // Give the exact failing assertion and project diagnostics priority over
  // outlines, which can be clipped by the per-model context window.
  return next({
    ...session.verification,
    reviewRequired: ok,
    repairRequired: !ok,
    suggestedRead: ok ? undefined : repairLocation(evidence),
    outcomes: audit.outcomes,
    coverage: result.coverage,
    scripts: audit.scripts,
    compilation: result.compilation,
    project: audit.project,
    changes: result.changes,
    preview: audit.preview,
    outline: audit.outline,
    hasConversation: audit.hasConversation,
  }, !ok);
}
