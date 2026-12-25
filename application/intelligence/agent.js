let session;
function iterate(start) {
  const saved = start.checkpoint;
  start.followUp = resolveFollowUp(start);
  const last = start.messages[start.messages.length - 1];
  if (last?.role === "user" && last.text === start.requirement)
    start.messages = start.messages.slice(0,-1);
  const state = call("state");
  session = {
    state,
    projectId: state.project?.id,
    targetKey:targetKey(state),
    manual: !!start.manual,
    nativeCore: !!start.nativeCore,
    readOnly: !start.manual && inspectionOnly(start.requirement, true),
    inspectionSuggested: !start.manual && inspectionOnly(start.requirement),
    redirects: 0,
    declined: new Set(),
    completedTools: new Set(),
    limit: state.decisionLimit,
    attempts: new Map(),
    failures: new Map(),
    requirement: start.requirement,
    ...dialogueContext(start),
    ...(start.followUp ? {goal:start.followUp.goal} : {}),
    receipts: saved?.receipts || [],
    restored: !!saved,
    observations: new Map(),
    historyEnd: start.historyEnd || 0,
    context: recentConversation(start.messages, state.config["context.recentMessages"]),
    profile: modelProfile(start.profile),

    memory: {},
    work: newWorkflow(start, saved),
    revision: 0,
    proposal: "",
    seen: new Set(),
    conflicts: (start.merge?.conflicts || state.workspace?.conflicts || []).map(c => c.path),
    files: state.project ? state.project.files || [] : environment.invoke({ op: "list" }).files,
    steps: start.steps,
    errors: 0,
    history: [],
    tested: false,
  };
  session.initialFiles = session.files;
  session.anchors = conversationBrief(start, session);
  if (start.interrupted) return resumeInterrupted(start, saved || {});
  if (state.project) {
    session.unfinished = "";
    if (start.manual || !session.projectId || state.project.unavailable)
      return end(localText("Reconnect this project in Workspace.", "请在工作空间中重新连接项目。"), false, "Paused");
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
  if (session.nativeCore) return next();
  const trial=state.lastTrial;
  const request=session.requirement.trim();
  const continuation=/(?:继续|接着|完成|补齐|补充|修复|重新|处理|完善|补测|补验|重测|复测|重试|continue|resolve|recheck|finish|repair)/i.test(request);
  const aboutTrial=/(?:验收|目标|验证|实测|未通过|待测|缺失|待办|补测|补验|复测|重测|测试|证据|第\s*[0-9零一二三四五六七八九十、和及\s]+项|acceptance|unverified|verification|verify|recheck|criteri(?:on|a)|pending|probe|evidence|\b(?:item|check|goal)\s*#?\s*\d+)/i.test(request);
  if (trial?.id && !session.clarifying && !session.unfinished &&
      (aboutTrial || (trial.stage==="awaitingEvidence" && /^(?:继续|接着做|continue)[。.!！ ]*$/i.test(request)))) {
    const brief=call("acceptance",{id:trial.id});
    const inspect=inspectionOnly(request) || /为什么|哪些|什么|如何|怎么|为啥|what|why|how|which/i.test(request) && !editRequest(start);
    if (continuation && !inspect && trial.stage==="awaitingEvidence") {
      session.acceptanceParent=brief.id;
      session.recheckRequested=true;
      session.work.active=false;
      session.goal=session.requirement;
      return next({brief, instruction:"Continue the installed task. Test its actual gaps using verify run:true reviewPending:true. Build missing fixtures if explicitly authorized to develop. Do not replay external effects. Report exact remaining evidence."});
    }
    if (inspect && !editRequest(start)) {
      session.work.active=false;
      session.inspectionSuggested=true;
      return next({brief, instruction:"Answer the question from these records. Explain pending criteria by number and text. Do not edit or re-run unless requested."});
    }
  }
  if (session.clarifying) {
    const changed = call("info").changes;
    const inspect = session.work.active || changed.length || session.stale;
    if (inspect) phase("inspect");
    return next({
      clarification: true,
      changes: changed,
      instruction: "Interpret the latest reply against the open question and original goal. Continue here without resume. If this is a side question or cancellation, answer it without editing.",
      ...(inspect ? inspectProject() : {}),
    });
  }
  if (session.work.active && !session.unfinished) {
    phase("inspect");
    return next({ ...inspectProject(), instruction: "Decide from the request. This route is a suggestion. Use direct actions for non-edit tasks. For small edits, batch the change and its acceptance checks. Plan connected work." });
  }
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
  session.failures.clear();
  session.errors = 0;
  session.currentCheck = session.hostFailure = null;
  session.redirects = 0;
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
  if (feedback && (session.readOnly || inspectionOnly(session.requirement))) {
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
      instruction: "Inspect the selected revision. Plan the latest request together with still-applicable prior criteria. Resolve all conflicts, make the requested edits and verify the exact result before submitting.",
      audit: inspectProject(),
    });
  }
  const failed = restoreSuites(saved, previous);
  const repair = failed || saved.failure?.revision === session.revision && previous?.passed !== true;
  if (info.changes.length || repair) session.work.active = true;
  // Auto-recheck only a matching, previously successful local test suite. The
  // saved result is never a pass on the newly mounted workspace. No external
  // operation, build, approval or installation can be replayed this way.
  if (start.continuation === true && start.applyRequested === true &&
      previous?.passed === true && !failed && !previous.requiresInstall &&
      previous.stage === "runtimePreview" && info.changes.length && !info.nativeChange &&
      (!saved.verification || saved.verification.revision === session.revision) &&
      session.work.criteria.length && Array.isArray(previous.checks)) {
    session.rechecking = true;
    try {
      return verify({ ...previous, op: "execute", finish:true, apply:true });
    } catch (error) {
      session.rechecking = false;
      return operationError(error);
    }
  }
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
  if (session.hostFailure?.denied && session.hostFailure.tool?.startsWith("skill.") &&
      !call("info").changes.length) return end(text,false,"Cancelled");
  if (delegatesDelivery(text) && !session.manual && !session.projectId && !session.draftQuestion) {
    if (session.readOnly) {
      if (session.adviceReviewed) return end(localText("No new operation ran.", "本轮没有执行新操作。"),false,"Completed");
      session.adviceReviewed = true;
      return next({instruction:"Answer the current question from the available evidence. No changes or commands. Do not delegate an operation."});
    }
    if (status === "Waiting") status = "Completed";
    options = {...options,unrelated:false};
  }
  if (options.cancel === true && !session.revision && !call("info").changes.length) {
    session.cancelGoal = session.state.pendingGoal?.id;
    return end(text, false, "Cancelled");
  }
  if (session.clarifying && session.revision === 0 && status === "Completed") {
    if (options.cancel === true) return end(text, false, "Cancelled");
    if (options.unrelated === true) return end(text, false, "Paused", true);
  }
  const info = call("info");
  if (session.recheckRequested && !session.work.audit && !info.changes.length &&
      status==="Completed") {
    if (session.redirects++) return end(localText("The recheck is still pending.", "复测尚未执行。"), false, "Paused");
    return next({instruction:"No checks ran yet. Verify the missing outcomes now or explain a concrete absent input, device action or tool. Do not claim success."});
  }
  if (status === "Waiting") return end(text, false, status);
  if (!info.changes.length && checkOutcome(text,status,options)) return;
  if (options.unrelated === true && session.work.suggested && !session.work.outcome && !info.changes.length)
    return end(text, false, status);
  if (session.effect && session.work.outcome?.kind !== "delivery" && !session.work.criteria.length && !info.changes.length)
    return end(text,false,status);
  if (session.draftQuestion) return end(text, false, status);
  if (session.readOnly && info.changes.length)
    return end(text, false, "Paused", session.clarifying);
  if (!session.readOnly && !session.manual &&
      (info.changes.length || session.work.active))
    return continueWork(text, info, options);
  if (status === "Failed") rememberFailure({ stage: "blocked", reason: text });
  if (status === "Completed") session.suggestion = options.proposal;
  end(text, false, status);
}
function end(text, proposal = false, status = "Completed", preserveDialogue = false) {
  if (session && !session.stop && (status === "Paused" || status === "Failed"))
    session.stop = { cause: "blocked", phase: session.work.phase, step: session.steps };
  call("end", {
    summary: String(text), propose:!!proposal, ...(proposal === "apply" ? {apply:true} : {}), status, preserveDialogue,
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
    session.editedRevision = session.revision = (session.revision || 0) + 1;
    session.tested = false;
    session.work.active = true;
    delete session.work.outcome;
    session.work.suggested = false;
    session.redirects = 0;
    session.currentCheck = session.hostFailure = null;
    session.failure = session.verification = null;
    session.unfinished = "";
    session.proposal = "";
    phase("edit", { files: result.saved.slice(0, 3) });
  }
  if (action.checks || action.liveChecks || action.selectors || (changed && (action.summary || action.finish))) {
    session.history.push({
      saved: result?.saved || [],
      changes: call("info").changes,
    });
    return verify(action);
  }
  next(result);
}
function operationError(error) {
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
    if (session.nativeCore && action.op === "answer" && action.cancel !== true) {
      // A final message from Codex is terminal. It cannot approve a draft,
      // discharge a pending delivery or create an execution goal.
      const info=call("info");
      if (info.changes.length && !session.draftQuestion) {
        if (session.tested && session.testedRevision === session.revision) return reviewVerified();
        return end(action.text,false,"Paused");
      }
      const open = session.work.outcome?.kind === "delivery" || session.hostFailure ||
        session.work.criteria.length && !session.effect && !session.projectId;
      return end(action.text,false,open ? "Paused" : "Completed",!!session.clarifying);
    }
    if (session.declined.has(action.op))
      throw Error("The user declined this operation. Do not retry it.");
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
    else {
      const signature = JSON.stringify([
        session.lastAction,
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
    if (!session.nativeCore && reviewStop(session.projectId && action.op === "project"
        ? {...action,op:action.action} : action)) return;
    if (!session.projectId && (["patch","write","batch"].includes(action.op) ||
        action.op === "skill" && action.action === "inject") &&
        Array.isArray(action.acceptance)) {
      plan({goal:action.goal, acceptance:action.acceptance,
        steps:action.steps || (session.work.steps.length ? session.work.steps :
          ["Implement the requested change","Check each outcome against the result"])}, true);
    } else if (action.op !== "plan" && action.acceptance && !session.acceptance)
      session.acceptance = String(action.acceptance).slice(0, 1200);
    if (session.projectId && !["skill","knowledge"].includes(action.op)) return projectDecision(action);
    const result = environment.invoke(action, session.seen);
    if (action.op === "skill" && result !== waiting && action.action !== "inject") return next(result);
    if (result !== waiting) completed(action, result);
  } catch (error) {
    if (session) operationError(error);
  }
}
