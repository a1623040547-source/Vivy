let session;
function iterate(start) {
  const saved = start.checkpoint;
  const last = start.messages[start.messages.length - 1];
  if (last?.role === "user" && last.text === start.requirement)
    start.messages = start.messages.slice(0,-1);
  const state = call("state");
  session = {
    state,
    projectId: state.project?.id,
    targetKey:targetKey(state),
    manual: !!start.manual,
    readOnly: start.readOnly === true,
    researchOnly: start.researchOnly === true,
    declined: new Set(),
    completedTools: new Set(),
    limit: state.decisionLimit,
    attempts: new Map(),
    failures: new Map(),
    requirement: start.requirement,
    ...dialogueContext(start),
    receipts: saved?.receipts || [],
    restored: !!saved,
    observations: new Map(),
    historyEnd: start.historyEnd || 0,
    memory: {},
    work: newWorkflow(start, saved),
    revision: 0,
    proposal: "",
    seen: new Set(),
    conflicts: (start.merge?.conflicts || state.workspace?.conflicts || []).map(c => c.path),
    files: state.project ? state.project.files || [] : environment.invoke({ op: "list" }).files,
    steps: start.steps,
    history: [],
    tested: false,
  };
  session.initialFiles = session.files;
  if (start.scheduledRoutine) {
    // The queue has already claimed this occurrence. Never infer a retry or
    // turn a missing/rejected executor into a free-form model request.
    if (start.interrupted || saved || start.manual || session.readOnly || state.project?.unavailable)
      return end(localText("Scheduled Routine interrupted. Verify before retrying.","计划例程中断。请核实后再重试。"),false,"Failed");
    const {name,digest}=start.scheduledRoutine;
    session.scheduledRoutine={name,digest};
    try {
      return skillAction({namespace:"skill_creator",action:"run_routine",owner:"current",name,digest});
    } catch {
      if (session) end(localText("Scheduled Routine could not be confirmed.","无法确认计划例程的执行结果。"),false,"Failed");
      return;
    }
  }
  if (start.interrupted) return resumeInterrupted(start, saved || {});
  if (state.project) {
    session.unfinished = "";
    if (start.manual || !session.projectId || state.project.unavailable)
      return stopWithNotice(localText("Reconnect this project in Workspace.", "请在工作空间中重新连接项目。"));
    if (saved?.project?.id === session.projectId && saved.project.revision === state.project.revision) {
      session.revision = saved.revision || 0;
      session.lastSaved = saved.project.paths || [];
      return next({ resumed: true, paths: session.lastSaved, instruction: "Re-read saved work before editing. Continue the original goal." });
    }
    return next({ project: session.projectId, instruction: "Use the selected project's current files." });
  }
  if (start.manual) {
    try {
      const action = JSON.parse(start.manual);
      if (!["patch", "write", "batch"].includes(action.op))
        throw Error("Use patch, write or batch.");
      decision({ ...action, summary: "Review your local change." });
    } catch (error) {
      if (session) end(error.message, false, "Failed");
    }
    return;
  }
  if (saved?.goal) return restoreTask(saved, start);
  next();
}
function resumeDraft(action) {
  // Loading a draft replaces the workspace. Ordinary follow-ups already have
  // their conversation, even if no editable files were ever staged.
  let saved;
  if (canResume(session, action) && !call("info").changes.length) {
    try { saved = call("resume"); } catch { /* Host may have invalidated a stale draft. */ }
  }
  session.unfinished = "";
  if (!saved?.goal) {
    return {
      resumed: false,
      continueInPlace: true,
      instruction: "Use the latest message in context. Do not retry resume or mention this tool. For a change inspect the current workspace and proceed with plan, read or execute. For a question answer directly.",
      changes: call("info").changes,
    };
  }
  // A read of the active project is not a read of the restored draft.
  session.files = session.initialFiles = files();
  session.seen.clear();
  session.memory = {};
  session.turns = null;
  session.scopedRead = false;
  session.restored = true;
  if (session.interruption) session.interruption.firstDelivery = false;
  session.priorResults = [];
  session.lastAction = null;
  session.observations.clear();
  session.receipts = saved.receipts || [];
  session.history = [];
  session.previous = null;
  session.attempts.clear();
  session.locationAccess = undefined;
  session.failures.clear();
  session.currentCheck = session.hostFailure = null;
  session.work = newWorkflow({ messages: [], requirement: session.requirement }, saved);
  restoreTask(saved);
  return waiting;
}

