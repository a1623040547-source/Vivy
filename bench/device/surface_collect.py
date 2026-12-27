"""Synthetic English emulator only. Start in an ordinary chat, High available, Plan off."""
import argparse
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET


def collect(serial, folder):
    def adb(*args):
        return subprocess.check_output(["adb", "-s", serial, *args], timeout=40)

    if not re.fullmatch("emulator-[0-9]+", serial) or adb("emu","avd","name").splitlines()[0] != b"IndependentQA":
        raise SystemExit("Use a disposable IndependentQA AVD with synthetic data.")
    pkg = "app.vivy.android.dev"
    def identity():
        path = adb("shell","pm","path",pkg).decode().strip().removeprefix("package:")
        if not re.fullmatch(r"/data/app/[a-zA-Z0-9._~=/+-]+/base.apk", path):
            raise ValueError("unexpected package path")
        return adb("shell","sha256sum",path).split()[0]

    digest = identity()
    folder.mkdir(exist_ok=False)
    def view():
        for _ in range(4):
            raw = adb("exec-out","uiautomator","dump","/dev/tty")
            if b"</hierarchy>" in raw:
                raw = raw.split(b"</hierarchy>")[0] + b"</hierarchy>"
                nodes = [n for n in ET.fromstring(raw).iter("node") if n.get("package")==pkg]
                if nodes and not any(n.get("password")=="true" for n in nodes):
                    return raw, nodes
            time.sleep(.35)
        raise RuntimeError("not a test app surface")

    def tap(prefix):
        _, nodes = view()
        found = [n for n in nodes if any(n.get(k,"").startswith(prefix) for k in ("text","content-desc"))]
        if len(found)!=1:
            raise RuntimeError((prefix,len(found)))
        a,b,c,d = map(int,re.findall(r"\d+",found[0].get("bounds")))
        adb("shell","input","tap",str((a+c)//2),str((b+d)//2))
        time.sleep(.55)

    def snap(label):
        raw,_ = view()
        (folder/(label+".xml")).write_bytes(raw)
        (folder/(label+".png")).write_bytes(adb("exec-out","screencap","-p"))

    def back():
        adb("shell","input","keyevent","BACK")
        time.sleep(.55)

    snap("chat")
    tap("Add attachments")
    snap("attachments")
    back()
    tap("Chat options")
    snap("options")
    tap("Reasoning effort")
    snap("strength")
    tap("High")
    tap("Chat options")
    tap("Plan mode")
    back()
    snap("modes")
    tap("Open sidebar")
    snap("sidebar")
    tap("Skills")
    snap("grid")
    for title in ["Vivy Core","Git","Skill Creator","Web browser"]:
        tap(title)
        snap(title)
        tap("Skill options")
        snap(title+" menu")
        back()
        back()
    if identity()!=digest:
        raise RuntimeError("package changed during capture")
    (folder/"apk.sha256").write_bytes(digest+b"\n")


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("serial")
    p.add_argument("folder",type=Path)
    args=p.parse_args()
    collect(args.serial,args.folder)
