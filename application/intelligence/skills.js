// Only the active host catalog grants dispatch. Avoid serializing app guides,
// validation details and rendering assets in every model state update.
function skillState(state) {
  if (!state || !("skills" in state)) return state;
  const list = values => Array.isArray(values) ? [...new Set(values.filter(skillName))] : [];
  const active = new Map();
  for (const row of Array.isArray(state.skills) ? state.skills : []) {
    const id = row?.id;
    if (!skillName(id) || active.has(id)) continue;
    const specs = Object.create(null);
    for (const action of list(row.actions))
      if (validSkillAction(action,row.actionSpecs?.[action])) specs[action] = row.actionSpecs[action];
    const item = {id,actions:Object.keys(specs)};
    Object.defineProperties(item,{
      specs:{value:specs},
      guide:{value:skillText(row.agentGuide,900) ? row.agentGuide : ""}
    });
    for (const key of ["version","name","description"])
      if (typeof row[key] === "string") item[key] = row[key].slice(0,320);
    for (const key of ["tools","scripts"])
      if (Array.isArray(row[key])) item[key] = list(row[key]).slice(0,16);
    if (skillPlain(row.resources)) item.resources = Object.fromEntries(
      Object.entries(row.resources).filter(([key,desc]) => skillName(key) && skillText(desc)).slice(0,32));
    active.set(id,item);
  }
  return {...state,skills:[...active.values()]};
}

function skillSpec(state,namespace,action) {
  return state?.skills?.find(s => s.id === namespace)?.specs?.[action];
}

function skillRead(state,key) {
  if (typeof key !== "string") return false;
  const [type,id,action] = key.split(".");
  return type === "skill" && (reservedActions.has(action) && action !== "inject" ||
    skillSpec(state,id,action)?.effect === "read");
}

// Native callbacks are not model messages. Project only bounded fields from
// the active action contract, with an even smaller persistent receipt.
function receiptValue(format,value) {
  if (format === "data" && (skillPlain(value) || Array.isArray(value))) {
    // Native modules curate the response. Keep structured observations volatile.
    const text = JSON.stringify(value,(key,item) =>
      /^(authorization|access_token|refresh_token|token|cookie|set-cookie|password|secret|private_key|credentials?)$/i.test(key)
        ? undefined : item);
    if (text.length <= 65536) return JSON.parse(text);
  }
  if (format === "boolean" && typeof value === "boolean") return value;
  if (format === "count" && Number.isSafeInteger(value) && value >= 0) return value;
  if (format === "choices" && Array.isArray(value))
    return value.slice(0,100).filter(item => receiptValue("slug",item?.name))
      .map(({name,private:restricted}) => ({name,private:restricted !== false}));
  if (typeof value !== "string") return;
  if (format === "slug" && /^[a-z0-9_-]{1,100}\/[a-z0-9_.-]{1,100}$/i.test(value)) return value;
  if (format === "path" && /^[\p{L}\p{N}._/-]{1,180}$/u.test(value)) return value;
  if (format === "id" && /^[a-z0-9_-]{1,96}$/i.test(value)) return value;
  if (format === "origin" && /^https:\/\/[a-z0-9.-]{1,253}(?::\d{1,5})?$/i.test(value)) return value;
  if (format === "revision" && /^[a-f0-9]{40}(?:[a-f0-9]{24})?$/i.test(value)) return value;
}

function skillReceipt(namespace,action,reply) {
  const receipt = {namespace,action,ok:reply.ok === true};
  if (!receipt.ok) return receipt;
  const spec = skillSpec(session.state,namespace,action);
  if (!spec) return receipt;
  if (spec.evidence === "userReported") {
    if (reply.userReported === true) return {...receipt,status:"userReported",userReported:true};
    return {...receipt,ok:false,code:"unverified",error:"No human completion reported."};
  }
  if (spec.expected?.includes(reply.status)) receipt.status = reply.status;
  for (const [name,format] of Object.entries(spec.outputs || {})) {
    if (format !== "revision" && format !== "boolean" && name !== spec.proof) continue;
    const value = receiptValue(format,reply[name]);
    if (value !== undefined) receipt[name] = value;
  }
  if (spec.evidence === "receipt" && !(receipt.status && receipt.verified === true && receipt[spec.proof]))
    return {namespace,action,ok:false,code:"uncertain",error:"No confirmed receipt. Verify the destination before any further write."};
  return receipt;
}

