// A checkpoint is a continuation of a turn, not a serialized JS heap. Retain
// references that can be read again without reviving grants or storing payloads.
function turnCheckpoint(s) {
  const refs = [...new Set([...(s.interruption?.files || []), ...s.seen])];
  return {
    decisions: (s.priorDecisions || 0) + s.steps,
    targetKey:s.targetKey,
    originalGoal: s.goal === s.requirement,
    readOnly: s.readOnly,
    draftQuestion: !!s.draftQuestion,
    clarifying: s.clarifying,
    stale: s.stale,
    feedbackRevision: s.feedbackRevision,
    declined: [...s.declined],
    completed: [...s.completedTools],
    deliveryAttempted: s.deliveryAttempted,
    uncertain: [...new Set([...(s.interruption?.uncertain || []),...(s.uncertainSkills || [])])],
    skillReceipts: s.skillReceipts,
    files: refs.filter(p => s.files.includes(p) && p.length <= 240).slice(-8),
    unavailable: [...new Set([...(s.interruption?.unavailable || []),
      ...Object.keys(s.memory).map(k => k === "document" || k === "outline" ? k : "scratch")])],
    last: s.lastOp || s.interruption?.last,
    hostFailure: s.hostFailure || undefined,
  };
}

// Recheck external state after a refusal or restart. Never infer read safety from a suffix.
function isLiveAndroidQuery(action) {
  return action.op === "invoke" && action.name === "android.run" && [
    "apps.list", "playback.status", "files.list", "files.read", "media.receipts",
    "health.status", "calendar.status", "alarm.status", "bluetooth.status", "notifications.status",
  ].includes(action.args?.operation);
}

// An operation with no receipt might have reached Android. A fresh inspection
// may resolve its status. Re-submitting it on a model guess is unsafe.
function preventReplay(s, action) {
  if (!s.interruption) return;
  const op = action.op;
  if (op === "skill") return;
  if (!hostOperations.some(([name]) => name === op)) return;
  if (["provider","config","memory"].includes(op) && ["get","list","validate"].includes(action.action)) return;
  if (isLiveAndroidQuery(action) || (op === "invoke" && action.name === "model.info")) return;
  if (op === "document" && action.action === "open") return;
  if (s.interruption.completed.includes(op) || s.interruption.uncertain.includes(op))
    throw Error("An earlier attempt may already have taken effect. Inspect live state and receipts. Do not repeat it.");
}

