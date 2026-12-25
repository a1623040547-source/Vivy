"""Inspect a synthetic, rejected parallel response and its bounded retries."""
import json
import sys
from pathlib import Path

root = Path(sys.argv[1])
first = sys.argv[2]
files = sorted(f for f in (root / "thinking").glob("*.req") if f.stem >= first)
assert len(files) == 3
original = None
for f in files:
    body = json.loads(f.read_text())
    rows = body["messages"]
    assert [r["role"] for r in rows] == ["system", "user", "user", "assistant", "tool"]
    assert rows[-1]["tool_call_id"] == rows[-2]["tool_calls"][0]["id"]
    assert body["tools"] and "No commentary, native tool calls" not in rows[0]["content"]
    if original is not None:
        assert rows[1:] == original and "unsupported_tool" in rows[0]["content"]
    original = rows[1:]
    message = json.loads(f.with_suffix(".res").read_text())["choices"][0]["message"]
    print(f.stem, [c["function"]["name"] for c in message["tool_calls"]])
    assert len(message["tool_calls"]) > 1
print("Single receipt, unchanged user input. Model still returned parallel calls.")