function restoreSuites(saved, previous) {
  const latest = saved.results?.slice().reverse().find(item => typeof item?.passed === "boolean");
  const failed = latest?.passed === false || previous?.passed === false ||
    saved.verification?.passed === false && saved.verification.revision === session.revision;
  session.failedSuite = !!failed;
  if (previous) session.lastSuite = {
    checks: previous.checks || [], liveChecks: previous.liveChecks || [], selectors: previous.selectors || [],
  };
  if (failed && previous?.checks && saved.verification?.revision === session.revision)
    session.failedSamples = (saved.verification.sampleIndices || [])
      .map(i => previous.checks[i]).filter(step => ["fixture", "probe"].includes(step?.op));
  return failed;
}

function restoreTask(saved, start = {}) {
  const previous = start.previousChecks;
  const info = call("info");
  const feedback = !!(start.feedback && start.continuation);
  if (feedback && session.readOnly) {
    session.readOnly = true;
    call("draftQuestion");
    const changed = info.changes.filter(path => !/\.(?:webp|png|jpg)$/i.test(path)).slice(0,6);
    let excerpts = [];
    if (changed.length) {
      try {
        excerpts = runBatch(changed.map(path=>({op:"diff",path}))).result.map(d=>({
          path:d.path, line:d.line, before:excerpt(d.removed,320), after:excerpt(d.added,420)
        }));
      } catch (_) { /* Keep paths readable even if an old draft lacks a working diff tool. */ }
    }
    session.draftQuestion = {
      selectedDraft:true, route:start.cardRoute, changed:info.changes.slice(0,12),
      summary:excerpt(start.cardSummary,240), pending:start.cardPending?.slice(0,8),
      criteria:saved.work?.criteria?.slice(0,8), excerpts
    };
    session.goal = session.requirement;
    session.work = newWorkflow({messages: [], requirement: session.requirement});
    session.work.active = false;
    session.unfinished = "";
    session.acceptance = "";
    phase("inspect");
    return next({
      priorGoal: saved.goal, previous: saved.verification,
      instruction: "Answer the latest question about this draft. Use the diff excerpts or call diff(path) to compare with the original. Give concrete preview steps and identify remaining checks. The draft is not live."
    });
  }
  session.acceptanceParent=saved.acceptanceParent;
  session.goal = feedback ? saved.goal + "\n" + session.requirement : saved.goal;
  session.replies = saved.replies || [];
  session.acceptance = saved.acceptance || "";
  session.revision = saved.revision || 0;
  session.failure = saved.failure;
  session.verification = saved.verification;
  const conflicts = call("state").workspace?.conflicts;
  if (conflicts) session.conflicts = conflicts.map(c => c.path);
  if (feedback || session.conflicts.length) {
    // Card feedback starts a fresh acceptance cycle on the selected tree.
    // Old results remain context. They cannot authorize the revised branch.
    const priorCriteria = session.work.criteria;
    session.work.active = true;
    session.verification = null;
    session.failure = null;
    session.stale = false;
    if (feedback) {
      session.feedbackRevision = session.revision;
      session.work.criteria = [];
      session.work.steps = [];
      session.acceptance = "";
    }
    phase("inspect");
    return next({
      resumed: true, feedback, priorCriteria, changes: info.changes,
      conflicts: session.conflicts,
      previousGoal: saved.goal,
      audit: inspectProject(),
    });
  }
  const failed = restoreSuites(saved, previous);
  const repair = failed || saved.failure?.revision === session.revision && previous?.passed !== true;
  if (info.changes.length || repair) session.work.active = true;
  if (repair) {
    session.work.repairs++;
    phase("repair");
  } else progress(localText("Resuming your change…", "正在继续修改…"));
  return next({
    resumed: true,
    repairRequired: !!repair,
    instruction: repair
      ? "Use the latest failure and the actual draft. Fix the failing layer now and rerun all required checks. Avoid replaying rejected actions."
      : "Read the current draft. Complete any missing implementation before testing. Re-run checks before proposing.",
    previousResults: saved.results,
    previousFailure: saved.failure,
    previousStop: saved.stop,
    changes: info.changes,
    audit: inspectProject(),
    previousChecks: previous,
  });
}
function answer(text, status = "Completed", options = {}) {
  if (typeof text !== "string" || !text.trim())
    throw Error("Supply an answer.");
  const s = session;
  const failed = s.verification?.passed === false || s.hostFailure?.tool === "deliver" || s.rejectedEdit;
  if (failed && status === "Completed") status = "Failed";
  if (options.proposal) session.suggestion = options.proposal;
  end(text, false, options.cancel ? "Cancelled" : status, !!options.unrelated);
}
function stopWithNotice(text) {
  session.notice = true;
  end(text, false, "Paused");
}
function end(text, proposal = false, status = "Completed", preserveDialogue = false) {
  if (session && !session.stop && (status === "Paused" || status === "Failed"))
    session.stop = { cause: "blocked", phase: session.work.phase, step: session.steps };
  call("end", {
    notice: !!session?.manual || !!session?.notice, summary: String(text), propose:!!proposal, ...(proposal === "apply" ? {apply:true} : {}), status, preserveDialogue,
    effect:!!session?.effect, cancelGoal:session?.cancelGoal,
    suggestion: session?.suggestion,
    checkpoint: session && !session.manual ? checkpoint() : undefined,
  });
  session = null;
}
function completed(action, result) {
  const changed = Array.isArray(result?.saved)
    ? result.saved.length
    : !!result?.saved;
  if (changed) {
    session.rejectedEdit = false;
    session.previewChanges = result.evidence?.changedPreviewSettings;
    session.editedRevision = session.revision = (session.revision || 0) + 1;
    session.tested = false;
    session.work.active = true;
    delete session.work.outcome;
    session.currentCheck = session.hostFailure = null;
    session.failure = session.verification = null;
    session.unfinished = "";
    session.proposal = "";
    phase("edit", { files: result.saved.slice(0, 3) });
  }
  if (action.checks || action.liveChecks || action.selectors || (changed && action.finish === true)) {
    session.history.push({
      saved: result?.saved || [],
      changes: call("info").changes,
    });
    return verify(action);
  }
  next(result);
}
function operationError(error) {
  if (["patch","write"].includes(session.lastOp)) session.rejectedEdit = true;
  session.pendingAction = null;
  session.runningCheck = null;

  next(
    {
      ok: false,
      error: diagnostic(error?.message || error || "Invalid action"),
      instruction: "Check arguments or choose a different operation.",
    },
    true,
  );
}
// Use the effective request, not JSON key order or timing knobs. The host
// already retries within its deadline. Only a matching permission transition
// can reopen the same sample in this turn, never an unrelated tool receipt.
function attemptIdentity(action) {
  if (action.op !== "invoke" || action.name !== "android.run") return session.lastAction;
  const op = action.args?.operation;
  const access = session.locationAccess;
  if (op === "location.status") return [op, access?.state || "unknown"];
  if (op !== "location.current") return session.lastAction;
  // The flag only changes the operation after a read found a missing grant.
  // With a grant (including a successful prompt), both forms are the same read.
  const prompt = access?.canPrompt === true && action.args.inputs?.requestPermission === true;
  return [op, prompt, access?.epoch || 0];
}

