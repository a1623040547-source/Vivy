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
  const signature = JSON.stringify([session.revision, request]);
  if (signature === session.rejected)
    throw Error("These checks already failed on this revision. Repair the cause before retesting.");
  if (session.tested && signature === session.accepted)
    return reviewVerified((action.finish === true || action.op === "finish") && action.apply);
  session.tested = false;
  session.proposal = String(action.summary || "").slice(0, 400);
  session.lastSuite = request;
  session.checkAttempt = session.revision;
  phase("test");
  session.runningCheck = {
    revision: session.revision, signature, native: info.nativeChange,
    base: info.id, build: info.code, paths: info.changes,
    submit: action.op === "finish" || action.finish === true,
    apply: action.apply === true,
    finalEdit: ["patch","write","batch"].includes(action.op) && action.finish !== false &&
      session.editedRevision === session.revision && !!session.proposal.trim(),
  };
  // A final edit can also establish the plan. Bind both in the same request,
  // before Android reads the criteria and assigns observations to them.
  call(info.nativeChange ? "build" : "execute", session.manual ? request : {...request, checkpoint:checkpoint()});
}

function submit(action) {
  if (action.checks || action.liveChecks || action.selectors) return verify(action);
  if (!session.tested || session.testedRevision !== session.revision)
    return verify(action);
  const proof = session.verification;
  if (proof?.requiresInstall || needsObservation(proof)) return reviewVerified();
  const text = String(action.summary || session.proposal || "").trim();
  if (!text) throw Error("Describe the change for review.");
  end(text + pendingNotice(), proposalMode(action.apply));
}

function pendingNotice() {
  if (session.verification?.requiresInstall)
    return localText(" Device behavior still needs verification after installation.", "安装后仍需验证实际运行效果。");
  const pending = session.verification?.pending || [];
  if (pending.includes("attachment.pick"))
    return localText(" Image selection and sending still need a device test.", "系统选图和发送仍需在设备上实测。");
  if (pending.includes("model.request"))
    return localText(" The external model request remains unverified.", "外部模型请求尚未实测。");
  if (pending.length) return localText(" External effects remain unverified.", "外部操作尚未实测。");
  return "";
}

function reviewVerified(requested = false) {
  const proof = session.verification;
  if (!proof?.passed || proof.revision !== session.revision || !session.tested)
    throw Error("Missing verification for the current revision.");
  const mode = proposalMode(requested);
  if (mode === "apply") return end(session.proposal.trim() ||
    localText("Checks passed. Applying the change.", "检查通过，正在应用修改。"), mode);
  const gaps = proof.gaps?.length || 0;
  const title = proof.requiresInstall
    ? localText("Build complete. Submitting for installation.", "构建已完成，正在提交安装。")
    : gaps
      ? localText("Preview ready. " + gaps + " outcomes still need verification.", "可以预览。仍有 " + gaps + " 项效果待验证。")
      : needsObservation(proof)
        ? localText("Preview ready. Some behavior remains unverified.", "可以预览。部分效果仍待实测。")
        : localText("Preview ready for review.", "已生成预览，请审核。");
  end(title + pendingNotice(), mode);
}

function tested(result) {
  const run = session.runningCheck;
  if (!run || run.revision !== session.revision) return;
  session.runningCheck = null;
  if (session.manual) {
    if (result.passed === true) return end(session.proposal, "review");
    return next(result, true);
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
  session.redirects = 0;
  session.tested = ok;
  session.failedSuite = !ok;
  if (ok) {
    session.accepted = run.signature;
    session.testedRevision = session.revision;
    session.failure = null;
  } else {
    session.rechecking = false;
    session.rejected = run.signature;
    session.work.repairs++;
    const rule = /\[([a-z][a-z-]{1,40})\]/.exec(evidence)?.[1];
    const site = repairLocation(evidence);
    workNote(localText("Check failed. Inspecting the affected code.", "检查未通过，正在定位相关实现。") +
      (rule ? " [" + rule + "]" : "") + (site ? " · " + site.path.split("/").pop() : ""));
  }
  const enrich = ok && !result.requiresInstall && needsObservation(session.verification);
  if (enrich && session.probeUntil != null) return reviewVerified();
  if (enrich) session.probeUntil = Math.min(session.limit, session.steps + 2);
  phase(!ok ? "repair" : enrich ? "observe" : "review", { test: result.stage, passed: ok, gaps });
  const verified = ok && verifiedRuntime(run, result, audit);
  session.verifiedRuntimeRevision = verified ? run.revision : null;
  if (verified && (run.submit || run.finalEdit && session.work.targets.every(path => run.paths.includes(path)))) {
    observeStep(session, session.verification);
    session.history.push(session.verification);
    return session.proposal.trim() ? submit({summary:session.proposal, apply:run.apply}) : reviewVerified(run.apply);
  }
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
    instruction: !ok
      ? "Find the failing layer using diagnostics and the actual draft. Repair and retest the entire requirement now. Keep failing assertions. Do not request another confirmation."
      : result.requiresInstall
        ? "The target has not run yet. Use finish to submit the requested installation. Leave probes for first launch. Do not claim success or recompile for pending installation."
        : enrich
          ? "The sandbox ran. Gaps are unknown outcomes. Add a meaningful fixture or observation to the existing checks and rerun once if feasible. Otherwise finish for preview with pending outcomes. Never substitute an unrelated assertion."
          : "Compare the evidence with the goal. Repair defects or finish. State outstanding device checks.",
    project: audit.project,
    changes: result.changes,
    preview: audit.preview,
    outline: audit.outline,
    hasConversation: audit.hasConversation,
  }, !ok);
}