function skillObservation(namespace,action,raw) {
  const receipt = skillReceipt(namespace,action,raw);
  if (!receipt.ok) {
    const details = {};
    const spec = skillSpec(session.state,namespace,action);
    if (spec?.outputs?.http === "count" && Number.isInteger(raw.http) && raw.http >= 100 && raw.http <= 599)
      details.http = raw.http;
    if (receipt.code) return {...receipt,...details};
    if (raw.code === "provider_unavailable" && namespace === "skill_creator" && action === "run_routine")
      return {namespace,action,ok:false,code:raw.code,error:raw.code,
        instruction:"Check the bound device provider, version and isolated service. A changed reference needs fresh review."};
    if (raw.code === "approval_required" && namespace === "skill_creator" && action === "run_routine")
      return {namespace,action,ok:false,code:raw.code,error:raw.code,
        instruction:"The program did not run. The user can review this version in Skills → Skill Creator → Routines. Wait for approval before retrying."};
    if (raw.code === "shared_workspace_required" && namespace === "skill_creator" &&
        ["routine","save_routine","run_routine"].includes(action))
      return {namespace,action,ok:false,code:raw.code,error:raw.code,
        instruction:"No changes made. Reconnect the original shared workspace before retrying with the same owner."};
    const codes = ["declined","cancelled","canceled","auth","conflict","invalid","stale","unavailable",
      "unconfirmed","partial","uncertain","network","api","empty_branch","too_large","limit","empty","denied",
      "not_found","permission","private_file","protected","redirect","no_repositories","check_failed","render_failed","timeout","rate_limit","busy","unsupported","skipped"];
    const code = raw.code === "rate_limited" ? "rate_limit" : codes.includes(raw.code) ? raw.code : "unavailable";
    const stopped = ["declined","cancelled","canceled"].includes(code);
    if (!stopped && spec?.outputs?.data === "data") details.data = receiptValue("data",raw.data);
    return {namespace,action,ok:false,...details,code:stopped ? "declined" : code,error:code,
      instruction:code === "rate_limit" && namespace === "skill_creator" ?
        "Keep the requested Skill and project. Wait for the rate limit reset before retrying. Do not substitute another task or edit the host." :
        code === "skipped" ? "The user skipped this step. Do not retry it or assume completion. Continue with available evidence." : stopped ? "The user stopped this operation. Do not retry or switch to an alternative approval route." :
        "Inspect the evidence. Correct invalid inputs or use another supported route. For an uncertain write read back state without replaying it."};
  }
  if (receipt.userReported) return {...receipt,
    instruction:"The user marked the step done. No authentication, account, page or permission was verified. Continue the original task using independent evidence."};
  const spec = skillSpec(session.state,namespace,action);
  if (!spec) return {namespace,action,ok:false,code:"unavailable"};
  for (const [name,format] of Object.entries(spec.outputs || {})) {
    const value = receiptValue(format,raw[name]);
    if (value !== undefined) receipt[name] = value;
  }
  if (spec.hint) receipt.instruction = spec.hint;
  if (spec.link) {
    const url = spec.link.replace(/\{(\w+)\}/g,(all,key) => receipt[key] ?? all);
    if (!url.includes("{")) receipt.url = url;
  }
  return receipt;
}

