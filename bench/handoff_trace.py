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


def audit(wires, attachment, expected):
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
        read = True
    require(read, "no matching read receipt")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("attachment", type=Path)
    cli.add_argument("expected")
    cli.add_argument("captures", nargs="+", type=Path)
    args = cli.parse_args()
    audit([json.loads(p.read_text()) for p in args.captures], args.attachment.read_bytes(), args.expected)
    print("Transfer scope, summary marker and attachment readback verified")
