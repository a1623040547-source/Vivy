"""Offline acceptance on a disposable Android emulator with a controlled reply.

Run from the visible role chat after the fixture responds. Only a known synthetic
message may be used. No clip is inspected by either the driver or the editor.
"""
import hashlib
import os
import re
import subprocess
import sys
import time
from xml.etree import ElementTree

serial = os.environ["ANDROID_SERIAL"]
role, profile, sample = sys.argv[1:]
if not re.fullmatch(r"emulator-\d+", serial) or not profile.isdecimal() or int(profile) < 10:
    raise SystemExit("An isolated test emulator and secondary test profile are required")
if role not in {"Ophelia", "Matsumoto"}:
    raise SystemExit("Expected role name")
fixtures = {
    "rich": ("Amber station", "**Amber** station\n\n> Near the river\n\n- Maple\n- Pine"),
    "long": ("Juniper", "**Juniper**\n\n" + "\n".join(
        f"Line {i} • 北极星 — sample 🧭" for i in range(65)) + "\n\nEnd"),
    "resume": ("Receipt Fresh901", "Receipt Fresh901"),
}
marker, expected = fixtures[sample]


def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *map(str, args)], timeout=20)


def shell(*args):
    return adb("shell", *args).decode().strip()


def screen(package):
    if shell("am", "get-current-user") != profile:
        raise SystemExit("Test profile changed")
    data = adb("exec-out", "uiautomator", "dump", "/dev/tty")
    tree = ElementTree.fromstring(data[:data.index(b"</hierarchy>") + len(b"</hierarchy>")])
    return [n.attrib for n in tree.iter("node") if n.get("package") == package]


def bounds(n):
    return list(map(int, re.findall(r"\d+", n["bounds"])))


app = screen("app.vivy.android.dev")
if not any(n["text"] == role for n in app):
    raise SystemExit("Wrong chat page")
if any(n["content-desc"] == "Copy reply" for n in app):
    raise SystemExit("Unexpected permanent reply action")
# Press inside the bubble inset, outside the native text selection surface.
# The fixture marker must be visible, not just another block in a long reply.
targets = [n for n in app if n["text"].startswith(marker)]
if len(targets) != 1:
    raise SystemExit("Scroll to the unique synthetic response before testing")
x, y, right, bottom = bounds(targets[0])
density = int(re.findall(r"density: (\d+)", shell("wm","density"))[-1])
px, py = x-round(6*density/160), (y+bottom)//2
if px <= 0 or py <= 0:
    raise SystemExit("Fixture has no visible inset")
shell("input", "swipe", px, py, px, py, 800)
time.sleep(.5)
actions = [n for n in screen("app.vivy.android.dev")
           if n["text"] == "Copy reply" and n["enabled"] == "true"]
if len(actions) != 1:
    raise SystemExit("Missing or ambiguous contextual reply action")
x, y, right, bottom = bounds(actions[0])
shell("input", "tap", (x+right)//2, (y+bottom)//2)
time.sleep(.4)
editor = "dev.synthetic.pastecheck"
shell("am", "start", "--user", profile, "-n", editor+"/.Paste")
try:
    if not any(n["class"] == "android.widget.EditText" and n["focused"] == "true"
               and not n["text"] for n in screen(editor)):
        raise SystemExit("Fresh independent editor required")
    shell("input", "keyevent", "279")
    digest = hashlib.sha256(expected.encode()).hexdigest()
    if not any(n["text"] == "Landed " + digest for n in screen(editor)):
        raise SystemExit("Paste did not match the complete source")
    print("PASS", role, sample, len(expected.encode()), "bytes", digest)
finally:
    shell("input", "keyevent", "BACK")
