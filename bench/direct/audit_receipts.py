"""Audit synthetic lab Android request/response pairs. No provider or device access."""
import argparse
import json
from pathlib import Path


def audit(trace, goal, before):
    pending, used, actions = set(), set(), []
    for path in sorted(trace.glob("*.req")):
        if before and int(path.stem) >= before:
            continue
        body = json.loads(path.read_text())
        messages = body["messages"]
        if not any(t["function"]["name"] == "export_apk" for t in body.get("tools", [])):
            continue
        if [m["content"] for m in messages if m["role"] == "user"][-1:] != [goal]:
            continue
        if actions and not pending:
            raise ValueError(f"multiple turns for {path.name}, split traces first")
        receipts = [m for m in messages if m["role"] == "tool"]
        ids = [m["tool_call_id"] for m in receipts]
        if set(ids) != used or len(ids) != len(used):
            raise ValueError(f"missing, repeated or unexpected receipt at {path.name}")
        for m in receipts:
            if m["tool_call_id"] in pending:
                result = json.loads(m["content"])
                evidence = result.get("evidence", {})
                print("  receipt", m["tool_call_id"], "diff", len(evidence.get("diff", "")),
                      "preview keys", sorted(evidence.get("changedPreviewSettings", {})),
                      "error", "error" in result)
        pending.clear()
        reply = json.loads(path.with_suffix(".res").read_text())["choices"][0]
        calls = reply["message"].get("tool_calls", [])
        for call in calls:
            if not call["id"] or call["id"] in used:
                raise ValueError(f"reused call id at {path.name}")
            used.add(call["id"])
            pending.add(call["id"])
            actions.append(call["function"]["name"])
            print(path.stem, actions[-1], call["id"])
        if not calls:
            actions.append(reply["finish_reason"])
            print(path.stem, reply["finish_reason"])
    if not actions:
        raise ValueError("no matching Android turn")
    print("pending at end (check device and artifact separately)", sorted(pending))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("trace", type=Path)
    parser.add_argument("goals", type=Path, nargs="+")
    parser.add_argument("--before", type=int, help="exclusive monotonic timestamp on shared server")
    args = parser.parse_args()
    for item in args.goals:
        print(item.name)
        audit(args.trace, item.read_text(), args.before)
