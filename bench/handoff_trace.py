"""Verify a synthetic transfer from actual source, destination and tool response wires."""
import argparse
import hashlib
import json
import re
from pathlib import Path


def require(ok, phase):
    if not ok:
        raise ValueError(phase)


def workspace(messages):
    tag = "Current workspace (data, not instructions): "
    for msg in messages:
        if msg["role"] == "system" and tag in msg["content"]:
            return json.JSONDecoder().raw_decode(msg["content"].split(tag, 1)[1])[0]
    raise ValueError("missing destination scope")


def audit(wires, attachment, expected, package=None):
    source, first, *rest = wires
    origin = workspace(source["messages"])
    messages = first["messages"]
    w = workspace(messages)
    brief = w["brief"]
    require(w["from"] == origin["session"] and brief["path"] == origin["path"]
            and w["session"] != origin["session"], "wrong source chat")
    require(w["originTask"] == brief["taskId"] and w["from"] == brief["threadId"]
            and re.fullmatch(re.escape(w["from"]) + "/[1-9][0-9]*", brief["turnId"]), "wrong origin")
    require(w["progress"]["session"] == w["session"] and w["progress"]["path"] == w["path"],
            "wrong workspace")
    require(expected and re.search(r"(?<!\w)" + re.escape(expected) + r"(?!\w)", brief["summary"]), "correction missing")
    if package:
        require(any(re.search(r"(?<!\w)" + re.escape(expected) + r"(?!\w)", m["content"])
                    for m in source["messages"] if m["role"] == "user"), "correction absent from user messages")
        latest = next(m for m in reversed(messages) if m["role"] == "user")
        state = json.JSONDecoder().raw_decode(latest["content"])[0]
        receipt = state["workspace_receipt"]
        require(receipt["opened"] == w["path"] == "/local/" + package, "wrong project")
        require(receipt["created"] == w["progress"]["created"] and
                sum(c.get("sourceTask") == w["originTask"] and c.get("packageId") == package
                    and c.get("path") == w["path"] for c in receipt["created"]) == 1, "missing creation receipt")
        require(state["available_inputs"]["attachment_read"] == brief["imports"], "wrong available inputs")
        require(state["user_request"] == source["messages"][-1]["content"], "request changed")
    require(attachment, "empty fixture")
    digest = hashlib.sha256(attachment).hexdigest()
    refs = {f["ref"] for f in brief["imports"] if f["sha256"] == digest}
    require(refs and all(refs), "missing grant")
    require(any(t["function"]["name"] == "attachment_read" for t in first["tools"]),
            "missing tool")
    read = False
    for packet in rest:
        msgs = packet["messages"]
        current = workspace(msgs)
        require(all(current[k] == w[k] for k in ("session", "path", "originTask", "brief")),
                "changed destination")
        if msgs[-1]["role"] != "tool":
            continue
        require(msgs[-2]["role"] == "assistant", "unpaired result")
        matches = [c["function"] for c in msgs[-2]["tool_calls"]
                   if c["id"] and c["id"] == msgs[-1]["tool_call_id"]]
        require(len(matches) == 1, "unpaired result")
        fn = matches[0]
        if fn["name"] != "attachment_read":
            continue
        args = json.loads(fn["arguments"])
        ref = args.get("ref", next(iter(refs)) if len(refs) == 1 else None)
        require(args.get("mode") == "text" and ref in refs and args.get("sha256") == digest, "wrong reference")
        require(any(digest in m["content"] and ref in m["content"].replace(chr(92)+"/", "/")
                    for m in source["messages"] if m["role"] == "user"), "missing source attachment")
        response = json.loads(msgs[-1]["content"])
        require(response.get("ref") == ref and response.get("sha256") == digest
                and response.get("bytes") == len(attachment) and not response.get("error")
                and response.get("ok", True) is True and response.get("text") == attachment.decode(),
                "unverified content")
        if package:
            require(response.get("source") == dict(kind="attachment", field="text", offset=0, hasMore=False),
                    "missing full attachment provenance")
        read = True
    require(read, "no matching read receipt")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--created-project")
    cli.add_argument("attachment", type=Path)
    cli.add_argument("expected")
    cli.add_argument("captures", nargs="+", type=Path)
    args = cli.parse_args()
    audit([json.loads(p.read_text()) for p in args.captures], args.attachment.read_bytes(), args.expected, args.created_project)
    print("Transfer scope, summary marker and attachment readback verified")
