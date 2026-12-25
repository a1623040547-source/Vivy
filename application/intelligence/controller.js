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

function budgetHint(s) {
  if (!s.state.idleWindow) return "Decisions left including this one: " + (s.limit - s.steps + 1);
  return s.limit - s.steps < 5 ? "No recent progress. Use prior evidence and change approach." :
    "Adaptive budget. Continue while making progress.";
}

function phaseBudget(s) {
  const remaining = Math.max(0, s.limit - s.steps + 1);
  const window = s.state.idleWindow || s.limit;
  const reserve = s.work.active && !s.tested
    ? Math.min(remaining, Math.max(2, Math.min(8, Math.ceil(window/4)))) : 0;
  const reads = Math.min(10, Math.ceil(window/3));
  return { remaining, reserve,
    exploration:Math.max(0, Math.min(remaining-reserve, reads-s.steps+1)) };
}

function turnGuidance(s) {
  const cues = [];
  if (s.inspectionSuggested) cues.push("Answer questions from existing evidence. Act when the message asks for work, including indirect requests.");
  if (s.repeatedReads) cues.push("This observation was already obtained on this revision. Reuse its receipt. Act now or name a specific unsatisfied criterion and gather only missing evidence.");
  return cues;
}

// Routing is computed from the current workspace and host evidence. A model
// plan gives direction but never marks a step complete or approves a change.
function route(s, changes) {
  const changed = changes.length;
  const allocation = phaseBudget(s);
  const left = allocation.remaining;
  if (s.conflicts?.length) return {
    next: "merge", paths: s.conflicts,
    action: "For each path read sides base, branch and current via read with side (null means deleted). The draft starts from current on conflicts. Reconcile both goals with a write or patch, then revalidate. Clarify only incompatible intent.",
  };
  if (s.readOnly) return {next:"inspectOnly", action:"Inspect without editing. Report findings with answer."};
  if (s.work.outcome && !changed) return {next:"act", goal:s.goal,
    action:"Use live capabilities to achieve the outcome. Check the result. Do not create dummy edits or ask the user to operate your tools."};
  if (!s.work.active && !changed) return { next: "respond" };
  if (s.tested && s.testedRevision === s.revision) {
    if (s.verification?.requiresInstall)
      return { next: "review", action: "Finish for installation review. Execution on the new APK is pending." };
    if (needsObservation(s.verification))
      return { next: "observe", action: "One chance to add meaningful checks. Otherwise finish for preview with these outcomes pending." };
    return { next: "review", action: "Compare the evidence and finish according to the requested outcome." };
  }
  if (!s.work.criteria.length)
    return { next: "plan", action: "Set observable criteria and map the affected modules. Keep the existing draft." };
  const repair = s.verification?.passed === false && s.verification.revision === s.revision;
  const next = repair ? "repair" : changed ? "verify" : "implement";
  const action = repair
    ? "Fix the failing contract. Preserve the original assertions and test the complete result."
    : changed
      ? "Use execute to run the draft with available checks. Build missing test inputs alongside the implementation."
      : "Trace entry point through state, effects and visible result. Edit connected modules in one batch.";
  const reserve = left <= 2
    ? "Combine final edits with checks now. Leave unobservable outcomes pending. The host can still run the draft on the final decision."
    : "Group related reads and writes. Reserve decisions for testing, repair and final review.";
  const targets = s.work.targets.map(path => ({
    path, status: changes.includes(path) ? "modified" : s.seen.has(path) ? "read"
      : s.files.includes(path) ? "unread" : "missing",
  }));
  return { next, action, reserve, targets, allocation,
    ...(allocation.exploration === 0 && !repair
      ? {priority: changed ? "Verify the edited revision now, including unsatisfied outcomes." :
        "Use collected evidence and grouped edits. Spend further reads only on missing dependencies."} : {}) };
}

// Keep only bounded diagnostics and file names. Never checkpoint source text,
// raw tool arguments, document data or the program's return value.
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
  const key = JSON.stringify([s.revision, stage, reason, s.skillAttempt]);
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
    packing: s.contextStats,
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
      active:s.work.active, suggested:s.work.suggested, phase:s.work.phase,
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

// Model decisions are finite. Use a single remaining local host operation on
// the last edit. Never resubmit a failure, replay a build or install.
function closeDraft() {
  const s = session;
  if (s.manual || s.readOnly || s.projectId || s.conflicts.length || s.declined.size ||
      s.runningCheck || s.feedbackRevision === s.revision || !s.work.criteria.length) return false;
  if (s.tested && s.testedRevision === s.revision) {
    reviewVerified();
    return true;
  }
  if (s.checkAttempt === s.revision || s.editedRevision !== s.revision ||
      (s.failedSuite && !s.lastSuite)) return false;
  const info = call("info");
  if (!info.changes.length || (info.nativeChange && !s.state.localApkCompiler)) return false;
  try {
    verify({op:"execute"});
    return true;
  } catch (error) {
    s.runningCheck = null;
    rememberFailure({stage:"test", error:error.message});
    return false;
  }
}

