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
    "Inspect the current delivery, build the running revision directly, or sync when delivery.sync is true. install:false exports the APK only.", deliverCurrent],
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
  ["prompt_trace", {}, "List loaded policy modules, tool dependencies and character counts",
    a => policyHelp(a.module)],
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
  ["upstream", {action:"inspect"},
    "Inspect the installed Vivy baseline. WAW can merge it into a clean local draft with action merge when delivery.sync is true. Conflicts require the returned fingerprint and explicit per-path resolutions (local/upstream).",
    a => {
      const action = a.action || "inspect";
      if (!["inspect","merge"].includes(action)) throw Error("Choose inspect or merge.");
      if (action !== "inspect" && (session.readOnly || session.draftQuestion || session.manual))
        throw Error("Cannot merge during inspection.");
      if (action === "merge" && !call("state").delivery?.sync)
        throw Error("This host cannot merge an installed Vivy baseline. Use inspect to check availability.");
      const result = call("upstream", {action,fingerprint:a.fingerprint,resolutions:a.resolutions});
      if (result.status === "merged") {
        session.files = files();
        return {...result,saved:result.changed,changes:call("info").changes};
      }
      return result;
    }],
  ["acceptance", {}, "Read this chat's local build receipts and exact goals, steps and evidence. Optional id for one record or limit 1–4.",
    a=>call("acceptance",{id:a.id,limit:a.limit})],
  ["history", { limit: 8 },
    "List linked history, search and read messages, inspect tasks or recover a tool observation.", historyPage],
  ["resume", {goal:"exact unloaded draft goal"}, "Load an explicitly requested draft before editing or external actions.", resumeDraft],
  [
    "build",
    { checks: [], summary: "..." },
    "Compile the native draft with checks. Without edits, specify target and install like deliver.",
    (a) => {
      if (!call("info").changes.length) return deliverCurrent(a);
      verify(a);
      return waiting;
    },
  ],
  [
    "execute",
    { checks: [] },
    "Run the candidate with available checks. Missing outcomes stay pending for observation. Native changes route to build.",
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
      answer(localText("Choose a version to recover.", "请选择要恢复的版本。"));
      call("recover");
      return waiting;
    },
  ],
])
  environment.register(op, args, help, run);
