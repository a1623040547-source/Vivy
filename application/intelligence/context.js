function shorten(text) {
  const chars = Array.from(text);
  const keep = Math.max(1, Math.floor(chars.length / 4));
  return chars.slice(0, keep).join("") + " […] " + chars.slice(-keep).join("");
}
function trimReplies(replies, oversized) {
  while (replies.length > 1 && oversized()) replies.shift();
  if (!replies.length) return;
  const last = replies[0];
  for (const key of ["question", "reply"]) {
    while (last[key].length > 80 && oversized()) last[key] = shorten(last[key]);
  }
}

// A clarification continues its original goal. Never fold a whole transcript
// into that goal, or turn every short reply into a request to load a draft.
function dialogueContext(start) {
  const saved = start.checkpoint;
  const pending = !saved && (start.dialogue || (start.pending && {
    goal: start.pending,
    question: start.messages.slice(-1)[0]?.text || "",
  }));
  const prior = saved || pending;
  const replies = (prior?.replies || []).slice(-8)
    .map(({ question, reply }) => ({ question: question || "", reply: reply || "" }));
  if (pending) {
    const question = pending.question || "";
    const reply = pending.reply || start.requirement;
    const last = replies[replies.length - 1];
    if (question !== last?.question || reply !== last?.reply)
      replies.push({ question, reply });
  }
  trimReplies(replies, () => JSON.stringify(replies).length > 12000);
  return {
    goal: prior?.goal || start.requirement,
    replies,
    acceptance: prior?.acceptance || "",
    clarifying: !!pending,
    stale: !!pending?.stale,
    unfinished: pending || saved ? "" : start.unfinished || "",
  };
}

function draftReference(s) {
  return excerpt(s.unfinished, 420);
}

function canResume(s, action) {
  if (!s.unfinished || s.clarifying || s.stale || s.revision || s.projectId ||
      s.readOnly || s.draftQuestion || s.manual || s.state.attachmentPending ||
      s.declined.size || s.work.criteria.length || s.work.outcome) return false;
  if (/^(?:好[的吧]?|确认|是的?|可以|嗯+|行|ok(?:ay)?|yes)[。.!！ ]*$/i.test(s.requirement.trim()))
    return false;
  // Availability only exposes a reference. Restoring replaces the task and
  // requires a model decision bound to this particular unloaded draft.
  return arguments.length === 1 || action?.op === "resume" && action.goal === draftReference(s);
}

function wireSize(messages) {
  return JSON.stringify(messages).replace(/\//g, "\\/").length;
}

function packObservation(s, limit) {
  const data = s.history[s.history.length - 1] ?? null;
  const text = JSON.stringify(data);
  if (text.length <= limit) return text;
  const step = s.lastObservation;
  // Installation and recovery need the signed receipt even when Maven pins overflow.
  if (data?.saved && data.verified && data.dependencyLock) {
    const {dependencyLock,...receipt} = data;
    const compact = JSON.stringify({...receipt,partial:true,step,
      pinnedFiles:Object.keys(dependencyLock.sha256 || {}).length,
      recover:s.observations.has(step) ? {op:"history",action:"observation",step,offset:0,length:4000} : undefined});
    if (compact.length <= limit) return compact;
  }
  // Return contiguous source, never splice unrelated lines into a plausible file.
  if (limit >= 2000 && data?.path && !data.side && typeof data.source === "string") {
    const lines = data.source.split("\n"), start = data.start || 1;
    let size = 0, n = 0;
    while (n < lines.length && (size += JSON.stringify(lines[n]).length + 2) <= limit - 900) n++;
    if (n > 0 && n < lines.length) return JSON.stringify({
      partial:true, step, path:data.path, start, end:start+n-1, source:lines.slice(0,n).join("\n"),
      missing:[start+n,start+lines.length-1], next:{path:data.path,start:start+n,end:data.end},
      repeat:data.repeat, previousStep:data.previousStep, unchanged:data.unchanged
    });
  }
  const recoverable = s.observations.has(step);
  let end = Math.min(text.length,limit);
  // Account for quoting a serialized receipt inside a JSON tool result.
  while (end > 1 && JSON.stringify(text.slice(0,end)).length > limit) end = Math.floor(end*.9);
  if (/[\udc00-\udfff]/.test(text[end])) end--;
  return JSON.stringify({partial:true, chars:text.length, step,
    recover:recoverable ? {op:"history",action:"observation",step,offset:end,length:4000}
      : "Read a smaller original range.",
    excerpt:recoverable ? text.slice(0,end) : excerpt(text,end)});
}
