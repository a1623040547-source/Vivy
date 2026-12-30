// An agent regression run has its own synthetic transport, task and source
// fixture. No model, Android actions, approval or live session are available.
function replayCandidate(snapshot) {
  const source = snapshot.source;
  const entries = JSON.parse(source["application/worker.json"]);
  if (!Array.isArray(entries) || !entries.length || entries.length > 48)
    throw Error("Invalid worker manifest");
  const code = entries.map(name => {
    const script = source["application/" + name];
    if (typeof script !== "string") throw Error("Missing " + name);
    return script;
  }).join("\n;\n");
  const fixture = "application/behavior/update.js";
  const state = {provider: {family: "openai", model: "o1-mini"}, config: {}, decisionLimit: 10};
  let latestRequest, deliveryFailure, requestCount = 0;
  const checks = [], deliveries = [], answers = [], cases = [], external = [], skillCalls = [];
  const publicNotes = [];
  const packageWrites = new Set();
  const identities = new Map(), resourceCalls = [];
  const keyOf = ({namespace,action,effectId}) => "skill." + namespace + "." + action + "." + effectId;
  const native = "android/kernel/Transport.java";
  const files = {[fixture]: "before", [native]: "original"};
  const path = "android/app/Counter.kt";
  let counter = "val count = 0", foreignCommands = 0, projectEdits = 0;
  let verification, activeAssets;
  state.buildCapabilities = {route:"localUpdate", reason:"ready"};
  const changes = [];
  function bridge(q) {
    if (state.project && !["project","state","progress","request","info","end","skill","knowledge"].includes(q.op))
      foreignCommands++;
    switch (q.op) {
      case "project": {
        const project = state.project;
        if (q.action === "search") return {revision:project.revision, matches:[]};
        if (q.action === "read" && q.path === path)
          return { path, body:counter, revision:project.revision };
        if (q.action !== "edit") throw Error("Unexpected project operation");
        projectEdits++;
        if (q.revision !== project.revision) return {error:"Stale project revision"};
        const change = q.changes[0];
        if (change.path !== path || change.op !== "patch" || !counter.includes(change.find))
          throw Error("Unexpected project edit");
        counter = counter.replace(change.find, change.replace);
        project.revision = "saved";
        return {revision:project.revision, paths:[path], saved:true};
      }
      case "state": return q.accessOnly ? {fullAccess:state.fullAccess} : state;
      case "list": return Object.keys(files);
      case "read":
        if (q.path.startsWith("application/tools/") && q.path in files) return files[q.path];
        if (q.path === "application/skills/sandbox/skill.json")
          return JSON.stringify({nativeAccess:{Engine:["Owner.java"]},other:"not for the probe"});
        throw Error("Use fixture snapshot");
      case "info": return {changes, nativeChange: changes.includes(native), id:7, code:10};
      case "paths": return q.paths.map(path => ({path, exists:path in files, editable:path in files, native:path===native}));
      case "build": checks.push(q); return true;
      case "snapshot": return {source: files, original: {}, facts: {}};
      case "draftQuestion": return true;
      case "progress": if (q.phase === "note") publicNotes.push(q.text); return true;
      case "verify": return {project: {passed:true, pending:["liveVerification"]}, changed: changes,
        outcomes:{pending:[]}, scripts:{passed:true,pending:[]}, verification};
      case "deliver":
        if (deliveryFailure) return deliveryFailure;
        deliveries.push(q);
        return {accepted:true};
      case "skill":
        if (q.action === "fingerprint") {
          if (!identities.has(q.value)) identities.set(q.value,String(identities.size+1).padStart(32,"0"));
          return {id:identities.get(q.value)};
        }
        if (q.action === "resource") {
          resourceCalls.push(q);
          return q.namespace === "archive" && q.scope === "active" && q.name === "reference" ?
            {ok:true,resource:{entries:[{title:"Alias",text:"Long text from the installed app"}]}} : {ok:false};
        }
        if (q.action === "assets")
          return q.scope === "active" && activeAssets ? {ok:true,assets:activeAssets,source:{"workspace.txt":"active"}} : {ok:false};
        skillCalls.push(q);
        if (q.namespace === "notebook") return {accepted:true,callId:"call-new"};
        return q.action === "status" ? {ok:true,workspace:state.project?.id || "vivy",connected:true} : true;
      case "knowledge": case "document": case "image": case "provider": external.push(q.op); return true;
      case "request": latestRequest = q; requestCount++; return true;
      case "execute": checks.push(q); return true;
      case "apply":
        if (Object.keys(q.edits).some(path => path !== fixture && path !== native && !packageWrites.has(path)))
          throw Error("Unexpected edit");
        Object.assign(files, q.edits);
        for (const path of Object.keys(q.edits)) if (!changes.includes(path)) changes.push(path);
        return true;
      case "end": answers.push(q); return true;
      default: throw Error("Unavailable in test: " + q.op);
    }
  }
  let frames = "";
  function transport(msg) {
    if (/^[+=]/.test(msg)) {
      const i = msg.indexOf(":");
      frames += msg.slice(i + 1);
      if (msg[0] === "+") return String(frames.length);
      msg = frames;
      frames = "";
    }
    return JSON.stringify({value: bridge(JSON.parse(msg))});
  }
  function expect(condition, label) {
    if (!condition) throw Error("Agent replay failed. " + label);
    cases.push(label);
  }
  const worker = new Function("prompt", "setTimeout", code +
    "\n;return {selfTest, receive, skillCatalog, state:()=>session.state, example:environment.example};")(transport, () => {throw Error("Unexpected retry");});
  expect(worker.selfTest() === true, "startup");
  const emit = (event, data) => worker.receive(event, data);
  const start = requirement => emit("start", {steps: 0, profile: state.provider, messages: [], requirement});
  const choose = action => emit("decision", action);
  start("Hello");
  choose({op:"answer", text:"Ready"});
  expect(requestCount === 1 && answers.length === 1 &&
    answers[0].summary === "Ready" && !answers[0].propose, "conversation");
  start("Update app greeting");
  choose({op:"plan", steps:["Inspect", "Change"], acceptance:["Revised greeting"]});
  const tests = [{op:"expect",selector:"welcome",value:"after"}];
  choose({op:"patch",path:fixture,find:"before",replace:"intermediate",checks:tests});
  expect(files[fixture] === "intermediate" && checks.length === 1 && answers.length === 1, "staging");
  emit("tested",{passed:false,stage:"runtimePreview",evidence:"Wrong greeting"});
  expect(answers.length === 1 && latestRequest.checkpoint?.work.phase === "repair",
    "failed check enters repair");
  choose({op:"patch",path:fixture,find:"intermediate",replace:"after",checks:tests});
  expect(files[fixture] === "after" && checks.length === 2 && answers.length === 1, "retest");
  emit("tested",{passed:true,stage:"runtimePreview",evidence:"OK"});
  choose({op:"finish",summary:"Revised"});
  expect(answers.length === 2 && answers[1].propose === true, "review only");
  changes.length = 0;
  emit("start",{steps:0,profile:state.provider,messages:[],readOnly:true,requirement:"只分析现有功能，不要修改代码"});
  choose({op:"batch",actions:[{op:"patch",path:fixture,find:"after",replace:"forbidden"}]});
  choose({op:"answer",text:"Inspected"});
  expect(answers.length === 3 && answers[2].summary === "Inspected" && !changes.length,
    "inspection stays read only");
  start("实现增量传输");
  const last = () => latestRequest;
  const observation = () => JSON.parse(last().observation);
  const receipt = () => JSON.stringify(last().checkpoint) + last().observation;
  const current = () => worker.state();
  const registered = (id,entry) => latestRequest.extensions?.some(row => row.skill===id && (!entry || row.entry===entry));
  expect(last()?.checkpoint?.work?.active === false, "natural language does not start an edit");
  choose({op:"plan",steps:["Trace", "Implement"],acceptance:["Incremental result"],targets:[native]});
  choose({op:"capabilities",paths:[native]});
  expect(answers.length === 3 && observation().files[0].editable, "explicit capability inspection");
  choose({op:"patch",path:native,find:"original",replace:"invalid",checks:[]});
  expect(checks.length === 3 && checks[2].compileOnly && checks[2].op === "build" && !checks[2].checks.length, "native build routing");
  emit("tested",{passed:false,stage:"nativeBuild",evidence:"src/"+native+":17: error: invalid"});
  expect(answers.length === 3 && last().checkpoint.work.phase === "repair" &&
    receipt().includes('"suggestedRead"'), "native diagnostic enters repair");
  const probe = {op:"probe",selector:"TraceProbe",input:"a,b",value:"ab",criterion:1};
  choose({op:"patch",path:native,find:"invalid",replace:"valid"});
  choose({op:"build",checks:[probe]});
  emit("tested",{passed:true,stage:"nativeBuild",requiresInstall:true,targetTested:false,
    coverage:{gaps:[1],probes:[{selector:probe.selector,criterion:1,status:"pendingInstall"}]}});
  choose({op:"finish",summary:"Compiled"});
  expect(answers.length === 4 && answers[3].propose && checks.length === 4 &&
    checks[3].checks[0].selector === probe.selector &&
    answers[3].checkpoint.verification.probes[0].status === "pendingInstall" &&
    answers[3].checkpoint.verification.targetTested === false, "install remains pending");
  changes.length = 0;
  state.project = {id:"counter", type:"android", revision:"base", files:[path]};
  const edit = {op:"project", action:"edit", changes:[{op:"patch",path,find:"= 0",replace:"= 1"}]};
  emit("start",{steps:0,profile:state.provider,messages:[],readOnly:true,requirement:"Inspect only. Do not edit the project"});
  choose(edit);
  choose({op:"answer", text:"Explained"});
  expect(!projectEdits && answers.length === 5, "project inspection stays read only");
  emit("start",{steps:0,profile:state.provider,messages:[],readOnly:true,researchOnly:true,requirement:"Inspect the project"});
  for (const query of ["first","second","third"]) {
    choose({op:"project",action:"search",query});
    if (answers.length !== 5 || observation().repeat || observation().matches?.length !== 0)
      throw Error("Distinct empty project searches must remain separate observations");
  }
  choose({op:"project",action:"search",query:"third"});
  if (!observation().repeat) throw Error("Repeated project searches must still be flagged");
  choose({op:"project", action:"read",path});
  expect(observation().body === counter, "research reads selected project");
  choose(edit);
  choose({op:"project",action:"install",receipt:{installed:true}});
  expect(!projectEdits && receipt().includes("Research is limited"), "research rejects writes and forged installs");
  start("Update the counter app");
  choose({op:"run", code:"return env.fs.list()"});
  expect(!foreignCommands && !receipt().includes(fixture) && checks.length === 4,
    "project scope excludes host");
  choose({op:"project",action:"read",path});
  state.project.revision = "concurrent";
  choose(edit);
  expect(projectEdits === 1 && counter === "val count = 0" && receipt().includes("Stale project revision"),
    "stale project edit rejected");
  choose({op:"read",path});
  state.project.revision = "checkout";
  choose({...edit, checkoutRevision:"concurrent"});
  expect(projectEdits === 1 && receipt().includes("checkout changed"), "stale checkout receipt rejected");
  state.project.revision = "checkout-next";
  choose({...edit, checkoutRevision:"checkout-next"});
  const review = receipt();
  choose({op:"answer", text:"Updated"});
  expect(projectEdits === 2 && counter === "val count = 1" && review.includes("readback") &&
    review.includes("val count = 1") && !foreignCommands && answers.length === 6 && !answers[5].propose,
    "project revision readback");
  delete state.project;
  const plan = {op:"plan",steps:["Edit","Run"],acceptance:["Formatted output","Device effect"]};
  const gap = {passed:true,stage:"runtimePreview",coverage:{gaps:[2]}};
  start("Update app formatter");
  choose(plan);
  choose({op:"patch",path:fixture,find:"after",replace:"new",checks:[]});
  emit("tested",gap);
  if (last().checkpoint.work.phase !== "observe" || answers.length !== 6)
    throw Error("A missing observation should trigger a fixture opportunity");
  choose({op:"execute",checks:[{op:"fixture",selector:fixture,entry:"format",input:"a",value:"A",criterion:1}]});
  emit("tested",gap);
  choose({op:"finish",summary:"Pending observations"});
  if (checks.length !== 6 || checks[5].checks[0].op !== "fixture" || !answers[6]?.propose ||
      answers[6].checkpoint.verification.gaps[0] !== 2)
    throw Error("Pending outcomes should remain visible at review");
  changes.length = 0;
  state.decisionLimit = 2;
  start("Update app formatter again");
  choose(plan);
  choose({op:"patch",path:fixture,find:"new",replace:"final"});
  if (checks.length !== 6 || answers.length !== 8 || answers[7].checkpoint.stop.cause!=="budget" || answers[7].summary)
    throw Error("Budget exhaustion must not run an extra tool or compose a message");
  changes.length = 0;
  state.decisionLimit = 12;
  const messages = [
    {seq:1,role:"user",text:"修复项目读取功能"},
    {seq:2,role:"assistant",text:"我建议修复项目历史读取模块。"},
  ];
  const follow = requirement => emit("start", {steps:0,profile:state.provider,messages,requirement});
  follow("好");
  expect(!last().checkpoint.work.active,"acknowledgement is not an edit");
  follow("照做吧");
  expect(!last().checkpoint.work.active && !receipt().includes("历史读取"), "prior proposal remains context only");
  const before = answers.length;
  choose({op:"answer",text:"I can do it"});
  expect(answers.length === before+1 && answers[before].summary==="I can do it" && !answers[before].effect, "terminal text records no side effect");
  follow("照做吧");
  expect(!("prompt" in last()) && !("turns" in last().checkpoint), "worker never assembles a model transcript");

  changes.splice(0,changes.length,fixture);
  const question = "我在沙盒里能测试什么，你改了什么";
  const selected = {steps:0,profile:state.provider,messages:[],feedback:true,continuation:true,
    checkpoint:{goal:"Improve the app", revision:1,work:{active:true,criteria:["Preview change"]}}};
  emit("start",{...selected,readOnly:true,requirement:question});
  expect(!changes.includes(native) && last().checkpoint.revision===0,"inspect selected draft as a question");

  choose({op:"answer",text:"Check the preview"});
  expect(answers[answers.length-1].summary === "Check the preview" &&
    answers[answers.length-1].status === "Completed" && !answers[answers.length-1].propose,
    "answer without superseding draft");
  emit("start",{...selected,requirement:"解释一下改了什么，然后把按钮改成圆形"});
  expect(last().checkpoint.work.active && !JSON.stringify(receipt()).includes("selectedDraft"),
    "explicit edits still continue the draft");
  changes.length = 0;
  const target = "test.vivy";
  state.delivery = {target, source:"current", installedBuild:10, nextBuild:11, canBuildCurrent:true, export:true};
  start("Verify the current draft without installing");
  choose({op:"build", compileOnly:true, checks:tests});
  expect(!deliveries.length && receipt().includes("No draft changes"), "empty check never becomes delivery");
  start("Create an editable module");
  const beforeRejected = answers.length;
  choose({op:"write", path:"application/new.json", value:"{"});
  choose({op:"answer",text:"I will try again"});
  expect(answers.length===beforeRejected+1 && answers.at(-1).status==="Failed" &&
    answers.at(-1).summary==="I will try again" && !deliveries.length,
    "rejected edit reports failure without a second decision or delivery");
  const ship = {op:"deliver",target,goal:"Build the current app",install:true};
  start("那你重新编译一个");
  choose({op:"answer",text:"请发送 /build"});
  const priorAnswers = answers.length;
  expect(answers[priorAnswers-1].summary==="请发送 /build" && !deliveries.length, "text cannot initiate a build");
  start("Build the current revision");
  choose(ship);
  choose(ship);
  expect(deliveries.length === 1 && deliveries[0].install && deliveries[0].source === "current",
    "one build request for unchanged source");
  const handedOff = last();
  emit("deliveryFailure",{error:"Target changed"});
  expect(last() !== handedOff && answers.length === priorAnswers, "replan after host rejection");
  state.pendingGoal = {id:"retry",goal:ship.goal,kind:"delivery",target,install:true};
  start("？");
  choose(ship);
  expect(deliveries.length === 1, "punctuation is not authority");
  start("再试试");
  choose({...ship,op:"build",resumeId:"old"});
  choose({...ship,target:"test.other"});
  expect(deliveries.length === 1, "stale goal or target rejected");
  choose({...ship,op:"build",resumeId:"retry"});
  expect(deliveries.length === 2 && deliveries[1].resumeId === "retry", "resume a build without a dummy edit");
  state.pendingGoal.install = false;
  start("再试试");
  choose(ship);
  expect(deliveries.length === 2, "omitted reference cannot promote export to install");
  start("你好");
  choose({...ship,resumeId:"retry"});
  expect(deliveries.length === 2, "history cannot authorize an unrelated turn");
  delete state.pendingGoal;
  state.delivery.installExcluded=true;
  start("请导出一个安装包，不要安装");
  choose(ship);
  expect(deliveries.length === 2, "respect denied installation");
  choose({...ship,install:false});
  expect(deliveries.length === 3 && !deliveries[2].install, "export without installing");
  delete state.delivery.installExcluded;
  start("Build the current app");
  choose({op:"goal",kind:"delivery",goal:ship.goal});
  choose({op:"answer",text:"Done"});
  choose({op:"answer",text:"Done"});
  expect(!answers[answers.length-1].effect && deliveries.length===3, "model text is not an execution receipt");
  state.localApkCompiler = true;
  const stopped = answers.length;
  start("Build the current APK");
  choose({op:"blocked",reason:"No compiler is available."});
  expect(answers.length === stopped+1 && answers[stopped].summary==="No compiler is available.",
    "model blocker is not rewritten");
  start("Build the current APK");
  choose({...ship,install:false});
  expect(deliveries.length === 4 && deliveries[3].target === target && !deliveries[3].install,
    "local compiler can build without extra setup");
  start("当前应用如何升级？");
  choose({op:"deliver",action:"inspect"});
  const status = observation().delivery;
  expect(deliveries.length === 4 && status?.target === target && status.nextBuild === status.installedBuild + 1,
    "inspect the current package and next build without installing");
  start("Build and install this update");
  choose({...ship,action:"deploy"});
  choose({...ship,action:"build"});
  expect(deliveries.length === 5 && deliveries[4].action === "build" && deliveries[4].target === target &&
    deliveries[4].install, "only a build can submit an in-place update");
  start("Build and install this update");
  const example = worker.example("deliver", {target});
  expect(example.target===target && !("prompt" in last()), "delivery uses the live host target");

  choose(example);
  expect(deliveries.length === 6 && deliveries[5].target === target && deliveries[5].install,
    "advertised action dispatches through the same registry");
  const restart = (requirement, checkpoint, extra = {}) => emit("start", {
    steps:0, messages:[], profile:state.provider, requirement, interrupted:true, checkpoint, ...extra,
  });
  restart("Summarize the receipt", undefined, {hadMedia:true, interruptedOp:"request"});
  expect(last().step === 1 && receipt().includes("Summarize the receipt") &&
    last().checkpoint.turn.unavailable.includes("attachment") && !external.length,
    "recover before first checkpoint without resending media");
  emit("start", {steps:0,profile:state.provider,messages:[],requirement:"Attach",
    dialogue:{goal:"Support composing messages",question:"Attach or send?"}});
  const clarification = last().checkpoint;
  restart("Attach", clarification);
  expect(last().checkpoint.goal === "Support composing messages" &&
    last().checkpoint.turn.clarifying && receipt().includes("Attach or send?"),
    "recover the original question and reply");
  start("Change the greeting");
  choose({op:"plan",steps:["Find the greeting","Verify it"],acceptance:["Changed greeting"]});
  choose({op:"read",path:fixture});
  choose({op:"patch",path:fixture,find:files[fixture],replace:"recovered"});
  const paused = last().checkpoint;
  const checkCount = checks.length;
  restart("Change the greeting", paused);
  expect(last().checkpoint.revision === paused.revision && paused.revision > 0 &&
    last().checkpoint.work.criteria[0] === "Changed greeting" &&
    last().checkpoint.turn.files.includes(fixture) && checks.length === checkCount &&
    !last().checkpoint.turn.completed.includes("install_update"),
    "restore a staged edit without replaying the check or approving it");
  choose({op:"read",path:fixture});
  const fresh = last().checkpoint.receipts.slice(-1)[0];
  expect(fresh.step > paused.turn.decisions && fresh.op === "read",
    "old observation references cannot alias new tool output");
  restart(question, paused, {draftQuestion:true});
  restart(question, last().checkpoint);
  choose({op:"patch",path:fixture,find:"recovered",replace:"unexpected"});
  choose({op:"answer",text:"Review the greeting"});
  expect(files[fixture] === "recovered" && answers.slice(-1)[0].summary === "Review the greeting" &&
    answers.slice(-1)[0].checkpoint.turn.draftQuestion, "draft inspection remains read only across interruptions");
  changes.length = 0;
  start("Read a text file");
  choose({op:"document",action:"open"});
  emit("opened","private-document-body");
  const opened = last().checkpoint;
  restart("Read a text file",opened);
  expect(!JSON.stringify(opened).includes("private-document-body") &&
    !receipt().includes("private-document-body") && last().checkpoint.turn.unavailable.includes("document") &&
    external.length === 1, "document content is not checkpointed or silently reopened");
  start("Save a text file");
  const save = {op:"document",action:"save",name:"report.txt",text:"Report"};
  choose(save);
  emit("saved");
  restart("Save a text file",last().checkpoint);
  choose(save);
  expect(external.length === 2 && last().checkpoint.turn.completed.includes("document"),
    "never repeat a completed export");
  start("Select an image");
  choose({op:"image"});
  emit("image",{ok:false,code:"declined"});
  restart("Select an image",last().checkpoint);
  choose({op:"image"});
  expect(external.length === 3 && last().checkpoint.turn.declined.includes("image"),
    "permission denial survives interruption");
  start("Switch the provider");
  restart("Switch the provider", last().checkpoint, {interruptedOp:"provider"});
  restart("Switch the provider", last().checkpoint, {interruptedOp:"request"});
  choose({op:"provider",action:"set",model:"fixture"});
  expect(external.length === 3 && last().checkpoint.turn.uncertain.includes("provider"),
    "an uncertain side effect cannot be repeated after a second restart");
  choose({op:"provider",action:"list"});
  expect(external.length === 4, "allow a fresh inspection to check an uncertain effect");
  restart("Build and install this update", {goal:"Build the current app",work:{
    active:true, outcome:{kind:"delivery",resumeId:"expired"}}}, {interruptedOp:"deliver"});
  choose(example);
  expect(!last().checkpoint.work.outcome && deliveries.length === 6,
    "old checkpoints cannot renew expired delivery permissions");
  const requested = "Build and install this update";
  restart(requested, undefined, {deliveryUnattempted:true});
  const ready = last().checkpoint;
  choose(example);
  restart(requested, ready, {deliveryUnattempted:false});
  choose(example);
  expect(deliveries.length === 7, "allow exactly the first delivery on host confirmation");
  const longInput = "Please summarize " + "/".repeat(12000);
  restart(longInput, {goal:longInput, verification:{evidence:"x".repeat(19000)},
    work:{active:false,steps:[],criteria:[]},turn:{declined:["image"],originalGoal:true}});
  const packedStart = last().checkpoint;
  choose({op:"answer",text:"Summary"});
  const packedEnd = answers.slice(-1)[0].checkpoint;
  expect([packedStart,packedEnd].every(cp => JSON.stringify(cp).replace(/\//g,"\\/").length <= 19000 &&
    cp.turn.originalGoal && cp.turn.declined.includes("image")),
    "bound interrupted and terminal checkpoints without dropping user restrictions");
  const acceptance = ["Greeting text changes", "Greeting remains actionable"];
  const assertions = [
    {op:"expect",selector:"welcome",value:"Hello",criterion:1},
    {op:"actionable",selector:"#welcome",criterion:2},
  ];
  const modify = () => ({op:"patch",path:fixture,find:files[fixture],replace:"text"+answers.length+"-"+requestCount});
  const beginEdit = () => {
    changes.length = 0;
    start("Change the greeting and preserve its action");
    choose({op:"plan",steps:["Edit","Test"],acceptance});
  };
  const testedGreeting = (alter = () => {}, apply = true) => {
    const count = requestCount;
    const a = answers.length;
    const result = {
      passed:true, stage:"runtimePreview", changes:[fixture], requiresInstall:false, targetTested:true,
      coverage:{
        revision:"draft-tree",baseVersion:7,hostBuild:10,criteria:acceptance.slice(),
        syntax:"passed",toolContracts:"not requested",preflight:true,
        outcomes:{pending:[]},gaps:[],unobserved:[],probes:[],
        witnesses:assertions.map((step,index) => ({op:step.op,id:String(index),criterion:step.criterion,
          selector:"welcome",scope:"request",status:"passed"})),
      },
    };
    alter(result);
    verification = result;
    emit("tested", result);
    const returned = requestCount === count+1 && answers.length===a;
    if (returned && apply !== null)
      choose({op:"finish",summary:"Reviewed evidence",apply});
    verification = undefined;
    return {
      submitted:answers.length === a+1 && answers[a].propose && returned &&
        answers[a].checkpoint.verification.passed && answers[a].checkpoint.work.phase === "review",
      continuing:answers.length === a && requestCount === count+1,
    };
  };
  beginEdit();
  choose(modify());
  choose({op:"finish",summary:"Updated the greeting",checks:assertions});
  expect(testedGreeting().submitted, "finish after the agent receives verification");
  beginEdit();
  choose(modify());
  choose({op:"execute",summary:"Intermediate check",checks:assertions});
  expect(testedGreeting(undefined,null).continuing,"intermediate execution remains open even after a passing run");
  beginEdit();
  choose(modify());
  choose({op:"execute",finish:true,checks:assertions});
  expect(testedGreeting().submitted,"execute with explicit finish submits the verified preview");
  beginEdit();
  choose({...modify(),summary:"Updated the greeting",checks:assertions});
  expect(testedGreeting().submitted,"edit returns evidence before explicit submission");
  beginEdit();
  choose({...modify(),summary:"Intermediate edit",finish:false,checks:assertions});
  expect(testedGreeting(undefined,null).continuing,"explicit intermediate edits never submit themselves");
  for (const [reason,alter] of [
    ["criterion mismatch",r => r.coverage.criteria.reverse()],
    ["duplicate witness",r => r.coverage.witnesses[1].id = "0"],
    ["missing witness",r => r.coverage.witnesses.pop()],
    ["stale revision",r => r.coverage.baseVersion++],
    ["pending device effect",r => r.coverage.outcomes.pending.push("attachment.pick")],
    ["missing outcome",r => r.coverage.gaps.push(2)],
    ["unobserved check",r => r.coverage.unobserved.push("Tool unavailable")],
    ["failed check",r => r.passed = false],
    ["compiled only",r => {r.stage="nativeBuild";r.targetTested=false;r.requiresInstall=true;}],
  ]) {
    beginEdit();
    choose({...modify(),finish:true,checks:assertions});
    expect(testedGreeting(alter,null).continuing,"no automatic submission with " + reason);
  }
  for (const op of ["patch","write","batch"]) {
    changes.length = 0;
    start("Change the greeting and preserve its action");
    if (op === "write") choose({op:"read",path:fixture});
    const editAction = op === "batch" ? {op,actions:[modify()]} :
      op === "write" ? {op,path:fixture,value:"Updated greeting"} : modify();
    const before = requestCount, queued = checks.length;
    choose({...editAction,acceptance,checks:assertions,finish:true,summary:"Updated greeting"});
    const queuedPlan = checks[queued]?.checkpoint;
    expect(requestCount === before && queuedPlan?.revision === 1 &&
      JSON.stringify(queuedPlan.work.criteria) === JSON.stringify(acceptance) && testedGreeting().submitted,
      op + " can plan, edit and verify in the same decision");
  }
  changes.length = 0;
  const activated = () => answers[answers.length-1]?.apply === true;
  const finalChange = () => choose({...modify(),checks:assertions,finish:true,apply:true,summary:"Greeting changed"});
  beginEdit();
  finalChange();
  expect(testedGreeting().submitted && !activated(),
    "missing access mode keeps runtime review");
  state.fullAccess = true;
  beginEdit();

  finalChange();
  expect(testedGreeting().submitted && activated(),
    "full access applies a final edit with complete runtime evidence");
  beginEdit();
  choose({...modify(),finish:true,checks:assertions});
  expect(testedGreeting(undefined,false).submitted && !activated(), "a preview stays a preview under full access");
  beginEdit();
  choose(modify());
  choose({op:"execute",checks:assertions});
  const running = testedGreeting(undefined,null).continuing;
  choose({op:"finish",summary:"Apply change",apply:true});
  expect(running && activated(), "finish can apply a verified revision without a second test or prompt");
  beginEdit();
  finalChange();
  const pending = testedGreeting(r => r.coverage.outcomes.pending.push("model.request"),null).continuing;
  choose({op:"finish",summary:"Pending checks",apply:true});
  expect(pending && !activated(), "pending external outcomes keep a revision in preview");
  beginEdit();
  finalChange();
  state.fullAccess = false;
  expect(testedGreeting().submitted && !activated(), "revoking full access during checks prevents activation");
  changes.length = 0;
  state.project = {id:"counter",type:"android",revision:"saved",files:[path]};
  state.fullAccess = true;
  start("Inspect the project");
  const projectAccess = current().fullAccess && current().project.id==="counter";
  const currentProject = last().checkpoint;
  state.fullAccess = false;
  restart("Inspect the project",currentProject);
  expect(projectAccess && !current().fullAccess && !JSON.stringify(currentProject).includes("fullAccess"),

    "project recovery reads current access instead of restoring approval");
  delete state.project;
  delete state.fullAccess;
  state.pendingGoal = {id:"retry",goal:ship.goal,kind:"delivery",target,install:false};
  const freshRequest = {...ship,fresh:true};
  const beforeFresh = deliveries.length;
  start("我都问你为什么不安装了，你还不安装？");
  choose(freshRequest);
  expect(deliveries.length === beforeFresh+1 && deliveries[beforeFresh].fresh &&
    deliveries[beforeFresh].install, "a fresh install request is distinct from an earlier export");
  state.delivery.installExcluded=true;
  for (const words of ["不要安装","only export"]) {
    start(words);
    choose(freshRequest);
  }
  delete state.delivery.installExcluded;
  expect(deliveries.length === beforeFresh+1, "fresh delivery still respects a denial or export only request");
  start("Export the current app");
  choose({...freshRequest,install:false,resumeId:"retry"});
  delete state.delivery.installExcluded;
  expect(deliveries.length === beforeFresh+1, "fresh delivery cannot reuse an old goal reference");
  delete state.pendingGoal;
  const beforeDraft = deliveries.length;
  start("Inspect");
  choose({op:"export_apk"});
  expect(deliveries.length === beforeDraft,"no draft cannot export");
  const originalFile = files[fixture];
  start("Edit and export");
  choose({op:"patch",path:fixture,find:originalFile,replace:"edited fixture"});
  expect(deliveries.length === beforeDraft && files[fixture]==="edited fixture","edit alone never exports");
  choose({...ship,source:"draft"});
  expect(deliveries.length === beforeDraft,"draft cannot request installation without explicit validation");
  deliveryFailure={error:"mismatch",validation:{argument:"expected",received:{title:"missing"},changedPreviewSettings:{title:"revised"}}};
  choose({op:"export_apk",expected:{title:"missing"}});
  expect(observation().validation?.changedPreviewSettings?.title==="revised" &&
    observation().validation.received.title==="missing" && deliveries.length===beforeDraft,
    "return validation without handoff");
  deliveryFailure=null;
  choose({op:"export_apk",expected:{title:"revised"}});
  choose({op:"export_apk"});
  expect(deliveries.length === beforeDraft+1 && deliveries[beforeDraft].source==="draft" &&
    deliveries[beforeDraft].expected.title==="revised" && deliveries[beforeDraft].install===false,"one export for current turn edits");
  emit("deliveryFailure",{draftFailed:true,installerInvoked:false,error:"Invalid operation"});
  choose({op:"patch",path:fixture,find:"edited fixture",replace:"corrected fixture"});
  choose({op:"export_apk",expected:{sourceOnly:true}});
  expect(deliveries.length===beforeDraft+2 && !deliveries.at(-1).install && files[fixture]==="corrected fixture",
    "repair a failed preflight before repeating requested export");
  files[fixture]=originalFile;
  changes.length=0;
  files[fixture]="ambient luminosity";
  state.runtimeUI=fixture;
  start("Find a definition");
  choose({op:"search",pattern:"ambient"});
  expect(observation().result[0].kind==="screen setting definition","use mounted screen metadata");
  choose({op:"search",pattern:"sensor luminosity",root:"application/"});
  const alternatives=observation();
  expect(!alternatives.result.length && alternatives.search.alternatives[0].matched==="luminosity" &&
    alternatives.search.alternatives[0].path===fixture && !changes.length,"literal miss returns scoped terms without edits");
  choose({op:"search",pattern:"sensor luminosity",root:"android/"});
  expect(!observation().search.alternatives.length,"term results respect root");
  files[fixture]=originalFile;
  delete state.runtimeUI;
  // Fixtures are complete on their own, even in a build with no preinstalled apps.
  const read = {description:"Inspect",effect:"read",fields:[]};
  const write = {description:"Request",effect:"localWrite",fields:[]};
  const compare = {...read,required:["repo"],fields:["repo","branch","prefix","message"],format:{repo:"ownerRepo"}};
  const browse = {...write,fields:["url"],format:{url:"https"},required:["url"],outputs:{origin:"origin"}};
  function hosted(id,agentGuide,actionSpecs) {
    return {id,agentGuide,actionSpecs,actions:Object.keys(actionSpecs)};
  }
  state.skills = [hosted("git",'Publish to a verified target via {"op":"skill","namespace":"git","action":"publish","repo":"example/demo"}.',{
      status:{...read,outputs:{connected:"boolean"}},connect:write,preview:compare,
      publish:{...compare,effect:"externalWrite",evidence:"receipt",proof:"commit",expected:["published","unchanged"],
        outputs:{repository:"slug",commit:"revision",verified:"boolean"},link:"https://github.com/{repository}/commit/{commit}"},
      repositories:{...read,outputs:{repositories:"choices"}}}),
    hosted("web",'{"op":"skill","namespace":"web","action":"guide"}',{
      status:read,open:browse,guide:{...write,fields:["url","brief"],required:["url","brief"],
        format:{url:"https",brief:"instruction"},evidence:"userReported"}})];
  const git = {op:"skill",namespace:"git",action:"status"};
  const publish = {...git,action:"publish",repo:"example/demo",branch:"main",prefix:"src"};
  start("Check Git status");
  choose(git);
  expect(skillCalls.length === 1 && receipt().includes('"connected":true'),"skill status returns synchronously");
  start("Publish the current project");
  const beforePublish = requestCount;
  choose(publish);
  emit("skill",{ok:true,namespace:"web",action:"open"});
  expect(skillCalls.length === 2 && requestCount === beforePublish,"publication waits for the matching host receipt");
  const commitId = "1234567890abcdef1234567890abcdef12345678";
  emit("skill",{ok:true,namespace:"git",action:"publish",status:"published",commit:commitId,verified:true,changed:true});
  const publishKey = keyOf(skillCalls[1]);
  expect(receipt().includes(commitId) && last().checkpoint.turn.completed.includes(publishKey) &&
    last().checkpoint.revision === 0,
    "publication uses a real host receipt without modifying the source revision");
  restart("Publish the current project",last().checkpoint,{interruptedOp:publishKey});
  expect(receipt().includes(commitId) && !last().checkpoint.turn.uncertain.includes(publishKey),
    "confirmed publication takes precedence over stale dispatch state");
  choose(publish);
  choose(git);
  expect(skillCalls.length === 3 && skillCalls[2].action === "status","resumption inspects status without republishing");
  start("Connect Git");
  choose({...git,action:"connect"});
  emit("skill",{ok:false,namespace:"git",action:"connect",code:"declined"});
  choose({...git,action:"connect"});
  expect(skillCalls.length === 4,"declined skill connection cannot repeat");
  const open = {op:"skill",namespace:"web",action:"open",url:"https://example.org/login"};
  start("Open the website");
  choose({...open,url:"file:///data/private"});
  choose({...open,url:"https://name:pass@example.org/"});
  choose(open);
  emit("skill",{ok:true,namespace:"web",action:"open",status:"opened",origin:"https://example.org"});
  expect(skillCalls.length === 5 && skillCalls[4].url === open.url && receipt().includes('"origin":"https://example.org"'),
    "browser uses HTTPS without embedded credentials");
  state.project = {id:"counter",type:"android",revision:"saved",files:[path]};
  start("Check the project on Git");
  choose(git);
  choose({...git,action:"inject"});
  expect(skillCalls.length === 6 && receipt().includes("counter") && !foreignCommands && !changes.length,
    "project skills use the selected scope and cannot modify Vivy");
  delete state.project;

  restart("Publish after checking authorization",undefined,{interruptedOp:"skill.git.status"});
  choose(publish);
  expect(skillCalls.length === 7 && skillCalls[6].action === "publish",
    "an interrupted status read does not block a first publication");
  emit("skill",{ok:true,namespace:"git",action:"publish",status:"preview",commit:commitId});
  expect(!last().checkpoint.turn.completed.includes(publishKey) &&
    last().checkpoint.turn.uncertain.includes(publishKey),
    "a preflight receipt is insufficient to confirm publication");
  restart("Publish after checking authorization",last().checkpoint,{interruptedOp:publishKey});
  choose(publish);
  choose(open);
  expect(skillCalls.length === 8 && skillCalls[7].action === "open",
    "uncertain Git publication blocks only the matching effect");
  emit("skill",{ok:true,namespace:"web",action:"open",status:"opened"});
  restart("Open the website",last().checkpoint,{interruptedOp:keyOf(skillCalls[7])});
  choose(open);
  expect(skillCalls.length === 8 && last().checkpoint.turn.completed.includes(keyOf(skillCalls[7])),
    "web access is not repeated after successful host confirmation");
  const bundle = "application/skills/demo/";
  const toolPath = "application/tools/demo_count.json", modulePath = "application/evolution/demo.js";
  const manifestPath = "application/worker.json";
  const demo = {op:"skill",namespace:"demo"};
  const manifest = {schema:1,id:"demo",version:"1.0.0",name:"Demo",description:"Test skill",actions:[],
    tools:{count:"count.json"},scripts:{report:"report.json"},modules:[modulePath],
    sources:{[toolPath]:"count.json",[modulePath]:"module.json"}};
  files[bundle+"skill.json"] = JSON.stringify(manifest);
  files[bundle+"count.json"] = JSON.stringify({description:"Count",inputs:{text:"string"},
    steps:[{op:"size",value:{$arg:"text"}}],tests:[{args:{text:"abc"},expect:3}]});
  files[bundle+"report.json"] = JSON.stringify({description:"Count and report",inputs:{text:"string"},
    steps:[{as:"counted",tool:"count",args:{text:{$arg:"text"}}}],
    tests:[{args:{text:"abc"},expect:{counted:3}}]});
  files[bundle+"module.json"] = JSON.stringify({text:'throw Error("Source must remain dormant")'});
  files[manifestPath] = "[]";
  for (const path of [manifestPath,modulePath,toolPath]) packageWrites.add(path);
  const actual = worker.skillCatalog(source);
  expect(Array.isArray(actual) && worker.skillCatalog(files)[0]?.id === "demo",
    "validate installed skill packages and independent fixture tests");
  const rejects = patch => {
    try { worker.skillCatalog({...files,...patch}); return false; } catch { return true; }
  };
  expect(rejects({[bundle+"skill.json"]:JSON.stringify({...manifest,tools:{count:"../count.json"}})}) &&
    rejects({[bundle+"report.json"]:files[bundle+"report.json"].replace('"counted":3','"counted":4')}),
    "reject package traversal and a broken script contract");
  start("Run the demo tool");
  choose({...demo,action:"run",name:"report",args:{text:"package"},scope:"draft"});
  expect(receipt().includes('"counted":7') && !changes.length,"run a declared script without editing or evaluating source");
  start("Inject the demo package");
  choose({...demo,action:"inject"});
  expect(changes.length === 3 && files[toolPath] === files[bundle+"count.json"] &&
    JSON.parse(files[manifestPath]).includes("evolution/demo.js") && last().checkpoint.revision === 1 &&
    !state.skills.some(s => s.id === "demo"),"injection stages tools and modules atomically without activation");
  changes.length = 0;
  start("Use a local operation");
  const publishedTool = last().extensions?.find(t => t.name === "local.demo_count");
  choose({op:"batch", actions:[{op:"local.demo_count",text:"abcde"}]});
  expect(publishedTool?.help.includes("Count") && receipt().includes("[5]"),
    "discover and run a project operation through the native catalog");
  for (const code of ["unconfirmed","partial"]) {
    start("Publish this project");
    const count = skillCalls.length;
    choose(publish);
    emit("skill",{ok:false,namespace:"git",action:"publish",code});
    restart("Publish this project",last().checkpoint);
    choose(publish);
    choose({...publish,action:"preview"});
    expect(skillCalls.length === count+2 && skillCalls[count+1].action === "preview",
      code + " publication permits inspection without a second upload");
    emit("skill",{ok:true,namespace:"git",action:"preview",status:"preview"});
  }
  const explicit = {op:"skill",namespace:"git",action:"publish",repo:"example/demo"};
  const mockSecret = "hidden-token";
  const newUpload = skillCalls.length;
  start("把当前项目上传到 GitHub");
  choose({...explicit,repo:"  "});
  expect(receipt().includes("Missing repo") && skillCalls.length === newUpload,
    "a missing required destination never starts a publication");
  const beforeCard = requestCount;
  choose({...explicit,authorization:"do-not-forward",token:mockSecret});
  const sent = skillCalls[newUpload];
  expect(requestCount === beforeCard && sent.action === "publish" && sent.repo === explicit.repo &&
    !("token" in sent) && !("authorization" in sent),"only the explicit destination and declared fields reach the host");
  emit("skill",{ok:true,namespace:"git",action:"publish",status:"published",repository:"example/demo",
    branch:"main",commit:commitId,verified:true,files:5,token:mockSecret,url:"https://example.org/?code=hidden-redirect"});
  expect(requestCount === beforeCard+1 && receipt().includes("https://github.com/example/demo/commit/"+commitId) &&
    !/hidden-token|hidden-redirect|do-not-forward/.test(JSON.stringify(last())),
    "publish resumes with the confirmed commit and no private parameters");
  choose({op:"answer",text:"Published the confirmed commit."});
  expect(answers.slice(-1)[0].status === "Completed" && skillCalls.length === newUpload+1,
    "one publication resumes model reporting without a second upload");
  start("检查当前仓库的改动");
  choose({...explicit,action:"preview"});
  expect(skillCalls.slice(-1)[0].action === "preview" && skillCalls.slice(-1)[0].repo === explicit.repo,
    "preview targets the specified repository without writing");
  emit("skill",{ok:true,namespace:"git",action:"preview",status:"preview",added:4,updated:1});
  start("列出我能用的仓库");
  choose({...git,action:"repositories"});
  emit("skill",{ok:true,namespace:"git",action:"repositories",login:"hidden-login",repositories:[
    {name:"example/demo",private:true,token:mockSecret,defaultBranch:"hidden-branch"},
    {name:"https://example.org/?code=hidden-redirect",private:false}]});
  expect(receipt().includes('"name":"example/demo","private":true') &&
    !/hidden-(login|token|branch|redirect)/.test(JSON.stringify(last())),
    "repository listing exposes only permitted names and visibility");
  start("请发布项目");
  choose(explicit);
  emit("skill",{ok:false,namespace:"git",action:"publish",code:"cancelled",error:"private-cancellation"});
  const cancelled = skillCalls.length;
  restart("请发布项目",last().checkpoint,{interruptedOp:keyOf(skillCalls[cancelled-1])});
  choose(explicit);
  choose({...git,action:"connect"});
  expect(skillCalls.length === cancelled && last().checkpoint.turn.declined.includes(keyOf(skillCalls[cancelled-1])) &&
    !JSON.stringify(last()).includes("private-cancellation"),"cancellation prevents renewed setup after interruption");
  state.project = {id:"counter",type:"android",revision:"saved",files:[path]};
  start("Read the public page");
  const publicRead = {op:"knowledge",action:"read",url:"https://example.org/"};
  expect(current().project.id==="counter" && !foreignCommands,"project public reads stay scoped");
  choose(publicRead);
  emit("knowledge",{ok:true,text:"Public page fixture"});
  expect(external.slice(-1)[0] === "knowledge" && receipt().includes("Public page fixture") &&
    !foreignCommands && skillCalls.length === cancelled,"reading a public page does not require a browser handoff");
  delete state.project;
  const guide = {...open,action:"guide",url:"https://example.org/",brief:"在网站上完成登录后返回。"};
  start("请协助我完成网站登录");
  choose({...guide,brief:""});
  choose({...guide,url:"javascript:example"});
  const beforeGuide = requestCount;
  choose({...guide,cookie:"private-cookie"});
  expect(skillCalls.length === cancelled+1 && skillCalls[cancelled].brief === guide.brief &&
    !("cookie" in skillCalls[cancelled]) && requestCount === beforeGuide,
    "a guide waits for a human step on a normal HTTPS page");
  emit("skill",{ok:true,namespace:"web",action:"guide",status:"userReported",userReported:true,
    connected:true,authenticated:true,cookie:"private-cookie",url:"https://example.org/?code=private-code"});
  const report = last().checkpoint;
  const guideKey = keyOf(skillCalls[cancelled]);
  expect(report.turn.skillReceipts[guideKey]?.userReported &&
    !report.turn.completed.includes(guideKey) && !/private-cookie|private-code|"authenticated":true|"connected":true/.test(JSON.stringify(last())),
    "user-reported web completion is not an authentication receipt");
  restart("请协助我完成网站登录",report,{interruptedOp:guideKey});
  choose(guide);
  expect(skillCalls.length === cancelled+1 && receipt().includes("userReported"),
    "a reported guide step is remembered without reopening the page");
  start("Open a website for verification");
  choose(guide);
  emit("skill",{ok:false,namespace:"web",action:"guide",code:"cancelled"});
  restart("Open a website for verification",last().checkpoint);
  choose(guide);
  choose(open);
  expect(skillCalls.length === cancelled+2,"a cancelled guide cannot reopen the site through web open");
  start("Assist in website login");
  choose(guide);
  emit("skill",{ok:false,namespace:"web",action:"guide",code:"declined"});
  choose({op:"answer",text:"I stopped here. No login was verified."});
  const closedGuide = answers[answers.length-1];
  expect(closedGuide.status === "Completed" && !closedGuide.effect && closedGuide.summary === "I stopped here. No login was verified.",
    "cancelled guides retain the assistant reply without suggesting a retry");
  const previewIcon = '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="10" fill="#fff"/></svg>';
  const branded = {...manifest,icon:"icon.svg",starter:"Inspect my workspace.",starterZh:"查看工作区。"};
  delete branded.actions;
  const packaged = {[bundle+"skill.json"]:JSON.stringify(branded),[bundle+"icon.svg"]:previewIcon};
  const brandedInfo = worker.skillCatalog({...files,...packaged})[0];
  const pixelSpec = {...branded,icon:"icon.png",iconSampling:"nearest"};
  const pixelPackage = {[bundle+"skill.json"]:JSON.stringify(pixelSpec),[bundle+"icon.png"]:"base64:iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAADklEQVR4nGMQVDJmAGEAA8EAzSvquIYAAAAASUVORK5CYII="};
  expect(worker.skillCatalog({...files,...pixelPackage})[0].id==="demo" &&
    !JSON.stringify(worker.skillCatalog({...files,...pixelPackage})).includes("base64:") &&
    rejects({...pixelPackage,[bundle+"skill.json"]:JSON.stringify({...pixelSpec,iconSampling:"unknown"})}) &&
    rejects({...pixelPackage,[bundle+"icon.png"]:previewIcon}),"static PNG stays outside tools and agent context");

  expect(brandedInfo.id === "demo" && !brandedInfo.actions.length &&
    !JSON.stringify(brandedInfo).includes("<svg") && !JSON.stringify(brandedInfo).includes(branded.starter),
    "an optional icon and composer suggestion stay outside the model catalog");
  expect(rejects({...packaged,[bundle+"skill.json"]:JSON.stringify({...branded,icon:"../git/icon.svg"})}) &&
    rejects({...packaged,[bundle+"skill.json"]:JSON.stringify({...branded,icon:"https://example.org/icon.svg"})}) &&
    rejects({...packaged,[bundle+"icon.svg"]:previewIcon.replace("24 24","24 48")}) &&
    rejects({...packaged,[bundle+"icon.svg"]:previewIcon.replace("</svg>","<script/></svg>")}),
    "skill icons are local static assets only");
  expect(rejects({...packaged,[bundle+"skill.json"]:JSON.stringify({...branded,scripts:{run:"icon.svg"}})}) &&
    rejects({...packaged,[bundle+"skill.json"]:JSON.stringify({...branded,tools:{raw:"icon.svg"}})}),
    "an SVG cannot be loaded as a JSON recipe");
  expect(rejects({[bundle+"skill.json"]:JSON.stringify({...manifest,actions:["publish"]})}) &&
    rejects({"application/skills/web/skill.json":JSON.stringify({schema:1,id:"web",name:"Web",
      version:"1.0.0",description:"Browser",actions:["publish"]})}),
    "packages cannot register another namespace's host operations");
  const other = "application/skills/other/";
  expect(rejects({[other+"skill.json"]:JSON.stringify({schema:1,id:"other",name:"Other",version:"1.0.0",
    description:"A separate package",actions:[],sources:{[toolPath]:"payload.json"}}),
    [other+"payload.json"]:files[bundle+"count.json"]}),
    "two packages cannot own the same injection path");
  const demoGuide = "Use report to count the selected text.";
  state.skills.push({id:"demo",version:"1.0.0",actions:["publish"],tools:["count"],scripts:["report"],agentGuide:demoGuide,
    icon:previewIcon,source:"private-source-marker",starter:"private-starter-marker"});
  const priorEffects = skillCalls.length;
  start("Which skills are available?");
  expect(registered("demo","report") && registered("demo","count") && !registered("deleted") &&

    !receipt().includes("private-source-marker") && !receipt().includes("private-starter-marker") &&
    !receipt().includes("<svg") && skillCalls.length === priorEffects,
    "project entries are registered without dispatch or private assets");
  expect(!JSON.stringify(latestRequest.extensions).includes(demoGuide) && !JSON.stringify(latestRequest.extensions).includes("private-source-marker"), "public guides are loaded only on demand");

  choose({...demo,action:"publish"});
  choose({...demo,action:"run",name:"report",args:{text:"demo"},scope:"draft"});
  expect(skillCalls.length === priorEffects && receipt().includes('"counted":4'),
    "package scripts cannot grant native access");
  const scopeCheckpoint = last().checkpoint;
  restart("Which skills are available?",scopeCheckpoint);
  expect(current().skills.some(x=>x.id==="web"),"resume reloads the current catalog");

  state.skills = state.skills.filter(item => item.id !== "web");
  choose({op:"state"});
  expect(!current().skills.some(x=>x.id==="web"),"removed skills do not retain grants");

  state.project = {id:"counter",type:"android",revision:"saved",files:[path]};
  start("Which skill is available here?");
  expect(registered("git") && skillCalls.length===priorEffects,
    "project chats register scoped actions without running them");
  delete state.project;
  start("Hello");
  expect(!registered("web") && !latestRequest.extensions?.some(row=>row.guides) && skillCalls.length===priorEffects,
    "fresh chats do not inherit withdrawn actions or inline guides");
  const tiny = {id:"mini",name:"Transform",description:"Text helper",schema:2,hostApi:1,
    version:"1.0.0",runtime:"runtime",requires:["model.text"]};
  const mini = "application/skills/mini/";
  const pack = item => ({[mini+"skill.json"]:JSON.stringify(item)});
  const transform = {id:"polish",target:"text",on:["selection","draft","message"],
    service:"model.text",label:"Polish",prompt:"instructions.json"};
  const promptFile = {[mini+"instructions.json"]:JSON.stringify({instruction:"Secret prompt fixture."})};
  const plugin = {...tiny,extensions:[transform]};
  const textApp = worker.skillCatalog({...pack(plugin),...promptFile})[0];
  const notes = [1,2,3,4].map(n => ({...tiny,id:"notes"+n,agentGuide:"App "+n+".".repeat(850)+" End "+n}));
  state.skills = notes;
  start("Which notes apply?");
  const whole = !latestRequest.extensions.some(row => row.guides || row.skill);
  choose({op:"skill",action:"describe",namespace:notes[3].id});
  expect(whole && receipt().includes(notes[3].agentGuide) && skillCalls.length === priorEffects &&
    !worker.skillCatalog(pack({...tiny,agentGuide:notes[0].agentGuide}))[0].entries.length && !textApp.actions.length &&
    textApp.extensions[0].on.length === 3 && !JSON.stringify(textApp).includes("Secret prompt"),
    "a text app reuses host services without its own tool, page or agent");
  expect(rejects({"application/skills/constructor/skill.json":JSON.stringify({...tiny,id:"constructor"})}) &&
    rejects(pack(plugin)) && rejects({...pack({...plugin,requires:[]}),...promptFile}) &&
    rejects({...pack({...plugin,extensions:[{...transform,prompt:"../instructions.json"}]}),...promptFile}) &&
    rejects({...pack({...plugin,extensions:[transform,transform]}),...promptFile}) &&
    rejects({...pack({...plugin,extensions:[{...transform,on:["credential"]}]}),...promptFile}),
    "extensions require local prompts, declared services and semantic text surfaces");
  const compiled = {...tiny,runtime:"compiled",nativeEntry:"MiniApp",actions:["annotate"],
    actionSpecs:{annotate:{...write,fields:["title"],required:["title"]}}};
  const moduleFile = {[mini+"native/MiniApp.kt"]:"package app.vivy.android"};
  const tabActions="status open tabs switch close navigate snapshot read find click fill select press scroll wait screenshot guide".split(" ");
  const tabSpec={...compiled,actions:tabActions,actionSpecs:Object.fromEntries(tabActions.map(k=>[k,read]))};
  expect(worker.skillCatalog({...pack(tabSpec),...moduleFile})[0].actions.length===17,
    "browser-sized compiled modules retain all declared actions");
  state.skills=[hosted("web","Browser",{click:{...write,effect:"externalWrite",fields:["ref","revision"],
    required:["ref","revision"],evidence:"receipt",expected:["dispatched"],proof:"event",outputs:{event:"id",verified:"boolean"}}})];
  start("Click the selected element");
  const clickPage={op:"skill",namespace:"web",action:"click",ref:"e2",revision:"test-view",commit:true,allow:"https://example.org"};
  choose(clickPage);
  const sentClick=skillCalls[skillCalls.length-1];
  expect(sentClick.action==="click" && sentClick.effectId && !("commit" in sentClick) && !("allow" in sentClick),
    "web callers cannot grant themselves site access or send a confirmed action");
  emit("skill",{ok:false,namespace:"web",action:"click",code:"unconfirmed"});
  const afterClick=skillCalls.length;
  choose(clickPage);
  expect(skillCalls.length===afterClick,"uncertain browser event cannot replay the same page reference");
  expect(worker.skillCatalog({...pack(compiled),...moduleFile})[0].actions[0] === "annotate" &&
    rejects({...pack(tiny),...moduleFile}) && rejects(pack({...compiled,actionSpecs:{}})) &&
    rejects(pack({...compiled,actionSpecs:{annotate:{...write,fields:["password"]}}})) &&
    rejects(pack({...compiled,actionSpecs:{annotate:{...write,effect:"externalWrite"}}})),
    "only compiled modules may bind declared action contracts with valid effects");
  state.skills = [hosted("notebook","Use this app for notes.",{annotate:{
    ...compiled.actionSpecs.annotate,outputs:{pages:"count"}}})];
  const annotate = {op:"skill",namespace:"notebook",action:"annotate"};
  start("Add a note");
  const countNative = skillCalls.length;
  choose(annotate);
  const privateMarker = "omitted-test-field";
  choose({...annotate,title:"Demo",privateKey:privateMarker});
  const sentNative = skillCalls.slice(-1)[0];
  const started = requestCount;
  const reply = {ok:true,namespace:"notebook",action:"annotate",pages:4,token:privateMarker};
  emit("skill",{...reply,callId:"call-old"});
  expect(skillCalls.length === countNative+1 && sentNative.title === "Demo" &&
    !("privateKey" in sentNative) && requestCount === started,
    "generic actions enforce declared inputs and reject a stale call ID");
  emit("skill",{...reply,callId:"call-new"});
  expect(requestCount === started+1 && receipt().includes('"pages":4') &&
    !JSON.stringify(last()).includes(privateMarker),"active action results expose only declared receipt fields");
  activeAssets = Object.fromEntries(Object.entries(files).filter(([key]) => key.startsWith(bundle)));
  files[bundle+"count.json"] = "invalid draft";
  state.skills = [{id:"demo",version:"1.0.0",actions:[],scripts:["report"]}];
  state.project = {id:"counter",type:"android",revision:"saved",files:[path]};
  start("Run the installed report");
  choose({...demo,action:"run",name:"report",args:{text:"pinned"}});
  expect(receipt().includes('"counted":6') && !receipt().includes("invalid draft") &&
    !foreignCommands, "app tools run from the active package in a selected workspace");
  delete state.project;
  state.skills = [hosted("archive","",{
    save:{...write,effect:"externalWrite",evidence:"receipt",expected:["saved"],proof:"revision",
      outputs:{revision:"revision",verified:"boolean"}}})];
  start("Save an archive");
  choose({op:"skill",namespace:"archive",action:"save"});
  emit("skill",{ok:true,namespace:"archive",action:"save",status:"saved",revision:commitId});
  expect(last().checkpoint.turn.uncertain.includes(keyOf(skillCalls.slice(-1)[0])),
    "a write without verified evidence remains uncertain");
  const externalAction = {...write,effect:"externalWrite",evidence:"receipt",expected:["done"],
    proof:"receipt",outputs:{receipt:"id",verified:"boolean"}};
  state.skills = [hosted("service","",{first:externalAction,second:externalAction,third:externalAction})];
  start("Perform three services");
  const op = {op:"skill",namespace:"service"};
  for (const action of ["first","second"]) {
    choose({...op,action});
    emit("skill",{...op,action,ok:false,code:"unconfirmed"});
  }
  const beforeReplay = skillCalls.length;
  choose({...op,action:"first"});
  expect(skillCalls.length === beforeReplay && last().checkpoint.turn.uncertain.includes(keyOf(skillCalls[beforeReplay-2])) &&
    last().checkpoint.turn.uncertain.includes(keyOf(skillCalls[beforeReplay-1])),
    "unconfirmed actions remain independent across one turn");
  choose({...op,action:"third"});
  emit("skill",{...op,action:"third",ok:true,status:"done",receipt:"ticket_7",verified:true});
  expect(last().checkpoint.turn.skillReceipts[keyOf(skillCalls[beforeReplay])]?.receipt === "ticket_7",
    "external writes can use opaque receipts from arbitrary apps");
  // A previously unknown service exposes resources, structured reads and writes.
  const mutate = {...externalAction,fields:["method","path","body","pick"],required:["method","path"],
    format:{body:"json",method:"upper"},identity:["method","path","body"],
    outputs:{...externalAction.outputs,data:"data",http:"count"}};
  const query = {...read,fields:["path"],required:["path"],outputs:{http:"count",data:"data"}};
  state.skills = [{...hosted("archive","", {query,mutate}),resources:{reference:"Available objects"}}];
  const archive = {op:"skill",namespace:"archive"};
  state.project = {id:"counter",type:"android",revision:"saved",files:[path]};
  state.target = {path:"/counter",root:"",id:"counter",revision:"saved",name:"Fixture Workspace"};
  start("Read the reference");
  choose({...archive,action:"resource",name:"reference"});
  const found = receipt().includes("Long text from the installed app");
  choose({...archive,action:"resource",name:"missing"});
  expect(found && resourceCalls.length === 1 && !foreignCommands &&
    current().target.name==="Fixture Workspace","project reads only declared resources of active apps");
  choose({...archive,action:"describe",name:"mutate"});
  expect(current().target.name==="Fixture Workspace" && receipt().includes('"body":"json"'),
    "workspace target and action contracts stay scoped");
  delete state.project;
  delete state.target;
  const lookup = {...archive,action:"query",path:"items"};
  const command = {...archive,action:"mutate",method:"post",body:{name:"private-fixture-value",count:3}};
  const ack = {...archive,action:"mutate",ok:true,status:"done",verified:true,receipt:"ticket"};
  const rows = {...archive,action:"query",ok:true,http:200};
  const begin = skillCalls.length;
  start("Update both items");
  choose(lookup);
  emit("skill",{...rows,data:{items:["one","two"],token:privateMarker}});
  const targets = observation().data.items;
  const a = {...command,path:targets[0]};
  const b = {...command,path:targets[1]};
  choose(a);
  emit("skill",{...ack,http:201,data:{title:"fixture-result"}});
  const firstRequest = skillCalls[begin+1];
  expect(firstRequest.method === "POST" && firstRequest.body.count === 3 &&
    observation().data.title === "fixture-result" && !receipt().includes(privateMarker) &&
    !/private-fixture-value|fixture-result/.test(JSON.stringify(last().checkpoint)),
    "structured results feed later operations but stay outside checkpoints");
  restart("Update both items",last().checkpoint,{interruptedOp:keyOf(firstRequest)});
  choose({...a,method:"POST",body:JSON.stringify({count:3,name:"private-fixture-value"}),pick:"name"});
  choose(b);
  emit("skill",ack);
  expect(skillCalls.length === begin+3 && skillCalls[begin+2].path === "two" &&
    last().checkpoint.turn.completed.length === 2,
    "reordered JSON and output filters cannot replay writes to the same target");
  choose({...b,body:[1,2]});
  emit("skill",ack);
  expect(last().checkpoint.turn.completed.length === 3,
    "a changed payload is a distinct write even on the same target");
  const countAfter = skillCalls.length;
  restart("Continue",undefined,{interruptedOp:keyOf(firstRequest)});
  choose(a);
  choose(b);
  emit("skill",{...ack,ok:false,code:"unconfirmed",http:503,data:{cause:"offline-fixture"}});
  expect(skillCalls.length === countAfter+1 && observation().http === 503 &&
    observation().data.cause === "offline-fixture" &&
    last().checkpoint.turn.uncertain.length === 2 &&
    !JSON.stringify(last().checkpoint).includes("offline-fixture"),
    "uncertain writes are scoped by target and preserve safe live diagnostics");
  for (let version = 1; version <= 4; version++) {
    choose(lookup);
    emit("skill",{...rows,data:[version]});
  }
  expect(skillCalls.length === countAfter+5 && observation().data[0] === 4,
    "repeated reads observe changing state without a per-action retry cap");
  start("Try a request");
  choose(a);
  emit("skill",{...ack,ok:false,code:"declined"});
  choose(a);
  choose(lookup);
  emit("skill",{...rows,data:[]});
  expect(skillCalls.length === countAfter+7 && observation().http === 200,
    "after cancellation inspection remains available without replaying a write");
  const old = last().checkpoint;
  old.turn = {completed:["skill.archive.mutate"]};
  restart("Recover a legacy turn",old);
  choose(b);
  choose(lookup);
  emit("skill",{...rows,data:[]});
  choose({op:"answer",text:"Read only"});
  expect(skillCalls.length === countAfter+8 && !answers[answers.length-1].effect,
    "legacy write receipts remain protected and reads never claim a change");
  start("新增两个远端标签并检查");
  const beforeReadback = answers.length;
  choose({...command,path:"labels"});
  emit("skill",{...ack,ok:false,code:"unconfirmed",http:503});
  choose({...lookup,path:"elsewhere"});
  emit("skill",{...rows,data:[{name:"other"}]});
  const stillEditing = last().checkpoint.work.active;
  choose({...lookup,path:"labels?page=1"});
  emit("skill",{...rows,data:[{name:"first"},{name:"second"}]});
  const observed = last().checkpoint;
  choose({op:"answer",text:"Both labels are present. The write response was uncertain."});
  expect(!stillEditing && observed.turn.uncertain.length === 1 && answers.length === beforeReadback + 1 &&
    !answers[beforeReadback].effect && !answers[beforeReadback].propose,
    "a readback cannot confirm an uncertain write");
  // An uninstalled draft cannot silently substitute for a missing resource.
  files[mini+"skill.json"] = JSON.stringify({...tiny,resources:{manual:"manual.json"}});
  files[mini+"manual.json"] = JSON.stringify({description:"Handbook",entries:[
    {title:"Window",text:"DRAFT_SAMPLE_1"},{title:"Capacity",text:"DRAFT_SAMPLE_2"}]});
  const manual = {op:"skill",namespace:"mini",action:"resource",name:"manual"};
  start("Inspect the installed handbook");
  choose(manual);
  const missing = !receipt().includes("DRAFT_SAMPLE") && observation().ok === false;
  choose({...manual,scope:"draft",query:"capacity"});
  expect(missing && resourceCalls.length === 1 && observation().entries.length === 1 &&
    observation().entries[0].text === "DRAFT_SAMPLE_2",
    "uninstalled resources require explicit draft scope and support lookup");
  state.target = {id:"host",path:"/host/application/behavior",root:"application/behavior/",
    name:"Behavior",revision:"draft1"};
  start("Implement a greeting");
  choose({op:"capabilities",paths:[native,fixture]});
  const row = observation().files;
  const task = {op:"plan",steps:["Edit","Check"],acceptance:["Greeting"]};
  choose({...task,targets:["application/behavior2/update.js"]});
  const rejected = observation().ok === false;
  choose({...task,targets:[fixture]});
  expect(!row[0].editable && row[1].editable && rejected &&
    last().checkpoint.work.targets[0] === fixture,
    "working directory filters edit targets without hiding dependencies");
  const inFolder = last().checkpoint;
  const visibleTarget = current().target.path===state.target.path;
  const beforeFolder = answers.length;
  state.target.revision = "draft2";
  restart("Implement a greeting",inFolder);
  const samePath = answers.length === beforeFolder && current().target.revision==="draft2";
  state.target = {...state.target,path:"/host/android",root:"android/"};
  restart("Implement a greeting",inFolder);
  expect(visibleTarget && samePath && answers.length === beforeFolder+1 &&
    answers[beforeFolder].status === "Paused",
    "recovery pins directory while accepting newer revisions");
  state.fullAccess = true;
  state.delivery = {target,source:"current",canBuildCurrent:true};
  start("Read public pages " + "x".repeat(1000));
  let liveMode = true;
  for (const mode of [false,true,false,true]) {
    const step = last().step;
    choose({op:"knowledge",action:"read",url:"https://example.org/" + step});
    state.fullAccess = mode;
    emit("knowledge",{ok:true,text:"Page " + step + "x".repeat(1600)});
    liveMode &&= last().step===step+1 && current().fullAccess===mode && current().target.path===state.target.path;

  }
  expect(liveMode,"access changes do not restore stale grants");
  // A late task with fresh observations can run past the former wall clock
  // and decision count. Different requests returning A/B/A/B must still stop.
  state.idleWindow = state.decisionLimit = 30;
  state.secondsLeft = 0;
  start("Read and compare the requested public pages");
  const observePage = (index, text) => {
    choose({op:"knowledge",action:"read",url:"https://example.org/" + index});
    emit("knowledge",{ok:true,text});
  };
  for (let i=1; i<=35; i++) observePage(i, "Observation " + i);
  const activeBudget = last().checkpoint.budget;
  expect(last().step === 36 && activeBudget.progressStep === 35 && activeBudget.limit === 65 &&
    !receipt().includes("Time left:") && !receipt().includes("Decisions left"),
    "new evidence sustains long tasks without a clock or a fixed default cap");
  const beforeStall = answers.length;
  for (let i=36; i<=65; i++) observePage(i, "Observation " + (i % 2 + 1));
  expect(answers.length === beforeStall+1 && answers[beforeStall].status === "Paused" &&
    answers[beforeStall].checkpoint?.stop?.cause === "stalled" && last().step === 65,
    "alternating duplicate observations exhaust the inactivity window");
  delete state.secondsLeft;
  delete state.idleWindow;
  state.decisionLimit = 6;
  start("Read the requested public pages with a fixed ceiling");
  for (let i=1; i<=6; i++) observePage(i, "Page " + i);
  expect(last().step === 6 && answers[beforeStall+1]?.checkpoint?.stop?.cause === "budget",
    "explicit decision limits cannot be renewed");
  delete state.target;
  delete state.delivery;
  state.decisionLimit = 20;
  const questionCount = answers.length;
  const activityMarker = "Public progress 42";
  const beforeTools = skillCalls.length;
  start("Check the implementation");
  choose({op:"clarify",text:"Can I inspect the files?"});
  expect(answers.length===questionCount+1 && answers[questionCount].status==="Waiting" &&
    skillCalls.length === beforeTools, "clarification ends without any tool");
  start("Read the files");
  choose({op:"read",paths:[fixture,native,fixture],commentary:activityMarker});
  const group = observation().files;
  expect(group?.length === 2 && group[1].source === files[native] &&
    publicNotes.includes(activityMarker) && !JSON.stringify(last()).includes(activityMarker),
    "grouped reads report progress without copying commentary into context");
  choose({op:"read",path:native});
  expect(observation().path===native && !("prompt" in last()) && last().checkpoint.receipts.some(x=>x.op==="read"),
    "worker returns observations without a second prompt");
  choose({op:"clarify",reason:"approval",missingDecision:"Publish outside the workspace",text:"Publish?"});
  expect(answers.length === questionCount+2 && answers[questionCount+1].status === "Waiting" &&
    skillCalls.length === beforeTools, "an explicit approval boundary still waits");
  emit("start",{steps:0,profile:state.provider,messages:[],requirement:"dev",
    dialogue:{goal:"Inspect a branch",question:"Which branch?"}});
  choose({op:"clarify",reason:"input",missingDecision:"Branch",text:"Which branch?"});
  expect(answers.length===questionCount+3 && answers[questionCount+2].summary==="Which branch?",
    "clarification is not rewritten by the host");
  start("Inspect the installed handbook");
  choose({op:"blocked",reason:"No tools available."});
  expect(answers[questionCount+3].summary==="No tools available." && skillCalls.length===beforeTools,
    "no implicit discovery after terminal reply");
  state.project = {id:"counter",type:"android",revision:"base",files:[path]};
  start("Only inspect the project");
  choose({op:"project",action:"read",paths:[path,path]});
  expect(observation().files?.[0]?.body === counter && !foreignCommands,
    "project bulk reads stay inside the bound revision");
  choose({op:"project",action:"clarify",text:"May I read the next page?"});
  expect(answers[questionCount+4].summary==="May I read the next page?",
    "nested project questions preserve the original text");
  delete state.project;
  start("Inspect native access");
  choose({op:"capabilities",paths:["application/skills/sandbox/native/New.java"]});
  expect(observation().nativeAccess?.["application/skills/sandbox"]?.Engine[0] === "Owner.java" &&
    !receipt().includes("not for the probe"),
    "native planning exposes declared owners without the entire manifest");
  changes.length = 0;
  const beforeChat=answers.length;
  start("What capabilities are available in this workspace?");
  choose({op:"goal",kind:"action",goal:"Explain available operations"});
  choose({op:"answer",text:"Read and inspect the selected project."});
  expect(answers.length===beforeChat+1 && answers[answers.length-1].status==="Completed" &&
    !answers[answers.length-1].effect, "conversation ends once without an execution receipt");
  files[native] = Array.from({length:1000},(_,i) => "test line " + (i+1) + " 😀").join("\n");
  start("Inspect a long file");
  choose({op:"read",path:native});
  const page = JSON.parse(last().observation);
  choose({op:"read",...page.next});
  const more = JSON.parse(last().observation);
  expect(page.partial && page.next.start===page.end+1 && page.missing[1]===1000 &&
    more.start===page.next.start && more.source.startsWith("test line "+more.start+" ") &&
    last().checkpoint.receipts.slice(-1)[0].start===more.start,
    "source pages preserve line boundaries and resume cursors");
  start("Inspect multiple files");
  for (let i=0; i<4; i++) choose({op:"read",path:"android/kernel/Missing"+i+".java"});
  choose({op:"read",path:native,start:2,end:4});
  expect(JSON.parse(last().observation).source===files[native].split("\n").slice(1,4).join("\n"),
    "distinct tool failures leave the next correction available");
  const priorPause = answers.length;
  choose({op:"read",path:native,start:5,end:7});
  choose({op:"read",path:native,start:2,end:4});
  const duplicatePage = JSON.parse(last().observation);
  choose({op:"read",path:native,start:5,end:7});
  expect(duplicatePage.unchanged && duplicatePage.previousStep===5 && answers.length===priorPause+1 &&
      answers[priorPause].checkpoint?.stop?.cause==="repeated",
    "alternating reads report prior evidence and stop when nothing changes");
  state.skills = [{id:"git",actions:["remove_change"],actionSpecs:{remove_change:{
    effect:"localWrite",fields:["name","version","purpose"],description:"Revalidate a removal",outputs:{data:"data"}
  }}}];
  state.delivery = {target,source:"current",canBuildCurrent:true};
  state.target = {id:"/vivy",path:"/vivy",root:""};
  state.fullAccess = true;
  changes.push(native);
  const priorDeliveries=deliveries.length;
  const repeat={op:"skill",namespace:"git",action:"remove_change",name:"Layout",version:"2",purpose:"install"};
  const install={op:"install_update",expected:{sourceOnly:true}};
  start("Install the draft we just reviewed");
  const offered=last().extensions.some(row=>row.skill==="git" && row.action==="remove_change");
  choose(install);
  const denied=deliveries.length===priorDeliveries;
  choose(repeat);
  emit("skill",{namespace:"git",action:"remove_change",ok:true,data:{installed:false}});
  choose(install);
  expect(offered && denied && deliveries.length===priorDeliveries,
    "a saved draft or idempotent Git result alone cannot initiate installation");
  start("Install that exact removal");
  choose(repeat);
  emit("skill",{namespace:"git",action:"remove_change",ok:true,sourceRevalidated:true,
    data:{revalidated:true,installed:false}});
  choose(install);
  const revalidated=skillCalls[skillCalls.length-1].purpose==="install" && deliveries.length===priorDeliveries+1 &&
    deliveries[priorDeliveries].source==="draft" && deliveries[priorDeliveries].install;
  state.delivery.installSnapshot=true;
  start("Install the saved draft without editing it again");
  choose(install);
  if (deliveries.length!==priorDeliveries+2 || deliveries.at(-1).source!=="draft" ||
      !deliveries.at(-1).install || !deliveries.at(-1).expected.sourceOnly)
    throw Error("A pinned saved draft must install without another edit");
  emit("deliveryFailure",{draftFailed:true,installerInvoked:false,compilerTimeout:true,retrySameDraft:true});
  choose(install);
  if (deliveries.length!==priorDeliveries+3 || !deliveries.at(-1).install)
    throw Error("An interrupted compiler may resume the identical pinned draft");
  expect(revalidated,"revalidated Git composition uses the existing draft installation route");
  return JSON.stringify({passed:true, cases});
}

function testCandidateAgent(action) {
  if (!session.state.localPrograms) throw Error("Isolated agent replay unavailable on this device.");
  session.pendingAction = action;
  call("program", {program: String(replayCandidate), workerReplay:true});
  return waiting;
}

function agentTested(payload) {
  const result = JSON.parse(payload);
  const required = JSON.parse(readSource("application/intelligence/replay.json"));
  if (!Array.isArray(required) || !required.length || !result || result.passed !== true || !Array.isArray(result.cases) ||
      JSON.stringify(result.cases) !== JSON.stringify(required) || !result.cases.every(c => typeof c === "string" && c.length <= 80))
    throw Error("Invalid agent replay result.");
  // Never treat a replay result as an edit or as permission to publish.
  return next({tool:"agent_test", passed:true, cases:result.cases, revision:session.revision,
    scope:"Synthetic agent actions in a disposable isolate. Real model behavior and UI not tested."});
}
