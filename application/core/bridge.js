// WebView can truncate long JavaScript dialog messages. Frame a single request
// at a time and require an acknowledgement before submitting the next part.
function call(op, args = {}) {
  const message = JSON.stringify({ ...args, op });
  if (message.length > 400000) throw Error("Request exceeds the bridge limit");
  let offset = 0;
  while (message.length - offset > 6000) {
    let end = offset + 6000;
    const last = message.charCodeAt(end - 1);
    if (last >= 0xd800 && last <= 0xdbff) end--;
    const ack = prompt("+" + offset + ":" + message.slice(offset, end));
    if (ack !== String(end)) throw Error("Incomplete transfer");
    offset = end;
  }
  const frame = offset
    ? "=" + message.length + ":" + message.slice(offset)
    : message;
  const reply = JSON.parse(prompt(frame));
  if (!reply || reply.error) throw Error("Operation unavailable");
  return op === "state" ? skillState(reply.value) : reply.value;
}
