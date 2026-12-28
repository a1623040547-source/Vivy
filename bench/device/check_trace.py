"""Check a complete, isolated diagnostics export without printing conversation data."""
import argparse
import json
from pathlib import Path

def check(ok, message):
    if not ok:
        raise SystemExit(message)

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("file", type=Path)
parser.add_argument("--exclude", action="append", default=[], help="synthetic canary only")
parser.add_argument("--repair", action="store_true", help="require a repair linked to a failed turn")
args = parser.parse_args()
text = args.file.read_text()
check(not any(word in text for word in ["Bearer ", "/data/user/", *args.exclude]), "unexpected sensitive text")
rows = list(map(json.loads, text.splitlines()))
metrics = rows[-1]["metrics"]
check(not any(metrics.get(k) for k in ("lost", "missing", "segmentsExpired")), "fixture history incomplete")
events = [r for r in rows if "kind" in r]
check(len(events) == rows[-1]["records"] == metrics["events"], "event total mismatch")
refs = {}
for row in rows:
    if row.get("record") == "turn_ref":
        check(row["turnId"] not in refs, "duplicate turn reference")
        refs[row["turnId"]] = row
turns, calls = {}, {}
for row in events:
    key = row["session"], row["turn"]
    if row["kind"] == "turn" and (row["status"] in ("error", "cancelled") or row["code"] == "completed"):
        turns[key] = row["status"]
    if row["kind"] == "tool" and row["status"] in ("ok", "error"):
        calls[row["run"], row["turn"], row["span"]] = row["status"]
for metric, count in (("toolResults", len(calls)), ("finishedTurns", len(turns)),
                      ("failedTurns", list(turns.values()).count("error")),
                      ("cancelledTurns", list(turns.values()).count("cancelled"))):
    check(metrics[metric] == count, metric + " mismatch")
repairs = [r for r in refs.values() if r.get("repairOf")]
check(repairs or not args.repair, "missing repair")
for repair in repairs:
    source = refs.get(repair["repairOf"])
    check(source and source["threadId"] != repair["threadId"], "invalid repair source")
    check(source["project"] == repair["project"], "wrong project")
    check(turns.get((source["session"], source["turn"])) == "error", "source no longer failed")
    check((repair["session"], repair["turn"]) in turns, "repair event missing")
print(f"{len(events)} events, {len(turns)} finished turns, {len(calls)} tool results, {len(repairs)} linked repair turns")
