// Exact UTF-16 positions match Android's history reader. Keep excerpts valid
// across emoji boundaries and keep the originals outside the prompt.
function excerpt(value, size) {
  const text = String(value || "");
  if (text.length <= size) return text;
  let left = Math.floor((size - 5) * 0.65), right = text.length - (size - 5 - left);
  if (/[\udc00-\udfff]/.test(text[left])) left--;
  if (/[\udc00-\udfff]/.test(text[right])) right++;
  return text.slice(0, left) + " […] " + text.slice(right);
}

function actionDigest(s, result) {
  const item = {step:(s.priorDecisions || 0) + s.steps, op:s.lastOp, revision:s.revision};
  if (item.op === "skill" && result?.tool === "skill")
    item.receipt = skillReceipt(result.namespace,result.action,result);
  if (result?.error || result?.ok === false || result?.passed === false) item.outcome = "failed";
  else if (result?.passed === true) item.outcome = result.requiresInstall ? "built" : "check ran";
  if (result?.path && s.files.includes(result.path)) item.path = result.path;
  if (item.path && typeof result.source === "string") {
    item.start = result.start || 1;
    item.end = item.start + result.source.split("\n").length - 1;
    item.chars = result.source.length;
  }
  if (Array.isArray(result?.saved)) item.saved = result.saved.filter(p=>s.files.includes(p)).slice(0,4);
  if (result?.messages) item.lines = result.messages.map(m=>m.seq).slice(0,20);
  return item;
}

// A bounded, volatile operation log lets a decision reread an observation
// without running a tool again. Checkpoints contain only the compact receipts.
function observeStep(s, result) {
  s.lastObservation = undefined;
  if (!s.lastOp || !s.steps) return;
  const digest = actionDigest(s,result);
  s.receipts.push(digest);
  while (s.receipts.length > 14 || JSON.stringify(s.receipts).length > 3200) s.receipts.shift();
  if (s.lastOp === "history" && (result?.files || result?.path && result.path !== "history/current")) {
    s.scopedRead = true;
    return;
  }
  if (s.lastOp === "history" && result?.step) return;
  const body = JSON.stringify(result);
  if (!body || body.length > 300000) return;
  s.observations.set(digest.step, body);
  s.lastObservation = digest.step;
  let total = 0;
  for (const [step, value] of Array.from(s.observations).reverse()) {
    total += value.length;
    if (total > 300000) s.observations.delete(step);
  }
}

function historyPage(a) {
  if (a.thread !== undefined || a.id !== undefined) throw Error("Select a path returned by history list.");
  const level = session.contextStats?.level || 0;
  const page = [4000,3000,1100,280][level];
  const {action, path, before, limit = level >= 2 ? 1 : 8, query, seq, offset = 0,
    length = page, around = 0} = a;
  const valid = (n,min,max) => Number.isSafeInteger(n) && n >= min && n <= max;
  if ((before !== undefined && !valid(before,1,2147483647)) || !valid(limit,1,20) ||
      !valid(offset,0,2147483647) || !valid(length,1,6000) || !valid(around,0,4) ||
      (query !== undefined && (typeof query !== "string" || query.length > 100)))
    throw Error("Expected valid positions, limit 1–20, length 1–6000, around 0–4, and query up to 100 characters.");
  if (action === "observation" || action === "input") {
    const text = action === "input" ? session.requirement : session.observations.get(a.step);
    if (typeof text !== "string") throw Error("Observation no longer resident. Read current sources or history. Never replay a side effect.");
    if (offset > text.length || /[\udc00-\udfff]/.test(text[offset])) throw Error("Use a returned offset.");
    let end = Math.min(text.length, offset + (level >= 2 ? Math.min(page,length) : length));
    if (/[\udc00-\udfff]/.test(text[end])) end += end-offset === 1 ? 1 : -1;
    return { step:a.step, text:text.slice(offset,end), total:text.length, next:end < text.length ? end : undefined };
  }
  if (action && !["list","search","read","tasks"].includes(action)) throw Error("Use history list, search, tasks or read.");
  if ((action === "read" || action === "tasks" && seq !== undefined) && !valid(seq,1,2147483647)) throw Error("Use a message seq from a search.");
  if (path !== undefined && (typeof path !== "string" || !/^history\/(current|[\w-]{1,64})$/.test(path)))
    throw Error("Use a history file returned by list.");
  return call("history", {action, path, before, limit, query, seq, offset,
    length:level >= 2 ? Math.min(length,page) : length, around});
}
