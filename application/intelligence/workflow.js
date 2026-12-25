// A direct implementation request can target a capability that has no
// existing module or vocabulary. This selects a first step, not approval.
function intentClauses(text) {
  const separator = /[，。；！？,;!?\n]|然后|接着|并且|并(?=修|改|开发|实现|添加|补)|\b(?:and then|then|and)\s+/i;
  const prefix = /^(?:请你?|帮我|给我|麻烦你?|你来|现在|立即|直接|先|再|我(?:需要|希望|想让|想要|想)你?|(?:please|help me|(?:can|could|would) you|i (?:want|need) you to)\s+)+/i;
  return String(text || "").split(separator).map(part => {
    const clause = part.trim().replace(prefix, "").trim();
    // A polite request can end with a question mark. Require an actual
    // change and object, leaving capability and design questions intact.
    const request = /^(?:你)?(?:能不能|可不可以|可以|能否|能|可否)(?:帮我|给我|为我)?(.+?)吗?$/.exec(clause);
    if (!request || /(?:方案|思路|可行|难度|需要什么|如何|怎么|是否|要多久|举例|哪些|什么|代价)/.test(clause))
      return clause;
    return /^(?:(?:把|将).+(?:变更为|改成|改为)|变更为|改成|改为|实现|开发|修复|添加|新增|重构|优化|完善|调整|改进|修改).+/.test(request[1])
      ? request[1] : clause;
  }).filter(Boolean);
}

const projectSubject = /智能体|代理逻辑|提示词|沙盒|运行时|验证器|工具调用|工具链|工程规范|分支|界面|功能|页面|布局|按钮|组件|应用|软件|代码|样式|控件|菜单|入口|对话框|模块|面板|会话|输入框|项目|系统|架构|调度器|上下文|编译器|接口|\b(?:vivy|agent|workspace|runtime|sandbox|tool|contract|verifier|prompt|linter|app|screen|button|feature|ui|interface|layout|panel|menu|component|code|toolbar|page|view|composer|dialog|drawer|control|module|project|context|scheduler|compiler|protocol|api)s?\b/i;

