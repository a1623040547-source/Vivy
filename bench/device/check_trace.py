"""Check a complete, isolated diagnostics export without printing conversation data."""
import argparse
from collections import Counter
from datetime import datetime, timezone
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
refs, aliases = {}, set()
turns, calls, starts, feedback, endings = {}, {}, {}, set(), {}
skill_counts, last_failure = Counter(), {}
samples = []
events = 0
event_keys = set()
footer = None
with args.file.open(encoding="utf-8") as stream:
    for line in stream:
        check(footer is None, "rows after summary")
        row = json.loads(line)
        decoded = json.dumps(row, ensure_ascii=False)
        check(not any(word in decoded for word in ["Bearer ", "/data/user/", *args.exclude]), "unexpected sensitive text")
        if row.get("record") == "retained_summary":
            footer = row
            continue
        if row.get("record") == "turn_ref":
            alias = (row["turnId"], row["turn"], row.get("nativeTurn"))
            check(alias not in aliases, "duplicate native alias")
            aliases.add(alias)
            refs.setdefault(row["turnId"], []).append(row)
            continue
        events += 1
        key = row["session"], row["turn"]
        if row["turn"]:
            event_keys.add(key)
        kind, status = row["kind"], row["status"]
        if kind == "turn" and status == "start":
            starts.setdefault(key, (row["run"], row["monoNs"]))
        if kind == "feedback" and key not in feedback:
            feedback.add(key)
            if key in starts:
                run, began = starts[key]
                if run == row["run"] and began <= row["monoNs"]:
                    samples.append((row["monoNs"] - began) // 1_000_000)
        if kind == "turn" and (status in ("error", "cancelled") or (status == "end" and row["code"] == "completed")):
            turns[key] = status
            endings[key] = datetime.fromtimestamp(row["at"] / 1000, timezone.utc).date().isoformat()
        if kind == "tool" and status in ("ok", "error"):
            call = (key, row["run"], row["span"])
            if call in calls:
                continue
            calls[call] = status
            if row.get("skill"):
                skill = row["skill"]
                skill_counts[skill, status] += 1
                if status == "error":
                    last_failure[skill] = key
check(footer is not None, "missing summary")
check(event_keys <= {(r["session"], r["turn"]) for group in refs.values() for r in group}, "turn index incomplete")
metrics = footer["metrics"]
check(not any(metrics.get(k) for k in ("lost", "missing", "segmentsExpired")), "fixture history incomplete")
check(events == footer["records"] == metrics["events"], "event total mismatch")
check(metrics["firstPublicSamples"] == len(samples), "feedback sample mismatch")
check(metrics["firstPublicMeanMs"] == (sum(samples) / len(samples) if samples else None), "first feedback mismatch")
check(metrics["uniqueToolSuccess"] == list(calls.values()).count("ok"), "tool success mismatch")
daily = Counter((endings[k], status) for k, status in turns.items())
check(len(metrics["buckets"]) == len(set(endings.values())), "bucket count mismatch")
check([b["day"] for b in metrics["buckets"]] == sorted(set(endings.values())), "bucket days mismatch")
for bucket in metrics["buckets"]:
    for label, status in (("completed", "end"), ("cancelled", "cancelled"), ("failed", "error")):
        check(bucket[label] == daily[bucket["day"], status], "daily total mismatch")
ids = [s["id"] for s in metrics["skills"]]
check(len(set(ids)) == len(ids) and set(ids) == {s for s, _ in skill_counts}, "skill IDs mismatch")
for item in metrics["skills"]:
    skill = item["id"]
    check(item["toolsOk"] == skill_counts[skill, "ok"] and
          item["toolsN"] - item["toolsOk"] == skill_counts[skill, "error"], "skill totals mismatch")
    check((item.get("latestFailedSession"), item.get("latestFailedTurn")) == last_failure.get(skill, (None, None)),
          "skill failure reference mismatch")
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
print(f"{events} events, {finished} finished turns, {len(calls)} tool results, {repairs} linked repair turns")
