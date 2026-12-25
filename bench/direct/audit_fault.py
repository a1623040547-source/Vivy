"""Check a recorded synthetic export fault separately from clean model outcomes."""
import copy
import json
import sys
from pathlib import Path


def call(event):
    calls = event["choices"][0]["message"]["tool_calls"]
    if len(calls) != 1 or calls[0]["function"]["name"] != "export_apk":
        raise ValueError("expected exactly one export call")
    return calls[0]


def verify(root):
    fault = root / "fault"
    original = json.loads((fault / "original.json").read_text())
    sent = json.loads((fault / "sent.json").read_text())
    altered = copy.deepcopy(original)
    call(altered)["function"]["arguments"] = json.dumps({"expected": {"sourceOnly": True}})
    if altered != sent or sent == original:
        raise ValueError("not a single sourceOnly argument fault")
    goal = (fault / "goal2").read_text()
    turns = []
    for path in sorted((root / "trace").glob("*.req")):
        rows = json.loads(path.read_text())["messages"]
        if [row["content"] for row in rows if row["role"] == "user"][-1:] == [goal]:
            turns.append((path.stem, rows, json.loads(path.with_suffix(".res").read_text())))
    first, retry = turns[-2:]
    if first[2] != original or call(retry[2])["id"] == call(sent)["id"]:
        raise ValueError("unexpected call sequence")
    request, result = retry[1][-2:]
    if request["role"] != "assistant" or request["tool_calls"] != [call(sent)]:
        raise ValueError("history missing injected call")
    if result["role"] != "tool" or result["tool_call_id"] != call(sent)["id"]:
        raise ValueError("incorrect receipt ID")
    receipt = json.loads(result["content"])
    if not receipt.get("error") or receipt["installerInvoked"] is not False:
        raise ValueError("missing failed validation")
    observed = receipt["validation"]["changedPreviewSettings"]
    if not observed or receipt["validation"]["received"] != {"sourceOnly": True}:
        raise ValueError("missing host evidence")
    for item in (original, retry[2]):
        if json.loads(call(item)["function"]["arguments"])["expected"] != observed:
            raise ValueError("arguments do not match actual preview")
    print(first[0], retry[0], "rejected fault and linked correction verified")
    print("Verify the delivered APK independently with verify_export.py.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