function resumeInterrupted(start, saved = {}) {
  const s = session;
  const turn = saved.turn || {};
  const info = call("info");
  const project = s.state.project;
  if (start.manual || (turn.targetKey && turn.targetKey !== s.targetKey) || (saved.project && saved.project.id !== s.projectId) ||
      project && (!s.projectId || project.unavailable))
    return stopWithNotice(localText("Reopen the original workspace.", "请重新打开本轮原有的工作空间。"));
  const changed = project && saved.project && project.revision !== saved.project.revision;
  s.restored = true;
  if (turn.originalGoal) s.goal = s.requirement;
  s.priorDecisions = turn.decisions || saved.budget?.used || 0;
  s.priorResults = saved.results || [];
  s.declined = new Set(turn.declined || []);
  s.completedTools = new Set(turn.completed || []);
  s.skillReceipts = turn.skillReceipts;
  s.readOnly = !!(s.readOnly || turn.readOnly || turn.draftQuestion || start.draftQuestion);
  s.clarifying = turn.clarifying ?? s.clarifying;
  s.stale = turn.stale ?? s.stale;
  s.hostFailure = turn.hostFailure;
  s.revision = changed ? 0 : saved.revision || 0;
  s.failure = changed ? undefined : saved.failure;
  s.feedbackRevision = turn.feedbackRevision;
  s.acceptanceParent = saved.acceptanceParent;
  if (saved.work) {
    s.work.active = !!(saved.work.active && !saved.work.outcome);
  }
  if (s.readOnly) s.work.active = false;
  if (turn.draftQuestion || start.draftQuestion) {
    s.goal = s.requirement;
    s.draftQuestion = {selectedDraft:true, changed:info.changes.slice(0,12)};
  }
  if (project) {
    s.unfinished = "";
    s.lastSaved = changed ? [] : saved.project?.paths || [];
  } else if (!s.readOnly && !s.conflicts.length) {
    s.verification = saved.verification;
    restoreSuites(saved, start.previousChecks);
    const outcome = saved.work?.outcome;
    const pending = s.state.pendingGoal;
    if (outcome && !info.changes.length && !s.completedTools.size && pending &&
        (outcome.resumeId ? outcome.resumeId === pending.id : pending.goal === s.goal) &&
        outcome.kind === pending.kind) {
      s.work.active = true;
      s.work.outcome = {kind:outcome.kind, resumeId:pending.id};
    }
  }
  const op = start.interruptedOp;
  // inFlightOp records dispatch, not completion. Prefer a concrete receipt
  // for the same effect. A status read never prevents a later publication.
  const uncertain = [...new Set([...(turn.uncertain || []), ...(op ? [op] : [])])]
    .filter(name => !skillRead(s.state,name) &&
      !s.completedTools.has(name) && !s.declined.has(name) && !s.skillReceipts?.[name]?.userReported);
  const confirmed = [...s.completedTools].reverse().find(key => s.skillReceipts?.[key]?.ok);
  if (confirmed && !s.hostFailure && !uncertain.some(key => key.startsWith("skill.")))
    s.effect = {tool:confirmed};
  const outcome = saved.work?.outcome;
  s.deliveryAttempted = !!(turn.deliveryAttempted || outcome?.target || uncertain.some(name =>
    ["deliver","delivery","build"].includes(name)));
  s.interruption = {
    status: start.interruptedStatus,
    priorDecisions: s.priorDecisions,
    phase: saved.work?.phase,
    last: turn.last,
    completed: [...s.completedTools],
    skillReceipts: s.skillReceipts,
    uncertain,
    firstDelivery: start.deliveryUnattempted === true &&
      !s.deliveryAttempted && !start.hadMedia && !turn.unavailable?.includes("attachment") &&
      !s.completedTools.size && !s.hostFailure && uncertain.every(name => ["request","model"].includes(name)) &&
      (!outcome?.resumeId || outcome.resumeId === s.state.pendingGoal?.id),
    unavailable: [...new Set([...(turn.unavailable || []), ...(start.hadMedia ? ["attachment"] : [])])],
    files: turn.files || [],
  };
  // Only the host can identify an unfinished chain. Never reconstruct its input from chat.
  if (start.resumeChain === true && !changed && !s.readOnly && !turn.readOnly && !s.draftQuestion &&
      !s.conflicts.length && uncertain.includes(op) &&
      /^skill\.skill_creator\.run_routine\.[0-9a-f]{32}$/.test(op)) {
    const namespace="skill_creator", action="run_routine";
    s.pendingSkill = {namespace,action,key:op,inspection:false,restoring:true};
    try {
      const ack = call("skill",{namespace,action,effectId:op.split(".").pop(),resumeChain:true});
      if (ack?.accepted && ack.callId) {
        s.pendingSkill.callId=ack.callId;
        return waiting;
      }
    } catch {}
    s.pendingSkill=null;
  }
  return next({
    resumed: true, interrupted: true, changes: info.changes,
    projectChanged: !!changed, priorOutcome: saved.work?.outcome?.kind,
    previousResults: saved.results, previousFailure: saved.failure,
    previousStop: saved.stop, previousChecks: start.previousChecks,
    instruction: "Continue this same request from the actual workspace. Prior steps are summaries. Re-read files before editing, renew access to unavailable inputs, and verify again before proposing. Never repeat external effects or treat a pending operation as success.",
  });
}