function pause(cause) {
  const s = session;
  if ((cause === "budget" || cause === "stalled" || cause === "repeated") && closeDraft()) return;
  const draft = call("info").changes.length > 0;
  const why = {
    budget: localText("Reached your step limit", "已达到你设置的步骤上限"),
    stalled: localText("Paused after repeated decisions without new evidence", "多次尝试未获得新证据，已暂停"),
    repeated: localText("The same operation made no progress", "重复操作没有进展"),
    failures: localText("Several actions failed", "多次执行失败"),
    dispatch: localText("The next model request failed to start", "下一次模型请求未能启动"),
  }[cause];
  const check = s.verification;
  const failure = s.failure?.revision === s.revision && s.failure;
  if (!draft && s.lastOp === "skill") {
    s.stop = {cause,phase:s.work.phase,step:s.steps};
    return end(why + (failure ? " · " + failure.reason : "") +
      localText(". Inspect saved receipts before continuing.", "。已保留操作记录，继续时将先核对结果。"),false,"Paused");
  }
  if (s.projectId) return end(why + (failure ? " · " + failure.reason : "") + projectReceipt(s), false, "Paused");
  const failedCheck = check?.revision === s.revision && !check.passed;
  const detail = failedCheck ? check.evidence : failure?.reason;
  const state = failedCheck
    ? localText("Verification failed", "验证未通过")
    : s.tested ? localText("Review incomplete", "复核未完成")
    : draft ? localText("This revision hasn’t passed verification", "当前修改尚未完成验证")
    : localText("No draft changes", "未生成修改");
  const saved = draft ? localText(" Draft saved, not applied.", "草稿已保存，未应用。") : "";
  s.stop = { cause, phase: s.work.phase, step: s.steps };
  const note = detail ? " · " + detail.slice(0, 240).replace(/[。.]+$/, "") : "";
  return end(why + " · " + state + note + localText(".", "。") + saved, false, draft || cause === "stalled" ? "Paused" : "Failed");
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
      const outcome = failed ? result?.passed === false ? "check_failed" : "operation_failed"
        : result?.review === "clarify" ? "question_review"
        : result?.review === "blocked" ? "blocker_review" : undefined;
      progress(localText("Preparing context…","正在整理上下文…"),"prepare",outcome);
    }
    if (s.steps || s.restored || s.clarifying) s.state = call("state");
    if (s.targetKey !== targetKey(s.state))
      return end(localText("Reopen the original workspace.", "请重新打开本轮原有的工作空间。"),false,"Paused");
    if (s.projectId && (s.state.project?.id !== s.projectId || s.state.project.unavailable))
      throw Error("Project disconnected.");
  } catch (error) {
    if (!s.projectId) throw error;
    return end(localText("Reopen the project in Workspace.", "请在工作空间中重新打开项目。"), false, "Paused");
  }
  s.profile = modelProfile(s.state.provider);
  const count = failed ? rememberFailure(result) : 0;
  // Distinct resource probes can legitimately return the same diagnostic.
  // Track each request separately while retaining the inactivity window.
  s.errors = failed ? (s.skillAttempt ? count : s.errors + 1) : 0;
  if (result !== undefined) {
    observeStep(s,result);
    const row = JSON.stringify(s.skillAttempt ? [s.skillAttempt,result] : result);
    const reading = !failed && ["read","search","list","inspect","capabilities","verify"].includes(s.lastOp);
    if (!reading) {
      s.repeatedReads = 0;
      s.recentReads = [];
    } else {
      const reads = s.recentReads ||= [];
      s.repeatedReads = reads.includes(row) ? (s.repeatedReads || 0)+1 : 0;
      reads.push(row);
      if (reads.length>5) reads.shift();
    }
    const advanced = creditProgress(s, result, failed, row);
    s.repeats = s.previous === row && !failed && !advanced ? (s.repeats || 0) + 1 : 0;
    s.previous = row;
    if (s.repeats)
      result = { repeat: true, instruction: "Use the previous result. Change strategy, implement or test now." };
    else if (count >= 2)
      result = { ...result, repeat: true, instruction: "Same failure on the same revision. Fix its cause or choose another approach. Do not retry unchanged." };
    s.history.push(result);
    while (s.history.length > 1 && (s.history.length > 12 || JSON.stringify(s.history).length > 96000))
      s.history.shift();
  }
  // Android executor yields one observation to the outstanding core call.
  // Never launch a second local strategy or infer completion from tool prose.
  if (s.nativeCore) {
    if (s.tested && (s.steps >= s.limit || s.rechecking || s.steps >= s.probeUntil)) return reviewVerified();
    if (s.errors >= 4 || count >= 3 || s.repeats >= 2 || s.steps >= s.limit)
      return pause(s.steps >= s.limit ? "budget" : "repeated");
    return dispatchStep(s, ++s.steps, 0);
  }
  // Record this step before any stop. A successful final check can be sent
  // directly to the protected review dialog without another model request.
  if (s.tested && (s.steps >= s.limit || s.rechecking || s.steps >= s.probeUntil))
    return reviewVerified();
  // Spend a local sandbox run before consuming the remaining repair allowance.
  // Only after an explicit edit. Never trigger a native build or external tool here.
  if (s.limit >= 12 && s.limit - s.steps === 3 && !failed && !s.manual && !s.projectId &&
      !s.readOnly && !s.declined.size && s.work.criteria.length && !s.conflicts.length &&
      s.editedRevision === s.revision && s.checkAttempt !== s.revision && !s.tested &&
      !s.runningCheck && !s.failedSuite && result?.saved?.length) {
    const info = call("info");
    if (!info.nativeChange && info.changes.length) return verify({op:"execute"});
  }
  if (s.errors >= 4) return pause("failures");
  if (count >= 3 || s.repeats >= 2) return pause("repeated");
  if (s.steps >= s.limit) return pause(s.state.idleWindow ? "stalled" : "budget");
  dispatchStep(s, ++s.steps, 0);
}

function dispatchStep(active, step, retry) {
  if (session !== active || session.steps !== step) return;
  try {
    const prompt = modelPrompt(active);
    call("request", {
      step,
      checkpoint: checkpoint(),
      prompt,
    });
  } catch (error) {
    if (retry < 2)
      return setTimeout(() => dispatchStep(active, step, retry + 1), 160 * (retry + 1));
    rememberFailure({ stage: "request", error: error.message });
    pause("dispatch");
  }
}