function skillResult(payload) {
  const pending = session.pendingSkill;
  if (!pending || pending.namespace !== payload?.namespace || pending.action !== payload.action ||
      pending.callId && pending.callId !== payload.callId) return;
  session.pendingSkill = null;
  const {key,namespace,action,inspection} = pending;
  let result = skillObservation(namespace,action,payload);
  if (session.scheduledRoutine) {
    const {name,digest}=session.scheduledRoutine;
    if (!result.ok || !result.verified || result.status!=="executed")
      return end(name+" · "+(result.code || "unconfirmed"),false,"Failed");
    // Compare the native identity before projecting bounded output. Large results
    // can lose their data field during projection, but never their identity here.
    const data=payload.data;
    if (result.revision!==digest || data?.digest!==digest || data?.name!==name ||
        data?.status!=="ok" || typeof data.output!=="string")
      return end(name+" · "+localText("Execution unconfirmed","执行结果未核实"),false,"Failed");
    session.completedTools.add(key);
    session.effect={tool:key};
    (session.skillReceipts ||= {})[key]=skillReceipt(namespace,action,result);
    const output=result.data?.output;
    return end(name+" · "+localText("Executed","已执行")+(output ? "\n"+output : ""));
  }
  if (pending.restoring) {
    if (result.ok && result.verified === true) {
      session.interruption.uncertain=session.interruption.uncertain.filter(name=>name!==key);
    } else if (result.code !== "partial") {
      result = {namespace,action,ok:false,code:"unconfirmed",cause:result.code,
        instruction:"Earlier steps may have run. Check the original result before taking another action."};
    }
  }
  const reviewed = namespace === "git" && ["apply_change","remove_change"].includes(action) &&
    payload.sourceRevalidated === true && result.data?.revalidated === true;
  if (result.ok && !inspection && (payload.sourceEdited === true || reviewed) && !session.projectId) {
    session.editedRevision = session.revision = (session.revision || 0) + 1;
    session.verification = session.failure = session.hostFailure = null;
    session.work.active = true;
  }
  if (result.truncated === true)
    workNote(localText("The result was truncated. Checking how to retrieve the missing data.",
      "工具返回的内容被截断，正在检查怎样获取缺失部分。"));
  if (!result.ok) {
    if (result.code !== "declined") workNote(localText("Tool returned an error", "工具返回错误") +
      " · " + namespace + "." + action + " · " + result.code);
    if (!inspection && ["unconfirmed","partial","uncertain"].includes(result.code)) {
      (session.uncertainSkills ||= new Set()).add(key);
    }
    recordHostFailure(key,result);
    return next({...result,tool:"skill"},true);
  }
  if (!inspection) {
    if (!result.userReported) {
      session.completedTools.add(key);
      session.effect = {tool:key};
    }
    (session.skillReceipts ||= {})[key] = skillReceipt(namespace,action,result);
  }
  if (!session.hostFailure?.denied) session.hostFailure = null;
  return next({...result,tool:"skill"});
}

// Object key order and presentation-only fields do not distinguish writes.
// Keep raw inputs in this dispatch only. The checkpoint uses the host digest.
function canonicalSkillValue(value,depth = 0) {
  if (depth > 24) throw Error("Use shallower JSON.");
  if (Array.isArray(value)) return value.map(item => canonicalSkillValue(item,depth+1));
  if (skillPlain(value)) return Object.fromEntries(Object.keys(value).sort()
    .map(key => [key,canonicalSkillValue(value[key],depth+1)]));
  if (typeof value === "number" && !Number.isFinite(value)) throw Error("Use finite numbers.");
  return value;
}

function skillEffectId(spec,request) {
  const matched = Object.fromEntries((spec.identity || spec.fields)
    .filter(name => Object.prototype.hasOwnProperty.call(request,name)).map(name => [name,request[name]]));
  const value = JSON.stringify([request.namespace,request.action,canonicalSkillValue(matched)]);
  const id = call("skill",{namespace:request.namespace,action:"fingerprint",value})?.id;
  if (typeof id !== "string" || !/^[0-9a-f]{32}$/.test(id)) throw Error("No stable operation ID available.");
  return id;
}

