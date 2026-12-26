// Profiles are part of the editable agent. Exact model overrides are scoped to
// a provider family. Keep Chat Completions roles intact across tool calls.
function modelProfile({ family, model } = {}) {
  const defaults = {
    deepseek: { format: "turns", window: 132000 },
    gemini: { format: "turns", window: 120000 },
    openai: { format: "turns", window: 120000 },
    compatible: { format: "turns", window: 90000 },
  };
  const overrides = {
    "deepseek/deepseek-flash": { window: 144000 },
    "openai/o1-mini": { format: "text" },
    "openai/o1-preview": { format: "text" },
  };
  return {
    family,
    model,
    ...(defaults[family] || defaults.compatible),
    ...overrides[family + "/" + model],
  };
}

// Keep complete user/assistant turns. If even the latest turn is too
// large, shorten individual texts, preserving their roles and both ends.
function shorten(text) {
  const chars = Array.from(text);
  const keep = Math.max(1, Math.floor(chars.length / 4));
  return chars.slice(0, keep).join("") + " […] " + chars.slice(-keep).join("");
}
function recentConversation(messages, limit = 12) {
  limit = Number.isInteger(limit) ? Math.max(1, Math.min(30, limit)) : 12;
  const turns = [];
  for (const { role, text, seq } of messages) {
    if (!["user", "assistant"].includes(role) || typeof text !== "string") continue;
    if (role === "user" || !turns.length) turns.push([]);
    turns[turns.length - 1].push({ role, text, seq });
  }
  const recent = [];
  while (turns.length) {
    let turn = turns.pop();
    // Host commands whose result was a notice have no conversational reply.
    // Keep them in the transcript, never replay them as pending instructions.
    if (turn.length === 1 && turn[0].role === "user" && /^\s*\/\w/.test(turn[0].text)) continue;
    if (!recent.length && turn.length > limit)
      turn = limit === 1 ? turn.slice(-1) : [turn[0], ...turn.slice(1 - limit)];
    if (recent.length + turn.length > limit) break;
    if (recent.length && JSON.stringify([...turn, ...recent]).length > 12000) break;
    recent.unshift(...turn);
  }
  while (JSON.stringify(recent).length > 12000) {
    const row = recent.reduce((a, b) => a.text.length >= b.text.length ? a : b);
    row.text = shorten(row.text);
  }
  // Keep large answers addressable by seq instead of sending entire essays repeatedly.
  for (const row of recent) {
    if (row.seq && row.role === "assistant" && row.text.length > 2000) {
      row.total = row.text.length;
      row.text = excerpt(row.text, 1500);
    }
  }
  return JSON.stringify(recent);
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
