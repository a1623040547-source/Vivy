"""Check named secondary actions in a UI Automator XML or flat node JSON.

Use a settled screen with menus closed. Only name content actions, not primary
buttons, error recovery or dialog choices. Full-row taps need visual review too.
"""
import argparse
import json
import re
import xml.etree.ElementTree as ET
from pathlib import Path


def check(nodes, labels, reader=False):
    def bounds(n):
        return tuple(map(int, re.findall(r"-?\d+", n["bounds"])))

    def label(n):
        return n.get("text") or n.get("content-desc")

    def contains(outer, inner):
        a, b, c, d = outer
        x, y, z, w = inner
        return a <= x and b <= y and z <= c and w <= d

    def same_row(a, b):
        return (a[2] <= b[0] or b[2] <= a[0]) and b[1] <= (a[1]+a[3])/2 <= b[3]

    left, _, right, _ = bounds(nodes[0])
    taps = [bounds(n) for n in nodes if n.get("clickable") == "true"]
    errors = []
    if reader:
        web = [bounds(n) for n in nodes if n.get("class") == "android.webkit.WebView"]
        if not web:
            errors.append("Expected a loaded HTML preview")
        nodes = [n for n in nodes if not any(contains(box, bounds(n)) for box in web)]
        options = [bounds(n) for n in nodes if label(n) in ("Document options", "文档选项")]
        backs = [bounds(n) for n in nodes if label(n) in ("Back", "返回")]
        if len(options) != 1 or not any(same_row(options[0], b) for b in backs):
            errors.append("Expected document options in the Back toolbar")
        if any(label(n) in ("Read text", "阅读文字", "Reply in chat", "在对话中引用") for n in nodes):
            errors.append("Document actions must live inside the closed menu")
    for name in labels:
        matches = [bounds(n) for n in nodes if label(n) == name]
        if len(matches) != 1:
            errors.append(f"{name}: expected one visible action")
            continue
        targets = [r for r in taps if contains(r, matches[0])]
        if not targets:
            errors.append(f"{name}: no hit target")
            continue
        hit = min(targets, key=lambda r: (r[2]-r[0])*(r[3]-r[1]))
        if hit[0]-left < right-hit[2] and hit[2]-hit[0] < .8*(right-left):
            if not any(label(n) and same_row(hit, bounds(n)) for n in nodes):
                errors.append(f"{name}: isolated leading action at {hit}")
    return errors


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dump", type=Path)
    parser.add_argument("actions", nargs="*")
    parser.add_argument("--reader", action="store_true")
    args = parser.parse_args()
    if not args.reader and not args.actions:
        parser.error("Supply visible action labels or --reader")
    data = args.dump.read_text().strip()
    nodes = [n.attrib for n in ET.fromstring(data).iter("node")] if data.startswith("<") else json.loads(data)
    problems = check(nodes, args.actions, args.reader)
    if problems:
        raise SystemExit("\n".join(problems))
    print("Secondary action placement passed")
