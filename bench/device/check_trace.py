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
refs, aliases = {}, set()
for row in rows:
    if row.get("record") == "turn_ref":
        alias = (row["turnId"], row["turn"], row.get("nativeTurn"))
        check(alias not in aliases, "duplicate native alias")
        aliases.add(alias)
        refs.setdefault(row["turnId"], []).append(row)
turns, calls = {}, {}
for row in events:
    key = row["session"], row["turn"]
    if row["kind"] == "turn" and (row["status"] in ("error", "cancelled") or (row["status"] == "end" and row["code"] == "completed")):
        turns[key] = row["status"]
    if row["kind"] == "tool" and row["status"] in ("ok", "error"):
        calls[row["run"], row["turn"], row["span"]] = row["status"]
finished = sum(status != "cancelled" for status in turns.values())
for metric, count in (("toolResults", len(calls)), ("finishedTurns", finished),
                      ("failedTurns", list(turns.values()).count("error")),
                      ("cancelledTurns", list(turns.values()).count("cancelled"))):
    check(metrics[metric] == count, metric + " mismatch")
def has_event(group, status=None):
    return any((row["session"], row["turn"]) in turns and
               (not status or turns[row["session"], row["turn"]] == status) for row in group)

repairs = 0
for group in refs.values():
    repair = group[0]
    for field in ("threadId", "session", "project", "repairOf"):
        check(all(row.get(field) == repair.get(field) for row in group), "conflicting turn aliases")
    if not repair.get("repairOf"):
        continue
    sources = refs.get(repair["repairOf"])
    check(sources and sources[0]["threadId"] != repair["threadId"], "invalid repair source")
    check(sources[0].get("project") == repair.get("project"), "wrong project")
    check(has_event(sources, "error"), "source no longer failed")
    check(has_event(group), "repair event missing")
    repairs += 1
check(repairs or not args.repair, "missing repair")
print(f"{len(events)} events, {finished} finished turns, {len(calls)} tool results, {repairs} linked repair turns")
