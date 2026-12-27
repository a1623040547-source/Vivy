"""Offline counterexamples, English synthetic fixture only. No replay result is a design verdict."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import xml.etree.ElementTree as ET


def read(folder, name):
    root = ET.parse(folder / (name + ".xml"))
    image = (folder / (name + ".png")).read_bytes()
    if not image.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError(name)
    nodes = [n for n in root.iter("node") if n.get("package") == "app.vivy.android.dev"]
    if not nodes:
        raise ValueError("not in app: " + name)
    return {s for n in nodes for s in (n.get("text"), n.get("content-desc")) if s}


def vertical(folder, name, label):
    # UIAutomator bounds and the full PNG use the same physical screen coordinates.
    image = (folder / (name + ".png")).read_bytes()
    height = struct.unpack(">I", image[20:24])[0]
    for n in ET.parse(folder / (name + ".xml")).iter("node"):
        if n.get("package") != "app.vivy.android.dev":
            continue
        if label in (n.get("text"), n.get("content-desc")):
            _, top, _, bottom = map(int, re.findall(r"-?\d+", n.get("bounds")))
            if 0 <= top < bottom <= height:
                return (top + bottom) / (2 * height)
    raise ValueError(f"{name}: missing or clipped {label}")


def review(folder, apk):
    sha = hashlib.sha256(apk.read_bytes()).hexdigest()
    if (folder / "apk.sha256").read_text().strip() != sha:
        raise ValueError("wrong installed APK")
    sheet, chat, grid, core, git = (read(folder, n) for n in
        ("attachments", "modes", "grid", "Vivy Core", "Git"))
    titles = {"Vivy Core", "Skill Creator", "Git", "Web browser"}
    menus = [read(folder, title+" menu") for title in titles]
    views = [read(folder, title) for title in titles] + menus + [grid, chat]
    legacy = {"Use in this chat", "Try in chat", "This chat", "Android UI Preview",
              "Image Studio", "Image generation", "Remove from this chat"}
    cases = {
        "materials-only": {"Photos", "Files"} <= sheet and not {"Plan mode", "Reasoning effort"} & sheet,
        "choices-above-fold": vertical(folder,"options","Plan mode") < .5
            and vertical(folder,"strength","Default") < .5,
        "drawer-search-first": vertical(folder,"sidebar","Search chats or paths")
            < vertical(folder,"sidebar","Workspace") < vertical(folder,"sidebar","Connection"),
        "plan-and-high-in-header": any("Plan mode on" in s and "High" in s for s in chat)
            and "Add attachments" in chat and "Reasoning · High" not in chat,
        "spaces": titles <= grid and all("Develop this skill" in menu for menu in menus),
        "no-manual-activation-or-debugger": all(not legacy.intersection(view) for view in views),
        "core": "Agent" in core and "Counter demo" not in core,
        "disconnected-git": "Connect GitHub" in git and not any(re.match(r"Example\b", s) for s in git)
    }
    return dict(sha256=sha, observations=cases, visual_review="required")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("folder", type=Path)
    p.add_argument("apk", type=Path)
    args = p.parse_args()
    result = review(args.folder, args.apk)
    print(json.dumps(result, indent=2))
    raise SystemExit(0 if all(result["observations"].values()) else 1)
