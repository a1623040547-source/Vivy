"""Replay the local interaction of a model-delivered document on an isolated Android fixture."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

def matches_target(node, package, text, *, tap):
    return (node.get("package") == package
            and text in (node.get("text"), node.get("content-desc"))
            and node.get("visible-to-user") != "false"
            and (not tap or node.get("enabled") == "true"))


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("serial")
    p.add_argument("filename")
    p.add_argument("control")
    p.add_argument("result")
    p.add_argument("output",type=Path)
    p.add_argument("--package",default="app.vivy.android.dev")
    args=p.parse_args()
    if not re.fullmatch(r"emulator-\d+",args.serial):
        p.error("Use an isolated emulator with synthetic history")
    args.output.mkdir(mode=0o700,exist_ok=False)
    events=[]
    def adb(*cmd):
        return subprocess.check_output(["adb","-s",args.serial,*cmd],timeout=15)
    def locate(text, *, tap):
        deadline=time.monotonic()+12
        while time.monotonic()<deadline:
            raw=adb("exec-out","uiautomator","dump","/dev/tty")
            if b"</hierarchy>" in raw:
                nodes=ET.fromstring(raw[:raw.index(b"</hierarchy>")+12]).iter("node")
                matches=[n for n in nodes if matches_target(n,args.package,text,tap=tap)]
                if len(matches)>1:raise RuntimeError("Ambiguous fixture")
                if matches:return [int(n) for n in re.findall(r"-?\d+",matches[0].get("bounds"))]
            time.sleep(.25)
        raise AssertionError("Expected state not observed")
    for phase,target in [("entry",args.filename),("ready",args.control),("changed",args.result),("return",args.filename)]:
        tap=phase in ("entry","ready")
        b=locate(target,tap=tap)
        frame=adb("exec-out","screencap","-p")
        if not frame.startswith(bytes([137])+b"PNG"): raise RuntimeError("No screenshot")
        (args.output/(phase+".png")).write_bytes(frame)
        events.append(dict(phase=phase,observed_ns=time.monotonic_ns(),bounds=b,sha256=hashlib.sha256(frame).hexdigest()))
        (args.output/"events.json").write_text(json.dumps(events,indent=2))
        if tap:
            x,y,r,t=b
            adb("shell","input","tap",str((x+r)//2),str((y+t)//2))
        elif phase=="changed":adb("shell","input","keyevent","BACK")
    print("Verified document entry, changed control and return. Model choice and feedback receipt require separate checks.")

if __name__=="__main__":main()
