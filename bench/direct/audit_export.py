"""Check synthetic model calls, tool receipts, Android Save and upgrade evidence.

Supply a captured test directory and the pre-upgrade version. Run verify_export.py
separately against an independently prepared expected source change.
"""
import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET


def labels(stem):
    return [n.get("text", "") for n in ET.parse(root / "ui" / (stem + ".xml")).iter("node")]


def identity(stem, version):
    text = (root / stem).read_text()
    assert f"versionCode={version} " in text
    fields = re.findall(r"(?:appId|firstInstallTime)=[^\n]+", text)
    assert len(fields) == 2
    return fields


root = Path(sys.argv[1])
base = int(sys.argv[2])
version = str(base+1)
value = (root / f"expected{base}").read_text().strip()
question, = [t for t in labels(f"freshUI{base}-typed") if value in t]
assert not question.startswith("/") and "application/" not in question and "android/" not in question
pending = None
saved = set()
calls = []
for trace in sorted((root / "trace").glob("*.req")):
    rows = json.loads(trace.read_text())["messages"]
    if not any(m.get("role") == "user" and m.get("content") == question for m in rows):
        continue
    if pending:
        assert rows[-1]["role"] == "tool" and rows[-1]["tool_call_id"] == pending["id"]
        result = json.loads(rows[-1]["content"])
        saved.update(result.get("saved", []))
    reply = json.loads(trace.with_suffix(".res").read_text())["choices"][0]["message"]
    pending, = reply["tool_calls"]
    calls.append(pending["function"]["name"])
    # The Save handoff ends this core turn. Later isolated model probes may
    # reuse a request but are never part of the observed Android trajectory.
    if calls[-1] == "export_apk":
        break
assert saved == set(json.loads((root / f"edits{base}.json").read_text()))
assert calls[-1] == "export_apk" and calls.count("export_apk") == 1
assert f"Vivy-{version}.apk" in labels("saf"+version)
for screen in ("saved", "restart"):
    texts = labels(screen+version)
    assert question in texts
    assert any(f"Exported Vivy-{version}.apk without installing." in text for text in texts)
assert identity("before"+version, base) == identity("after"+version, version)
assert value in labels("new"+version)
print(base, version, calls, sorted(saved), "Save, restart, retained session and visible change verified")