function observeLocation(action, receipt) {
  if (action.name !== "android.run" || receipt.ok === false) return;
  const op = action.args?.operation;
  if (!["location.current","location.request","location.status"].includes(op)) return;
  const state = receipt.permissionState;
  if (!state) return;
  const prior = session.locationAccess;
  const newGrant = op !== "location.current" && state === "granted" &&
    receipt.permissionGrantedNow !== false &&
    ["pending","first_request","retry_allowed","changed"].includes(prior?.state);
  const canPrompt = ["first_request","retry_allowed"].includes(state) &&
    (op === "location.current" ? action.args.inputs?.requestPermission !== true &&
      receipt.status === "permission_required" : op === "location.status" && prior?.canPrompt);
  session.locationAccess = {state, canPrompt, epoch:(prior?.epoch || 0) + Number(newGrant)};
}

function decision(action) {
  if (!session || session.handoff || session.pendingSkill) return;
  if (session.scopedRead) {
    // A linked source must be reopened through the host grant on later steps.
    session.scopedRead = false;
    session.turns = null;
    session.compacted = true;
    session.history.pop();
    session.previous = null;
  }
  try {
    if (!action || !action.op) {
      session.lastOp = "invalid";
      session.lastAction = '{"invalid":true}';
      throw Error("Return one JSON object with op.");
    }
    if (action.op === "chat") action.op = "answer";
    if (session.researchOnly && action.op !== "answer" && !(session.projectId
        ? action.op === "project" && ["list", "read", "search"].includes(action.action)
        : ["list", "read", "search"].includes(action.op)))
      throw Error("Research is limited to reading the assigned project and answering.");
    if (session.declined.has(action.op))
      throw Error("The user declined this operation. Do not retry it.");
    if (action.checkoutRevision) {
      const current = call("state").project;
      if (!session.projectId || session.readOnly || session.draftQuestion ||
          current?.id !== session.projectId || current.revision !== action.checkoutRevision)
        throw Error("The checkout changed. Inspect the current project again.");
      session.state.project = current;
      session.observedRevision = current.revision;
      session.seen.clear();
      session.offsets = session.failure = null;
      session.lastSaved = [];
      session.revision++;
      session.work.active = true;
      delete action.checkoutRevision;
    }
    if (action.workspaceEdits) {
      if (session.projectId || session.draftQuestion || session.readOnly)
        throw Error("This workspace is read only.");
      const saved = commit({edits:action.workspaceEdits, seen:[...session.seen], memory:session.memory});
      if (saved.saved.length) {
        session.editedRevision = session.revision = (session.revision || 0) + 1;
        session.verification = session.failure = session.hostFailure = null;
        session.work.active = true;
      }
      delete action.workspaceEdits;
    }
    preventReplay(session, action);
    describeAction(action);
    if ("commentary" in action) {
      action = {...action};
      delete action.commentary;
    }
    if (session.draftQuestion && ["patch","write","plan","apply","execute","resume","finish","build"].includes(action.op))
      throw Error("Read-only draft question. Explain the changes and preview steps with answer.");
    if (session.readOnly && ["build", "execute", "finish", "resume"].includes(action.op))
      throw Error("Inspection only. Use verify for an audit and answer with the findings.");
    // Login URLs, approval details and app arguments are not observations.
    session.lastAction = JSON.stringify(action.op === "skill" ?
      {op:action.op, namespace:action.namespace, action:action.action} : action);
    session.lastOp = String(action.op).slice(0, 60);
    // Skill commands use their validated effect ID, and reads can be repeated
    // after new evidence. The controller handles stalled observations.
    session.skillAttempt = null;
    if (action.op === "skill") session.skillAttempt = session.lastAction;
    else if (!isLiveAndroidQuery(action) && !["read","search","list","stat","diff","git_diff","git_grep"].includes(action.op)) {
      const signature = JSON.stringify([
        attemptIdentity(action),
        call("info").changes,
        session.state.provider.model,
        session.state.project?.revision,
        session.revision || 0,
      ]);
      const attempts = session.attempts.get(signature) || 0;
      session.attempts.set(signature, attempts + 1);
      if ((attempts >= 2 && !["answer", "blocked", "resume"].includes(action.op)) ||
          (attempts && hostOperations.some(([name]) => name === action.op)))
        throw Error("Already attempted in this state. Use previous evidence or another approach.");
    }
    if (!session.projectId && (["patch","write","batch","build"].includes(action.op) ||
        action.op === "skill" && action.action === "inject") &&
        Array.isArray(action.acceptance)) {
      plan({goal:action.goal, acceptance:action.acceptance,
        steps:action.steps || (session.work.steps.length ? session.work.steps :
          ["Implement the requested change","Check each outcome against the result"])}, true);
    } else if (action.op !== "plan" && action.acceptance && !session.acceptance)
      session.acceptance = String(action.acceptance).slice(0, 1200);
    if (session.projectId && !["skill","knowledge"].includes(action.op) && !(action.op === "invoke" && ["android.catalog","android.run"].includes(action.name))) return projectDecision(action);
    const result = environment.invoke(action, session.seen);
    if (action.op === "skill" && result !== waiting && action.action !== "inject") return next(result);
    if (result !== waiting) completed(action, result);
  } catch (error) {
    if (session) operationError(error);
  }
}
