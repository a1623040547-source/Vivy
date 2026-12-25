"""Check isolated lab evidence; a model turn count cannot establish semantic quality."""
from pathlib import Path
import re
import sys
from xml.etree import ElementTree

root = Path(sys.argv[1])
def require(ok, label):
    print("PASS" if ok else "FAIL", label)
    return bool(ok)

def texts(name):
    return [n.get("text") for n in ElementTree.parse(root/(name+".xml")).iter("node") if n.get("text")]

ok = True
for kind, action in (("edit", "commandExecution completed 0"), ("patch", "fileChange completed")):
    log = (root/("android-"+kind+".log")).read_text()
    ok &= require(all(t in log for t in (action,"1\t1\tnote.txt","turn completed","exact=true")), kind)
first, follow = texts("freshQA80"), texts("clarifyQA80")
turns = re.findall(r"core (\d+) (\w+)", (root/"turns80.log").read_text())
ok &= require(turns[:2]==[("1","answer")]*2 and first.count("Activity")==1 and follow.count("Activity")==2
              and not any(t in " ".join(follow) for t in ("migrationRequired","Resume","Paused")), "two chat turns")
ok &= require(turns[2:]==[("1","patch"),("2","answer")] and "Draft saved" in texts("freshSelf80"), "draft")
ok &= require(texts("beforeUpdate80")==texts("afterUpdate81"), "visible chat after update")
before, after = [(root/p).read_text().splitlines() for p in ("before80.txt","after81.txt")]
ok &= require(before[0]==after[0] and before[-1]==after[-1] and "versionCode=81 " in after[1], "app UID and first installation")
import json
expected = json.loads((root/"edits.json").read_text())
welcome = json.loads(expected["application/presentation/screen.json"])["welcome"]
ok &= require(welcome in texts("welcome81") and "ready" in " ".join(texts("status81")), "installed welcome and preflight")
ok &= require(first[-2]!=follow[-2], "follow-up differs from preceding answer")
ok &= require("/build export draft" not in texts("beforeUpdate80"), "export without manual command")
sys.exit(0 if ok else 1)
