"""Check XML observations from Vivy's isolated Android executor smoke run, without device access.

Pass a directory with one UI Automator dump per named action. The first run
saves note and size, then the next build must read them without setup. For
'interrupt' stop the fixture process during wait, relaunch in the same chat
and ask for status. For 'cancel' use the visible Stop button during wait.
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

def check(root, label, command, expected):
    nodes = ET.parse(root / (label + ".xml")).iter("node")
    rows = [n.get("text") for n in nodes if n.get("package") == "app.vivy.android.dev"
            and n.get("class") == "android.widget.TextView" and n.get("text")]
    index = max(i for i, text in enumerate(rows) if text == "/exec " + command)
    result = rows[index+1]
    if not re.fullmatch(expected, result, re.S):
        raise ValueError("Unexpected receipt for " + label)
    print(label, result.splitlines()[0])

if __name__ == "__main__":
    root = Path(sys.argv[1])
    ok = r"ok · \d+ ms\n"
    for step in [
        ("put", "git put note hello world", ok+"saved note"),
        ("other", "web get note", r"missing · \d+ ms.*"),
        ("upper", "git upper note", ok+"HELLO WORLD"),
        ("define", "git define size input.length", ok+"saved size"),
        ("run", "git run size note", ok+"11"),
        ("timeout", "git wait 12", r"timeout · \d+ ms.*"),
        ("paused", "git status", ok+r"wait · interrupted · .*"),
        ("resume", "git resume", ok+"done"),
        ("aftercancel", "git status", ok+r"wait · cancelled · .*"),
        ("retained", "git run size note", ok+"11"),
        ("separate", "web get note", r"missing · \d+ ms.*"),
        ("shell64", "git words note", ok+"2"),
        ("after64", "git info", ok+r"policy=private .*"),
    ]:
        check(root, *step)