// Compatibility with hosts predating delivery.installExcluded.
function excludesInstallation(text) {
  return text.split(/[，,。；;!！.\n]/).some(part =>
    /^(?:请)?(?:不要安装|别安装|不安装|仅导出|只导出|only export|export only|do not install|don['’]t install)$/i.test(part.trim()));
}

function inspectionOnly(text, explicit = false) {
  if (!String(text || "").replace(/[\s?？!！…。.,，~～]/g, "")) return true;
  const parts = intentClauses(text);
  const stop = /^(?:取消(?:任务|修改|安装|更新|编译|构建|同步)?|算了|停止|停下|结束|暂停|(?:不|不用|不需要|不要|别)(?:继续|做|执行|操作)?了?|no|cancel(?: (?:it|this|the task|the build))?|stop|never mind|nevermind)(?:吧|[. ])*$/i;
  const declined = /^(?:(?:暂时)?(?:不要|别|不用|不需要|不)(?:再|继续|给我|自动)?(?:编译|重编译|打包|构建|安装|覆盖|更新|同步|部署|继续|执行|操作)|(?:do not|don['’]t|never) (?:build|compile|install|deploy|sync|update|proceed|continue)\b)/i;
  if (parts.length && parts.every(part => declined.test(part))) return true;
  const restricted = /(?:不要|不需要|不用|暂时不|别|不)(?:再|直接|做任何)?(?:修改|改|实现|动|开发|写代码|编辑|执行)|只(?:需要)?(?:讨论|分析|解释|回答|检查|测试|给方案|读)|\b(?:do not|don['’]t|never) (?:edit|change|modify|implement|write|touch)|\b(?:read[- ]only|no (?:edits|changes)|just (?:explain|check|discuss))\b/i;
  const inquiry = /(?:改|做|变|加|调整|更新|修复|实现|修改|影响)(?:动|变)?了(?:些)?(?:什么|啥|哪些|哪几|哪里|哪儿)|(?:能|可以|应该|要|该|如何|怎么)(?:在.{0,16})?(?:测试|验证|体验|预览|试用)(?:什么|啥|哪些|哪几|哪里|哪儿|$)|(?:有哪些|有什么)(?:改动|变化|更新|功能|区别)|(?:怎么|如何)(?:测|用|验|看|体验)|^(?:如果|假如|为啥|为什么|如何|怎么|解释|介绍|讨论|分析|什么|说说|告诉我|是否|有没有|是不是|检查|验证|测试|运行测试|跑一遍|看一下|看看为什么|知道为什么|(?:why|how|what|which|where|when|does|is|are|explain|describe|discuss|analyze|verify|check|test|audit|run tests|tell me|can (?:it|vivy|this|the app))\b)|\bwant to discuss\b|能否|是否|能不能|可不可以|需要什么|会怎样|怎么样|吗$/i;
  const directive = /^(?:仅|只)?(?:修复|修好|修改|改|变更为|实现|开发|添加|加上|补上|调整|重构|完善|优化|把.+改|重新?编译|编译|打包|安装|覆盖|同步|(?:fix|repair|implement|develop|add|update|change|refactor|build|rebuild|compile|install|sync)\b)/i;
  // An explicit refusal of edits overrides an earlier instruction. In
  // "inspect, then fix" the second clause independently asks for work.
  if (parts.some(part => stop.test(part) ||
      /^(?:我?只(?:想|需要|是)?(?:讨论|分析|解释|回答|检查|看方案|给方案|读)|(?:暂时)?(?:不要|别|不用|不需要)(?:再|做任何)?(?:修改|改动?|实现|写代码|开发|执行)(?:任何东西|任何文件|代码|项目)?$|(?:just|only) (?:discuss|explain|analyze)\b|(?:do not|don['’]t|never) (?:edit|modify|implement|change|touch)(?: (?:anything|code|files))?$)/i.test(part)))
    return true;
  const last = parts.slice(-1)[0] || "";
  if (restricted.test(last) &&
      /(?:不改|不修改|不要改动?|别动|代码|源码|项目|文件|任何东西|只读|只讨论|只检查|只回答|no (?:edits|changes)|(?:do not|don['’]t) (?:change|edit)(?: (?:anything|code))?)$/i.test(last)) return true;
  if (explicit) return parts.some(part =>
    /^(?:inspect only|read only|do not (?:edit|change|modify|write|implement)\b|don['’]t (?:edit|change|modify|write|implement)\b)/i.test(part));
  return parts.some(part => inquiry.test(part) || restricted.test(part)) &&
    !parts.some(part => directive.test(part) && !inquiry.test(part) && !restricted.test(part));
}

function implementationRequest(text) {
  if (!text || inspectionOnly(text)) return false;
  const direct = /^(?:实现|开发|修复|修好|重构|新增|增加|接入|集成|添加|加上|补上|改造|(?:implement|develop|fix|repair|refactor|integrate|add|redesign)\b)/i;
  const revision = /^(?:修改|重做|调整|变更为|改|优化|完善|补上|删掉|隐藏|加个|加一个|(?:improve|change|update|remove|create|move)\b)/i;
  // Content requests and existing provider settings need no source edit.
  return intentClauses(text).some(part => {
    if (/^(?:把|将|切换|修改|调整|设置|更新|改|(?:set|change|update|switch|select)\b).{0,32}(?:模型|服务商|版本|\b(?:models?|provider|version)\b)/i.test(part) &&
        !/(?:逻辑|功能|界面|入口|支持|代码|\b(?:logic|support|feature|ui|code)\b)/i.test(part)) return false;
    if (/^(?:add\s+(?:\d+|one|two|three)\s*$|build\s+\d+\b)/i.test(part) ||
        !projectSubject.test(part) && /文案|文章|段落|句子|邮件|作文|简历|梦想|\b(?:grammar|essay|email|paragraph|letter|resume|numbers?)\b/i.test(part)) return false;
    return direct.test(part) ||
      /^(?:把|将|给|为|仅|只).*(?:实现|开发|改成|改为|修改|重构|修好|加个|添加|增加|新增|加上|移除)/.test(part) ||
      revision.test(part) && (projectSubject.test(part) || /^(?:变更为|改为|改成)/.test(part) && projectSubject.test(text));
  });
}

// A proposal is a reference to the immediately preceding visible answer.
// Do not interpret hidden model metadata or a quoted transcript as a goal.
function visibleProposal(answer, proposal) {
  const plain = answer.text.replace(/^[ \t]*>.*$/gm, "")
    .replace(/```[\s\S]*?(?:```|$)/g, "").replace(/\[([^\]\n]+)\]\([^)]*\)/g, "$1")
    .replace(/[*`#]/g, "");
  const compact = text => text.replace(/[\s*`#]/g, "").toLowerCase();
  if (proposal && (proposal.seq == null || proposal.seq === answer.seq) &&
      Array.isArray(proposal.steps) && proposal.steps.length <= 8) {
    const items = [proposal.goal, ...proposal.steps];
    const visible = compact(plain);
    if (items.every(s => typeof s === "string" && compact(s) && visible.includes(compact(s))))
      return { title: diagnostic(proposal.goal), steps: proposal.steps.map(diagnostic) };
  }
  // Older assistants only sent prose. Prefer the last explicit recommendation
  // and its adjacent list. Keep the source seq for details lost in compression.
  const lines = plain.split("\n").map(s => s.trim()).filter(Boolean);
  const marker = /我的建议|我建议|^建议|改进方案|解决方案|我可以|\b(?:I (?:recommend|suggest|can)|proposal|recommendations?|next steps|my plan)\b/i;
  const action = /扩展|增加|添加|完善|引入|改进|优化|修改|重构|修复|实现|接入|改为|\b(?:extend|add|improve|fix|introduce|refactor|implement|replace|change|update|support)\b/i;
  for (let i = lines.length - 1; i >= 0; i--) {
    if (!marker.test(lines[i])) continue;
    const steps = [];
    for (const row of lines.slice(i + 1, i + 9)) {
      const item = /^(?:[-+•]|\d{1,2}[.、)])\s*(.+)/.exec(row);
      if (!item) break;
      steps.push(diagnostic(item[1]));
    }
    const content = steps.length ? steps.join(" ") : lines[i];
    if (projectSubject.test(content) && action.test(content))
      return {title: steps.length ? "" : diagnostic(content), steps};
  }
}

function followUpIntent(request) {
  const text = request.replace(/[。.!！\s]+$/, "").replace(/^(?:嗯+|好[的吧]?|可以|ok(?:ay)?|yes)[,，\s]*/i, "");
  if (/^(?:现在)?(?:请|帮我)?(?:再试(?:试|一次|一下)?|重试)(?:呢|吧)?[?？]?$|^(?:please )?(?:retry|try again)(?: now)?[?？]?$/i.test(text))
    return "retry";
  const verb = text.replace(/^(?:那就?|就)?(?:请)?(?:这(?:一块儿?|个|部分))?(?:你来?|帮我)?(?:直接|现在|开始|负责)?/, "")
    .replace(/^按(?:照)?(?:你|上面|刚才|之前|这|该)?(?:说|提)?的?(?:建议|方案|计划)?/, "");
  if (/^(?:改进|完善|优化|实施|修改|改|做|落地|执行|实现|开发|照做|照着做)(?:它|这些|一下|起来)?吧?$/.test(verb))
    return "accept";
  const instruction = text.replace(/^please /i, "").replace(/^go ahead and /i, "");
  if (/^(?:go ahead|(?:implement|apply|make|do|fix|improve|proceed with)(?: (?:your|the|this|these|those|that|it|them|proposed|suggested|changes?|plans?|recommendations?|suggestions?|proposal|now)){0,5})$/i.test(instruction))
    return "accept";
}

function resolveFollowUp(start) {
  if (start.manual || start.checkpoint || start.dialogue || start.pending || start.unfinished) return;
  const request = (start.requirement || "").trim();
  if (request.length > 120 || inspectionOnly(request)) return;
  const intent = followUpIntent(request);
  if (!intent) return;
  const rows = start.messages || [];
  let i = rows.length - 1;
  // Host failure notices are filtered from the model transcript. A failed
  // attempt may leave a user row, followed by the same request again.
  while (i >= 0 && rows[i].role === "user" && rows[i].text.trim() === request) i--;
  const answer = rows[i];
  if (answer?.role !== "assistant" || typeof answer.text !== "string") return;
  const sourceSeq = answer.seq;
  if (intent === "retry") {
    const user = rows[i - 1];
    if (user?.role === "user" && implementationRequest(user.text) &&
        /未能|未完成|尚未|无法|受限|限制|失败|阻塞|未修改|没有修改|\b(?:failed|blocked|unavailable|unable|cannot|couldn't|could not)\b/i.test(answer.text))
      return {goal: user.text, sourceSeq, originSeq: user.seq};
    return;
  }
  const proposal = visibleProposal(answer, start.proposal);
  if (!proposal) return;
  const steps = proposal.steps.map(s => excerpt(s, 180));
  const goal = [proposal.title, ...steps].filter(Boolean).join(" · ");
  if (!goal) return;
  // Keep the earlier development request as background, never an approval
  // to mount an old draft or to automatically perform an external action.
  const origin = rows.slice(Math.max(0, i - 8), i).reverse()
    .find(m => m.role === "user" && implementationRequest(m.text));
  return {goal, steps, sourceSeq, originSeq: origin?.seq, origin: origin && diagnostic(origin.text)};
}

function editRequest(start) {
  const request = (start.requirement || "").trim();
  if (inspectionOnly(request)) return false;
  if (start.followUp || implementationRequest(request)) return true;
  const prior = start.dialogue?.goal || start.pending;
  const recent = (start.messages || []).filter(m => m.role === "user").slice(-3);
  if (/^(?:确认|继续|可以|照做|yes|go ahead|continue)[。.!！ ]*$/i.test(request))
    return implementationRequest(prior);
  const correction = /(?:仍然|还是|依旧|根本)(?:没|不|无法|未能|找不到)|看不见|不可见|没显示|看不到|无法使用|失效|不工作|still (?:missing|not working|can't see)/i;
  return correction.test(request) && (
    /功能|页面|按钮|组件|菜单|会话|输入框|\b(?:app|button|feature|screen|ui)\b/i.test(request) ||
    implementationRequest(prior) || recent.some(m => implementationRequest(m.text))
  );
}

function newWorkflow(start, saved) {
  const prior = saved?.work || start.dialogue?.work;
  // Carry development state across draft checkpoints. Non-edit operations
  // return through pendingGoal and must be selected anew by the model.
  const editing = prior?.active && !prior.outcome;
  const ref = start.followUp || (editing && prior.followUp);
  const active = !inspectionOnly(start.requirement) && (editing || editRequest(start));
  return {
    active: !!active,
    suggested: !!active && (!editing || prior.suggested === true),
    phase: active ? "inspect" : "respond",
    steps: prior?.steps || start.followUp?.steps || [],
    ...(ref ? {followUp: {sourceSeq: ref.sourceSeq, originSeq: ref.originSeq, origin: ref.origin}} : {}),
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
  work.suggested = false;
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
