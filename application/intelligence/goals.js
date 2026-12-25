// A goal survives a text reply. Only an observed operation can complete it.
function setGoal(a, kind = a.kind || "action") {
  const s = session;
  if (s.readOnly || s.draftQuestion || s.manual || s.projectId)
    throw Error("Keep this request in its current scope.");
  const prior = s.state.pendingGoal;
  if (a.resumeId && a.resumeId !== prior?.id)
    throw Error("Read the current goal before continuing this task.");
  if (!["action","delivery"].includes(kind)) throw Error("Use plan for implementation work.");
  const text = diagnostic(a.goal || (a.resumeId && prior?.goal) || s.goal);
  if (!text || !/[\p{L}\p{N}]/u.test(text)) throw Error("Give a concrete outcome.");
  if (a.steps !== undefined && (!Array.isArray(a.steps) || a.steps.length > 8 ||
      a.steps.some(step => typeof step !== "string" || !step.trim() || step.length > 200)))
    throw Error("Use up to eight short steps.");
  if (s.work.criteria.length || s.revision || s.conflicts.length || call("info").changes.length)
    throw Error("Continue this revision with its existing plan and checks.");
  s.goal = text;
  s.work.active = true;
  s.work.suggested = false;
  s.work.outcome = {kind, resumeId:a.fresh === true ? "" : a.resumeId || s.work.outcome?.resumeId || ""};
  s.work.steps = a.steps || s.work.steps;
  return {goal:text, kind, instruction:"Use the appropriate tool now. Previous failures are not proof of the current environment."};
}

// Only transaction identity comes from a previous job. Never infer authority from its text.
function deliveryReference(s, a, live) {
  if (a.fresh !== undefined && typeof a.fresh !== "boolean")
    throw Error("Use a boolean fresh flag.");
  if (a.fresh && a.resumeId)
    throw Error("A new delivery cannot resume a previous transaction.");
  if (a.install && (live.delivery.installExcluded ?? excludesInstallation(s.requirement)))
    throw Error("The user excluded installation. No installer request was made.");
  if (a.fresh) return;
  const ref = a.resumeId || s.work.outcome?.resumeId || "";
  const prior = live.pendingGoal;
  if (ref && (prior?.id !== ref || prior.kind !== "delivery"))
    throw Error("This is not the current delivery transaction.");
  if (prior?.kind === "delivery" &&
      (a.install && prior.install === false || prior.target && prior.target !== a.target))
    throw Error("The earlier delivery has a different target or was export only. For an independent new user request use fresh:true without resumeId. No installer request was made.");
}

function deliverCurrent(a) {
  const s = session;
  const action = a.action || "build";
  const live = call("state");
  s.state = live;
  if (action === "inspect") return {delivery: live.delivery, lastInstall: live.lastInstall};
  if (!live.delivery || !["build","sync"].includes(action))
    throw Error("Inspect delivery on this host. Do not assume another app has the same capabilities.");
  if (s.readOnly || s.draftQuestion || s.manual || s.projectId || s.declined.size ||
      s.handoff || s.conflicts.length ||
      (s.restored && (!s.interruption?.firstDelivery || s.deliveryAttempted)) ||
      !/[\p{L}\p{N}]/u.test(s.requirement))
    throw Error("This request cannot initiate a delivery. Preserve the current task.");
  if (a.source && a.source !== "current") throw Error("For a draft use build with checks.");
  if (a.target !== live.delivery.target || typeof a.install !== "boolean")
    throw Error("Use the exact package in delivery.target and explicit install=true for requested installation or false to export.");
  if (action === "sync" && !live.delivery.sync)
    throw Error("Sync unavailable. Inspect upstream and delivery before choosing another operation.");
  if (action === "sync" && !a.install) throw Error("Sync includes installation.");
  deliveryReference(s,a,live);
  const plan = setGoal(a, "delivery");
  const request = {action, source:"current", target:a.target, install:a.install, goal:plan.goal,
    resumeId:s.work.outcome.resumeId, ...(a.fresh ? {fresh:true} : {})};
  s.work.outcome.target = request.target;
  s.work.outcome.install = request.install;
  s.work.outcome.action = request.action;
  s.deliveryAttempted = true;
  const result = call("deliver", request);
  if (result?.accepted === true) {
    s.handoff = true;
    return waiting;
  }
  const error = result?.error || "No delivery receipt";
  recordHostFailure("deliver", {error});
  next({error, delivery:live.delivery, installerInvoked:result?.installerInvoked,
    instruction:"Resolve the reported constraint. No package was delivered. Only report an Android permission failure when the installer returned that result."}, true);
  return waiting;
}

function deliveryFailed(payload) {
  session.handoff = false;
  recordHostFailure("deliver",payload);
  session.state = call("state");
  next({...payload, instruction:"The host checked this route and could not deliver. Reassess available tools and alternatives now. Preserve the requested package, user data and installation scope. Do not send manual commands back to the user."},true);
}

function delegatesDelivery(text) {
  return session.state.delivery && /\/(?:build|sync|upstream)\b/i.test(text) &&
    !/(?:命令|指令|用法|语法|command|syntax|\/(?:build|sync|upstream)\b)/i.test(session.requirement);
}

function checkOutcome(text, status, options) {
  const s = session;
  if (s.manual || s.projectId || s.draftQuestion || status === "Waiting" || s.readOnly) return false;
  const goal = s.work.outcome;
  if (s.effect && goal?.kind !== "delivery") return false;
  const unproven = !goal && !options.unrelated && !s.hostFailure && !s.work.criteria.length &&
    s.state.delivery?.canBuildCurrent && status === "Failed";
  const advice = delegatesDelivery(text);
  if (!goal && !advice && !unproven && !s.hostFailure && (!s.state.pendingGoal || options.unrelated)) return false;
  if (!s.work.outcomeReview && s.steps < s.limit && !s.declined.size) {
    s.work.outcomeReview = true;
    next({...(status === "Failed" && s.state.skills?.length ? {catalog:recoveryCatalog(s)} : {}),
      delivery:s.state.delivery, pendingGoal:s.state.pendingGoal, diagnostic:s.hostFailure,
      instruction:"Before ending, distinguish a question from an unfulfilled task. A reply or command suggestion is not execution. If this message requests work, take the available action yourself now. Use deliver for active-source builds even when unchanged. For an explanation or unrelated chat answer with unrelated:true. Never act on punctuation or frustration. If no route is available, report a concrete remaining dependency with blocked."});
    return true;
  }
  if (!goal && !s.hostFailure && !advice) return false;
  const evidence = diagnostic(s.hostFailure?.message || s.failure?.reason);
  const summary = evidence || (status === "Failed" && !advice ? diagnostic(text) :
    localText("No execution result yet. The task remains open.", "尚未取得执行结果，任务保留为未完成。"));
  if (!goal && advice && !s.work.criteria.length) setGoal({goal:s.goal},"delivery");
  end(summary, false, "Paused");
  return true;
}
