// The loop and the model discover these operations from the same registry.
// Privileged operations cross the bridge. The host enforces the active access mode and scope.
const waiting = Symbol("waiting");
const hostOperations = [
  ["skill", {action:"list"}, "Discover active apps with list, describe a namespace or specific action by name. Read resources by name, compose declared actions, run(name,args) for app tools, or validate and inject in a draft."],
  ["invoke", { name: "model.info", args: {} }, "Run a shared operation listed in state.operations. Use model.request for an independent text or image request, only when requested by the user."],
  [
    "provider",
    { action: "list" },
    "list (refresh?,filter?), validate or set (model), rollback. set and rollback verify before saving.",
  ],
  [
    "config",
    { action: "list" },
    "list, get(path), validate or set(path,value), rollback(path). provider.model, agent.stepLimit 0 adaptive or 6-60 fixed, agent.language auto or language tag, context.recentMessages 1-30, cache.historyChars 0 or 16000-144000.",
  ],
  [
    "memory",
    { action: "list" },
    "list, put(key,value) or forget(key) for an explicitly requested, non-sensitive preference.",
  ],
  [
    "knowledge",
    { action: "search", query: "public terms" },
    "search or read(url) public HTTPS. Cite observed source URLs for external facts.",
  ],
  ["screenshot", {}, "Capture the live Vivy chat or the verified candidate using scope preview when available. Optional selector for a crop. See state.uiTools."],
  ["image", {}, "Open the Android picker for one JPEG or PNG. Transmit once."],
  [
    "document",
    { action: "open" },
    "Open a user-chosen UTF-8 text file, or save with action save, name and text or key.",
  ],
];
for (const [op, args, help] of hostOperations) {
  environment.register(op, args, help, (a) => {
    if (op === "skill") return skillAction(a);
    if (op === "knowledge") {
      if (!["read","search"].includes(a.action)) throw Error("Use public search or read.");
      a = a.action === "read" ? {action:"read",url:a.url} : {action:"search",query:a.query};
    }
    if (op === "document" && a.action === "save" && a.key) {
      if (typeof session.memory[a.key] !== "string")
        throw Error("Choose a text key.");
      a = { ...a, text: session.memory[a.key] };
    }
    session.unfinished = "";
    call(op, a);
    return waiting;
  });
}
for (const [op, args, help, run] of [
  ["goal", {goal:"Requested outcome",kind:"action"},
    "Record non-edit work. Optional steps and resumeId from pendingGoal. This never executes an effect.", a => setGoal(a)],
  ["deliver", {action:"build",source:"current",target:"exact package",install:true,goal:"Requested outcome"},
    "Inspect delivery status or build the running revision for an in-place update. install:false exports the APK only.", deliverCurrent],
  ["plan", { steps: ["Inspect", "Implement and verify"], acceptance: ["Expected behavior"] },
    "Start or refine a development task and inspect the project. Include implementation steps, observable criteria and optional editable target paths.", plan],
  ["verify", {run: true}, "Omit run for outlines. Run checks and liveChecks on the active version. Add reviewPending:true only to reassess this chat's pending trial.", verifyProject],
  [
    "outline",
    {},
    "List visible native control IDs",
    () => ({ outline: (session.memory.outline = call("outline")) }),
  ],
  [
    "ui_inspect", { scope: "live" },
    "Find visible controls and their bounds by selector or query. Optional scope live or preview. See state.uiTools.",
    (a) => {
      const result = call("ui_inspect", a);
      next({ tool: "ui_inspect", ...result }, !result.ok);
      return waiting;
    },
  ],
  ["capabilities", {paths:["android/app/ChatScreen.kt"]},
    "Probe the installed host, build route and permissions on up to 8 current or proposed paths. No edits or external effects.",
    (a) => capabilities(a.paths)],
  ["state", {}, "Read active state and permissions", () => call("state")],
  ["prompt_trace", {}, "List policy modules or read a guide by module id",
    a => {
      if (a.action !== undefined || a.module !== undefined && (typeof a.module !== "string" || !a.module.trim()))
        throw Error("prompt_trace accepts an optional module id, not an action. Omit module for the list. It cannot execute tools.");
      return policyHelp(a.module);
    }],
  ["agent_test", {}, "Replay candidate agent decisions in a disposable isolate with fixture responses. No UI, real requests, edits or activation.", testCandidateAgent],
  [
    "run",
    { code: "return env.discover()" },
    "Isolated local program with transactional edits",
    (a) => {
      session.pendingAction = a;
      runProgram(a.code);
      return waiting;
    },
  ],
  ["acceptance", {}, "Read this chat's local build receipts and exact goals, steps and evidence. Optional id for one record or limit 1–4.",
    a=>call("acceptance",{id:a.id,limit:a.limit})],
  ["history", { limit: 8 },
    "List linked history, search and read messages, inspect tasks or recover a tool observation.", historyPage],
  ["resume", {goal:"exact unloaded draft goal"}, "Load an explicitly requested draft before editing or external actions.", resumeDraft],
  ["android_shell", {cmd:"..."}, "Optional stdin_path streams a project file to stdin. Simple ls uses draft metadata. Other commands use an isolated Android shell.",
    a => {
      if (session.readOnly || session.manual || session.projectId) throw Error("Shell unavailable in this context.");
      const path = a.stdin_path ?? "";
      if (path !== "" && (!editable(path) || !inTarget(path))) throw Error("Invalid project input.");
      call("invoke",{name:"space.execute",args:{tool:"android_shell",cmd:a.cmd,stdin_path:path}});
      return waiting;
    }],
  ["install_update", {expected:{"<setting>":"<value>"}}, "Build the edited draft and request installation on this phone. Only for an explicit local update request. Android confirms.",
    a => deliverCurrent({source:"draft",expected:a.expected,target:call("state").delivery?.target,install:true})],
  ["export_apk", {expected:{"<setting>":"<value>"}}, "Export the edited draft via Android Save. Supply every changed preview field and exact requested value. Use {sourceOnly:true} for source edits without preview changes. Never install.",
    a => deliverCurrent({source:"draft",expected:a.expected,target:call("state").delivery?.target,install:false})],
  [
    "build",
    { checks: [], summary: "..." },
    "Request a signed native draft build. Use compileOnly:true to test packaging without signing. Without edits specify target and install like deliver.",
    (a) => {
      if (!call("info").changes.length) return deliverCurrent(a);
      if (a.install === false && !a.compileOnly && !a.checks && !a.liveChecks)
        throw Error("Use export_apk with expected settings to export edits.");
      verify(a);
      return waiting;
    },
  ],
  [
    "execute",
    { checks: [] },
    "Test this draft. Native changes compile without signing. No install or export.",
    (a) => {
      verify(a);
      return waiting;
    },
  ],
  [
    "finish",
    { summary: "..." },
    "Submit a runnable candidate. With Full Access, use apply:true for requested, verified runtime updates.",
    (a) => {
      submit(a);
      return waiting;
    },
  ],
  [
    "answer",
    { text: "..." },
    "Answer using observed facts. Use unrelated:true for a side question or changed topic, cancel:true for an explicit cancellation.",
    (a) => {
      answer(a.text, "Completed", a);
      return waiting;
    },
  ],
  [
    "clarify",
    { text: "...", reason: "input", missingDecision: "..." },
    "Only for a missing user decision. Reasons: input, conflict, scope, approval or external.",
    (a) => {
      answer(a.text, "Waiting");
      return waiting;
    },
  ],
  [
    "blocked",
    { reason: "...", paths: [] },
    "Report a remaining dependency after checking alternatives. Include implicated project paths.",
    (a) => {
      answer(a.reason, "Failed", a);
      return waiting;
    },
  ],
  [
    "recover",
    {},
    "Open recovery when requested",
    () => {
      end("");
      call("recover");
      return waiting;
    },
  ],
])
  environment.register(op, args, help, run);
