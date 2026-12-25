// Runs in a headless worker. Only the host can deliver a task or a provider result.
function progress(text, phase) {
  call("progress", { text, phase });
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
