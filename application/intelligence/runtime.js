// Runs in a headless worker. Only the host can deliver a task or a provider result.
function progress(text, phase, outcome) {
  call("progress", { text, phase, outcome });
}
function receive(event, payload) {
  try {
    if (event === "start") return iterate(payload);
    if (!session) return;
    if (event === "contextOverflow") return recoverContext(session, payload);
    if (event === "deliveryFailure") return deliveryFailed(payload);
    if (event === "decision") return decision(payload);
    if (event === "skill") return skillResult(payload);
    if (event === "operationError") {
      if (session.pendingSkill) return skillResult({...session.pendingSkill,ok:false,error:payload});
      if (session.lastOp === "document") recordHostFailure("document", {error: payload});
      return operationError(payload);
    }
    if (event !== "document" && hostOperations.some(([name]) => name === event)) {
      if (payload.ok === false) recordHostFailure(event, payload);
      if (payload.ok !== false && (payload.changed || ["image","screenshot"].includes(event) ||
          event === "invoke" && JSON.parse(session.lastAction).name === "model.request"))
        session.completedTools.add(event);
      if (payload.ok !== false && payload.changed === true) {
        session.effect = {tool:event};
        session.revision++;
        session.tested = false;
      }
      return next({ tool: event, ...payload }, payload.ok === false);
    }
    if (event === "opened") {
      session.memory.document = payload;
      return next({
        opened: true,
        key: "document",
        characters: payload.length,
      });
    }
    if (event === "saved") {
      session.completedTools.add("document");
      session.effect = {tool:"document"};
      return next({ exported: true });
    }
    if (event === "local") {
      const action = session.pendingAction;
      session.pendingAction = null;
      if (!action) return;
      try {
        if (action.op === "agent_test") return agentTested(payload);
        return completed(action, commit(JSON.parse(payload)));
      } catch (error) {
        return operationError(error);
      }
    }
    if (event === "audited") return audited(payload);
    if (event === "tested") return tested(payload);
  } catch (error) {
    if (session && event !== "start") return operationError(error);
    end(
      "I couldn't start the task. Your previous version is still active.",
      false,
      "Failed",
    );
  }
}
function selfTest() {
  return (
    typeof iterate === "function" &&
    typeof decision === "function" &&
    typeof route === "function" &&
    typeof projectPrompt === "function" &&
    typeof projectDecision === "function" &&
    typeof checkpoint === "function" &&
    typeof reviewVerified === "function" &&
    hasAssertions([{ op: "placed" }], []) &&
    hasAssertions([{ op: "tool", selector: "discover" }], []) &&
    !hasAssertions([{ op: "click" }], []) &&
    environment.verify() &&
    resolvePolicy().trace.length > 0 &&
    qualityCatalog().includes("agent_test") &&
    localCatalog().some((t) => t.name === "filesystem.patch") &&
    typeof modelPrompt === "function" &&
    modelProfile().format === "text" &&
    typeof decisionPrompt === "function" &&
    hostOperations.every(([name]) => environment.example(name).op === name) &&
    editable("application/presentation/screen.json") &&
    !editable("../outside")
  );
}

// Public, non-blocking timeline. Never forward these messages as tool input,
// decisions or evidence. No separate model request is needed.
function workNote(text) {
  if (!text || text === session.lastNote || session.manual) return;
  session.lastNote = text;
  try { progress(text, "note"); } catch { /* Diagnostics cannot fail a tool. */ }
}

function describeAction(a) {
  const op = a.op === "project" ? a.action : a.op;
  if (["answer","finish","clarify","blocked","chat"].includes(op)) return;
  if (typeof a.commentary === "string" && a.commentary.trim())
    return workNote(excerpt(diagnostic(a.commentary),180));
  const file = typeof a.path === "string" && session.files.includes(a.path)
    ? a.path.split("/").pop() : "";
  if (op === "skill" && session.state.skills?.some(app => app.id === a.namespace &&
      (app.actions.includes(a.action) || ["describe","resource"].includes(a.action))))
    workNote(localText("Using ", "正在调用 ") + a.namespace + " · " + a.action);
  else if (op === "read" && file)
    workNote(localText("Reading ", "正在读取 ") + file);
  else if (op === "read" && Array.isArray(a.paths))
    workNote(localText("Reading " + a.paths.length + " files", "正在批量读取 " + a.paths.length + " 个文件"));
  else if (op === "batch" && Array.isArray(a.actions))
    workNote(localText("Processing " + a.actions.length + " local operations", "正在处理 " + a.actions.length + " 项本地操作"));
  else if (op === "build" || op === "deliver" && a.action !== "inspect")
    workNote(localText("Checking the build and delivery requirements.", "正在核对构建和交付条件。"));
  else if (op === "plan" && Array.isArray(a.steps))
    workNote(localText("Checking the plan against the current app.", "正在对照当前应用检查实施计划。"));
  else if (op === "edit" || op === "patch" || op === "write")
    workNote(localText("Preparing local changes", "正在准备本地修改") + (file ? " · " + file : ""));
}
