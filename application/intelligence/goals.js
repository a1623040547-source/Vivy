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
  if (a.install && live.delivery.installExcluded)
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
  const action = a.action ?? "build";
  const live = call("state");
  s.state = live;
  if (action === "inspect") return {delivery: live.delivery, lastInstall: live.lastInstall};
  if (!live.delivery || action !== "build")
    throw Error("Use inspect for status or build to package the current revision.");
  if (s.readOnly || s.draftQuestion || s.manual || s.projectId || s.declined.size ||
      s.handoff || s.conflicts.length ||
      (s.restored && (!s.interruption?.firstDelivery || s.deliveryAttempted)) ||
      !/[\p{L}\p{N}]/u.test(s.requirement))
    throw Error("This request cannot initiate a delivery. Preserve the current task.");
  const draft = a.source === "draft";
  if (draft) {
    if (!a.expected || typeof a.expected !== "object" || Array.isArray(a.expected) ||
        (a.install && !live.delivery.installSnapshot && !s.editedRevision) || !call("info").changes.length ||
        s.deliveryAttempted || a.resumeId || a.fresh)
      throw Error("Check the current draft revision and expected settings before delivery.");
  } else if (a.source && a.source !== "current") throw Error("Unknown delivery source.");
  if (a.target !== live.delivery.target || typeof a.install !== "boolean")
    throw Error("Use the exact package in delivery.target and explicit install=true for requested installation or false to export.");
  deliveryReference(s,a,live);
  if (draft) s.work.outcome = {kind:"delivery",resumeId:""};
  else setGoal(a, "delivery");
  const request = {action, source:draft ? "draft" : "current", target:a.target, install:a.install, goal:s.goal,
    resumeId:s.work.outcome.resumeId, ...(a.fresh ? {fresh:true} : {})};
  if (draft) request.expected = a.expected;
  s.work.outcome.target = request.target;
  s.work.outcome.install = request.install;
  s.work.outcome.action = request.action;
  s.deliveryAttempted = true;
  const result = call("deliver", request);
  if (result?.accepted === true) {
    s.handoff = true;
    return waiting;
  }
  if (draft) s.deliveryAttempted=false;
  const error = result?.error || "No delivery receipt";
  recordHostFailure("deliver", {error});
  if (draft && result?.validation) {
    next({error, validation:result.validation, installerInvoked:false}, true);
    return waiting;
  }
  next({error, delivery:live.delivery, installerInvoked:result?.installerInvoked,
    instruction:"Resolve the reported constraint. No package was delivered. Only report an Android permission failure when the installer returned that result."}, true);
  return waiting;
}

function deliveryFailed(payload) {
  session.handoff = false;
  if (payload.draftFailed && payload.installerInvoked === false) session.deliveryAttempted = false;
  recordHostFailure("deliver",payload);
  session.state = call("state");
  next({...payload, instruction:payload.compilerTimeout && payload.installerInvoked === false
    ? (payload.retrySameDraft
      ? "Compiler timed out before installation. Preserve this draft. Check competing work and resources; if conditions improve retry the same requested action once without editing."
      : "Compiler timed out again. Preserve the draft and report the resource constraint. Do not edit source to trigger another attempt.")
    : payload.draftFailed
    ? "Verification failed before delivery. Diagnose the actual cause. Repair a source defect before repeating delivery. Never make unrelated edits to trigger another build."
    : "The host checked this route and could not deliver. Reassess available tools and alternatives now. Preserve the requested package, user data and installation scope. Do not send manual commands back to the user."},true);
}
