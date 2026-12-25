function newWorkflow(start, saved) {
  const prior = saved?.work;
  const active = prior?.active && !prior.outcome;
  return {
    active: !!active,
    phase: active ? "inspect" : "respond",
    steps: prior?.steps || [],
    criteria: prior?.criteria || [],
    targets: prior?.targets || [],
    repairs: prior?.repairs || 0,
    recent: prior?.recent?.slice(-4) || [],
    // Restart always invalidates any old approval and observations.
    inspected: false,
  };
}

function phase(name, detail = {}) {
  const work = session.work;
  work.phase = name;
  work.recent.push({ step: session.steps, revision: session.revision, phase: name, ...detail });
  work.recent = work.recent.slice(-6);
  const copy = {
    inspect: ["Checking the current app…", "正在检查当前应用…"],
    edit: ["Updating the draft…", "正在修改草稿…"],
    test: ["Running project checks…", "正在检查项目和界面…"],
    observe: ["Checking which outcomes can be measured…", "正在补充可执行的验证…"],
    repair: ["Checking what failed…", "正在定位问题并修正…"],
    review: ["Comparing results with the request…", "正在复核验收结果…"],
  }[name];
  if (copy) progress(localText(...copy), name);
}

function localText(en, zh) {
  const preferred = session.state.config["agent.language"] || "auto";
  return (preferred === "auto" ? /[\u3400-\u9fff]/.test(session.goal) : /^zh/i.test(preferred)) ? zh : en;
}

function inspectProject() {
  const result = call("verify");
  session.work.inspected = true;
  return result;
}

function verifyProject(action) {
  if (action.run !== true) return inspectProject();
  if (call("info").changes.length)
    throw Error("Use execute to test staged changes. A project audit runs against the active version.");
  phase("test");
  call("audit", {
    reviewPending: action.reviewPending === true,
    checks: action.checks || [],
    liveChecks: action.liveChecks || [],
  });
  return waiting;
}

// Auditing the running project can never approve or activate a draft.
function audited(result) {
  const audit = inspectProject();
  const passed = result.passed === true && audit.project?.passed === true;
  session.work.audit = { passed, step: session.steps, stage: result.stage };
  const repair = session.work.active && !passed;
  phase(repair ? "repair" : "review", { audit: passed });
  return next({
    audited: true,
    trialResolved:result.trialResolved,
    trialProgress:result.trialProgress,
    passed,
    repairRequired: repair,
    evidence: result.evidence,
    stage: result.stage,
    coverage: result.coverage,
    targetTested: result.targetTested,
    instruction: result.trialProgress && !result.trialResolved
      ? "Partial evidence was retained. Inspect remaining gaps. Add different missing observations when available. If external user action is required explain exactly what to do."
      : session.work.active
      ? "Use the audit as a baseline. Address the requested change, test the draft and review it before submitting."
      : "Report the actual checks, failures and limits with answer. Do not edit for an inspection-only request.",
    ...audit,
  }, !passed);
}

// The working directory is a path boundary inside a source tree. Reads can
// inspect dependencies anywhere in that tree.
function inTarget(path,state = session.state) {
  const root = state.target?.root;
  if (!root) return true;
  return typeof path === "string" && path.startsWith(root.endsWith("/") ? root : root + "/") &&
    !path.includes("\\") && path.split("/").every(part => part && part !== "." && part !== "..");
}

function targetKey(state) {
  const t = state.target;
  return t && JSON.stringify([t.id,t.path,t.root]);
}

function plan(action, inline = false) {
  if (session.readOnly || session.draftQuestion || session.projectId)
    throw Error("This scope does not allow a Vivy development plan.");
  function list(value, minimum) {
    const lines = typeof value === "string" ? [value] : value;
    if (!Array.isArray(lines) || lines.length < minimum || lines.length > 8 ||
        lines.some(s => typeof s !== "string" || !s.trim()))
      throw Error("Supply 2–8 concrete steps and 1–8 observable acceptance criteria.");
    return lines.map(s => diagnostic(s).slice(0, 180));
  }
  const steps = list(action.steps, 2);
  const criteria = list(action.acceptance, 1);
  const targets = action.targets || session.work.targets;
  if (!Array.isArray(targets) || targets.length > 8 || !targets.every(path => editable(path) && inTarget(path)))
    throw Error("Use up to eight editable paths under the working directory. Read or search other dependencies as needed.");
  const work = session.work;
  // A repair can refine the plan but cannot drop a previous requirement.
  const merged = Array.from(new Set([...work.criteria, ...criteria]));
  if (merged.length > 8) throw Error("Keep the original criteria and refine the steps.");
  if (!work.criteria.length && !session.revision && session.goal === session.requirement &&
      typeof action.goal === "string" && action.goal.trim()) {
    session.goal = diagnostic(action.goal);
  }
  if (merged.length !== work.criteria.length) session.tested = false;
  work.steps = steps;
  work.targets = Array.from(new Set(targets));
  work.criteria = merged;
  work.active = true;
  delete work.outcome;
  if (inline) return;
  phase("inspect");
  return {
    instruction: "Check the existing behavior and interfaces. Batch reads of related modules, then implement all criteria and test together.",
    criteria: work.criteria,
    capabilityCheck: work.targets.length ? capabilities(work.targets) : undefined,
    ...inspectProject(),
  };
}