function skillRequest(namespace,action,spec,input) {
  const request = {namespace,action};
  // A stale catalog must not silently turn a pipeline into its first write.
  if (namespace === "skill_creator" && action === "run_routine" &&
      Object.prototype.hasOwnProperty.call(input,"then") &&
      (input.then == null || !spec.fields.includes("then")))
    throw Error("Expected a supported Routine step list.");
  if (namespace === "skill_creator" && ["save_routine","run_routine"].includes(action) &&
      ["query","offset"].some(key => Object.prototype.hasOwnProperty.call(input,key)))
    throw Error("Search and paging only apply to the read-only routine action.");
  if (namespace === "skill_creator" && action === "routine" && Object.prototype.hasOwnProperty.call(input,"query")) {
    if (!spec.fields.includes("query")) throw Error("Refresh Skill Creator before searching.");
    if (typeof input.query !== "string" || !input.query.trim() || input.query.length > 120 || input.name || input.digest)
      throw Error("Search with a short query, then read a match by name and digest.");
  }
  const fetch = namespace === "web" && action === "fetch";
  if (fetch && Object.prototype.hasOwnProperty.call(input,"pointer") && !spec.fields.includes("pointer"))
    throw Error("Refresh Web before selecting JSON fields.");
  for (const name of spec.fields) {
    // Empty means the JSON root. Whitespace inside a member name is significant.
    if (fetch && name === "pointer" && Object.prototype.hasOwnProperty.call(input,name)) {
      const pointer = input[name];
      if (typeof pointer !== "string" || pointer.length > 512 || /[\u0000-\u001f]/.test(pointer))
        throw Error("Use a JSON pointer up to 512 characters.");
      request[name] = pointer;
      continue;
    }
    if (input[name] == null) continue;
    const format = spec.format?.[name];
    const text = !format && (Number.isFinite(input[name]) || typeof input[name] === "boolean") ? String(input[name]) : input[name];
    if (format === "json") {
      let body = text;
      if (typeof text === "string") {
        try {body = JSON.parse(text);} catch {throw Error("Invalid JSON in " + name);}
      }
      if (!(skillPlain(body) || Array.isArray(body)) || JSON.stringify(body).length > 32768)
        throw Error("Expected a JSON object or array up to 32768 characters in " + name);
      request[name] = canonicalSkillValue(body);
      continue;
    }
    if (typeof text !== "string" || text.length > 4096 || /[\u0000-\u001f]/.test(text))
      throw Error("Use plain text for " + name);
    const value = text.trim();
    if (!value) continue;
    if (format === "https" && !/^https:\/\/[^/?#@\\\s]+(?:[/?#]|$)/i.test(value))
      throw Error("Use an HTTPS address without credentials.");
    if (format === "instruction" && (value.length > 240 || /https?:\/\//i.test(value)))
      throw Error("Provide one short instruction without URLs.");
    if (format === "ownerRepo" && !/^(?:https:\/\/[a-z0-9.-]+\/)?[a-z0-9_-]+\/[a-z0-9_.-]+\/?$/i.test(value))
      throw Error("Use an owner/name or HTTPS address without credentials.");
    request[name] = format === "upper" ? value.toUpperCase() : value;
  }
  for (const field of spec.required || []) if (!request[field]) throw Error("Missing " + field);
  if (JSON.stringify(request).length > 65536) throw Error("Request too large. Use a smaller operation.");
  return request;
}

function skillAction(a) {
  const s = session;
  const active = Array.isArray(s.state.skills) ? s.state.skills : [];
  const {namespace,action = "list"} = a;
  if (action === "list") {
    if (a.scope === "draft") {
      if (s.projectId) throw Error("Use the active catalog in this project.");
      return {scope:"draft",skills:skillCatalog(call("snapshot").source)};
    }
    return {scope:"active",skills:active.map(({id,name,version,actions,tools,scripts,resources}) =>
      ({id,name,version,actions,tools,scripts,resources:resources && Object.keys(resources)}))};
  }
  const installed = active.find(item => item.id === namespace);
  if (action === "resource") return skillResource(a,installed);
  if (action === "describe" && installed && a.scope !== "draft") {
    if (a.name !== undefined) {
      if (!installed.actions.includes(a.name)) throw Error("Choose an active action name from list.");
      return {scope:"active",id:namespace,name:a.name,...installed.specs[a.name]};
    }
    const actions = installed.actions.map(name => {
      const {description,effect,fields,required = [],format = {}} = installed.specs[name];
      return {name,description,effect,fields,required,format};
    });
    return {scope:"active",...installed,actions,usage:installed.guide};
  }
  if (action === "run" && installed && a.scope !== "draft") {
    if (!(installed.tools || []).includes(a.name) && !(installed.scripts || []).includes(a.name))
      throw Error("Choose an installed tool or script.");
    const live = call("skill",{namespace,action:"assets",scope:"active"});
    if (!live?.ok || !skillPlain(live.assets) || !skillPlain(live.source)) throw Error("App assets unavailable.");
    const pkg = skillPackage(live.assets,namespace);
    if (pkg.info.version !== installed.version) throw Error("App version changed. Refresh the catalog.");
    return {scope:"active",skill:namespace,entry:a.name,result:pkg.run(a.name,a.args || {},live.source)};
  }
  if (["run","describe"].includes(action) && a.scope !== "draft")
    throw Error("No installed app. Use scope draft only for an explicit local test.");
  if (["describe","validate","run","inject"].includes(action)) {
    if (s.projectId) throw Error("Use the active app catalog for project chats.");
    const snapshot = call("snapshot");
    const pkg = skillPackage(snapshot.source,namespace);
    if (action === "describe") return {scope:"draft",active:installed?.version,...pkg.info};
    if (action === "validate") return {validated:pkg.validate()};
    if (action === "run") return {scope:"draft",skill:namespace,entry:a.name,result:pkg.run(a.name,a.args || {},snapshot.source)};
    if (s.manual || s.readOnly || s.draftQuestion || s.conflicts.length)
      throw Error("Cannot inject during inspection or an unresolved merge.");
    return commit(pkg.inject(snapshot,a.replace === true));
  }

  if (a.scope === "draft") throw Error("Native actions require an active app.");
  const spec = skillSpec(s.state,namespace,action);
  if (!spec) throw Error("Choose an active skill action from list.");
  if (s.pendingSkill) throw Error("An operation is still pending.");
  if (action === "status") {
    const result = skillObservation(namespace,action,call("skill",{namespace,action}));
    return {...result,tool:"skill"};
  }
  const base = "skill." + namespace + "." + action;
  const inspection = spec.effect === "read";
  if (s.manual || s.draftQuestion || (s.readOnly && !inspection))
    throw Error("Inspect with read actions only.");
  const request = skillRequest(namespace,action,spec,a);
  let key = base;
  if (!inspection) {
    if ([...s.declined].some(name => name.startsWith("skill." + namespace + ".")))
      throw Error("The user declined this operation.");
    request.effectId = skillEffectId(spec,request);
    key += "." + request.effectId;
    // Pre-upgrade records may only identify the action. Never infer a target.
    for (const id of [key,base,"skill"]) {
      if (s.completedTools.has(id) || s.skillReceipts?.[id]?.userReported || s.uncertainSkills?.has(id) ||
          s.interruption?.uncertain.includes(id))
        throw Error("An earlier action may have completed. Inspect status. Do not repeat it.");
    }
  }
  if (!inspection && s.effect?.tool?.startsWith("skill.")) s.effect = null;
  s.skillAttempt = inspection ? JSON.stringify(request) : key;
  const path = typeof request.path === "string" && request.path.split("?")[0];
  const resource = path ? JSON.stringify([namespace,path]) : null;
  s.pendingSkill = {namespace,action,key,inspection,resource};
  try {
    const response = call("skill",request);
    if (response?.ok === false) skillResult({...response,namespace,action});
    else if (response?.accepted && response.callId) s.pendingSkill.callId = response.callId;
    else if (response !== true && !response?.accepted) throw Error("The host did not accept the request.");
  } catch (error) {
    // A lost acknowledgement after dispatch cannot authorize another write.
    if (!inspection) (s.uncertainSkills ||= new Set()).add(key);
    s.pendingSkill = null;
    throw error;
  }
  return waiting;
}
