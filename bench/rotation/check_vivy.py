"""Offline audit of the device enrollment run. Run in the candidate checkout."""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

root = Path(sys.argv[1])
first = int(sys.argv[2])
old = "97ac564e55a34697a3604a27c9e9d9e1a2505c79a0e2426e1989c7d60a9220ab"


def ui(label):
    return [n.get("text", "") for n in ET.parse(root / "ui" / f"{label}.xml").iter("node") if n.get("text")]


def command(*args):
    return subprocess.check_output(args, text=True)


events = (root / "issuer.log").read_text()
for event in ("CANCEL no proof", "INVALID proof rejected", "WRONG version rejected",
              "SENT invalid", "SENT wrong", "SENT replay", "SENT allow"):
    assert events.count(event)==1, event
for index in range(6):
    last = [s for s in ui(f"status{index}") if s.startswith(f"Build {first} ·")][-1]
    assert ("· ready" if index==5 else "migrationRequired") in last
assert len(set(re.findall(r"CODE \w+ ([a-f0-9]{20})",events)))==5
assert any("migrationRequired" in t for t in ui("restart"))
print("Five distinct sessions, four negative cases, one approval retained over restart")
history = None
identity = None
for number in range(first,first+3):
    apk=root / f"test{number}.apk"
    name=command("aapt","dump","badging",apk).splitlines()[0]
    assert name.startswith(f"package: name='app.vivy.android.dev' versionCode='{number}'")
    result=command("apksigner","verify","--min-sdk-version","28","--print-certs",apk)
    signer=re.findall(r"certificate SHA-256 digest: ([a-f0-9]{64})",result)
    assert len(signer)==1
    with zipfile.ZipFile(apk) as archive:
        assert not any(f.lower().endswith((".key",".p12",".keystore",".jks",".pem",".pk8")) for f in archive.namelist())
        payload=json.loads(archive.read("assets/source.json"))
        assert all(Path(k).read_bytes()==v.encode() for k,v in payload.items())
        assert not any(k.endswith(("/Issuer.java","/EnrollmentLab.java")) for k in payload)
    meta=(root/f"start{number}").read_text()
    assert f"versionCode={number} " in meta
    current=re.findall(r"(?:appId|firstInstallTime)=[^\n]+",meta)
    assert len(current)==2
    if number==first:
        assert signer==[old]
        identity=current
        baseline=payload
    else:
        assert current==identity and payload==baseline
        assert "past signatures:[" in meta and "flags: 5" in meta
        assert "Verified using v3 scheme (APK Signature Scheme v3): true" in command(
            "apksigner","verify","--min-sdk-version","28","--verbose",apk)
        chain=command("apksigner","lineage","--in",apk,"--print-certs")
        certs=re.findall(r"certificate SHA-256 digest: ([a-f0-9]{64})",chain)
        assert certs==[old,signer[0]] and signer[0]!=old
        assert history in (None,chain)
        history=chain
        for field,value in (("installed data","true"),("permission","true"),("rollback","false"),
                            ("shared UID","false"),("auth","false")):
            assert re.findall("Has "+field+r" capability\s*: (true|false)",chain)==[value,value]
        assert any(f"Exported Vivy-{number}.apk" in t for t in ui(f"after{number}"))
        assert any(t.startswith(f"Build {number} ·") and "· ready" in t for t in ui(f"ready{number}"))
    print(number,len(payload),apk.stat().st_size,hashlib.sha256(apk.read_bytes()).hexdigest(),signer[0])
print("Two updates retained data markers, identity",identity,"and exact approved signing history")

loss = root / "loss" / "loss.xml"
assert "signingMismatch" in loss.read_text()
assert "CONNECT ISSUER" not in (loss.parent / "repair.xml").read_text().upper()
print("A separate clean installation could neither sign nor enroll again")
