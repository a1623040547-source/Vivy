"""Offline counterexamples, English synthetic fixture only. No replay result is a design verdict."""
import argparse
import hashlib
import json
from pathlib import Path
import re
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


def review(folder, apk):
    sha = hashlib.sha256(apk.read_bytes()).hexdigest()
    if (folder / "apk.sha256").read_text().strip() != sha:
        raise ValueError("wrong installed APK")
    sheet, chat, grid, core, git = (read(folder, n) for n in
        ("attachments", "modes", "grid", "Vivy Core", "Git"))
    cases = {
        "materials-only": {"Photos", "Files"} <= sheet and not {"Plan mode", "Reasoning effort"} & sheet,
        "plan-and-high-in-header": any("Plan mode on" in s and "High" in s for s in chat)
            and "Add attachments" in chat and "Reasoning · High" not in chat,
        "chat-tool-not-launcher": {"Vivy Core", "Skill Creator", "Android UI Preview", "Git", "Web browser"} <= grid
            and "Image Studio" not in grid,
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
