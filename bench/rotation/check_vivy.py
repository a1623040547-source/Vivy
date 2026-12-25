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


events = (root / "pair.log").read_text()
assert len(set(re.findall(r"CODE \w+ ([a-f0-9]{20})",events)))==3
assert "PROOF cancel" not in events
assert "PROOF deny\nAPPROVED false" in events and "PROOF allow\nAPPROVED true" in events
assert "Rejected wrong proof, session, version, replay and modified grant" in (root/"negative.log").read_text()
assert "old denied, new granted" in (root/"control2.log").read_text()
for index in (1,2):
    last = [s for s in ui(f"status{index}") if s.startswith(f"Build {first} ·")][-1]
    assert ("· ready" if index==2 else "migrationRequired") in last
assert "DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" in (root/"start107").read_text()
print("HTTPS cancellation, refusal, approval after restart and negative controls verified")
platform_only = sys.argv[3:] == ["--platform-only"]
assert sys.argv[3:] in ([],["--platform-only"])
metadata = root / "cert" if platform_only else root
assert (root/"wrong.log").read_text().count("403 Forbidden")==3
history = None
identity = None
failed_checks = []
for number in range(first,first+(2 if platform_only else 3)):
    apk=root / f"test{number}.apk"
    assert "DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" not in command("aapt","dump","permissions",apk)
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
    meta=(metadata/f"start{number}").read_text()
    assert f"versionCode={number} " in meta
    current=re.findall(r"(?:appId|firstInstallTime)=[^\n]+",meta)
    assert len(current)==2
    if number==first:
        assert signer==[old]
        assert current==re.findall(r"(?:appId|firstInstallTime)=[^\n]+",(metadata/"start107").read_text())
        identity=current
        baseline=payload
    else:
        assert current==identity and payload==baseline
        assert "past signatures:[" in meta and "flags: 1" in meta
        assert "Verified using v3 scheme (APK Signature Scheme v3): true" in command(
            "apksigner","verify","--min-sdk-version","28","--verbose",apk)
        chain=command("apksigner","lineage","--in",apk,"--print-certs")
        certs=re.findall(r"certificate SHA-256 digest: ([a-f0-9]{64})",chain)
        assert certs==[old,signer[0]] and signer[0]!=old
        assert history in (None,chain)
        history=chain
        for field,value in (("installed data","true"),("permission","false"),("rollback","false"),
                            ("shared UID","false"),("auth","false")):
            assert re.findall("Has "+field+r" capability\s*: (true|false)",chain)==[value,value]
        if platform_only:
            assert "Build 107 ·" in (metadata / f"after{number}.xml").read_text()
            assert "signingMismatch" in (metadata / f"status{number}.xml").read_text()
        else:
            assert "installerPackageName=app.vivy.android.dev" in meta
            texts=ui(f"after{number}")
            # Prior successful turns can still be visible above the current update.
            marker=f"Vivy {number} built and verified."
            latest=max(i for i,t in enumerate(texts) if t.startswith(marker))
            receipts=[t for t in texts[latest+1:] if "Installed" in t]
            if not receipts or "Installed. Saved checks passed." not in receipts[-1]:
                failed_checks.append((number,receipts[-1] if receipts else "missing receipt"))
            assert any(t.startswith(f"Build {number} ·") and "· ready" in t for t in ui(f"ready{number}"))
    print(number,len(payload),apk.stat().st_size,hashlib.sha256(apk.read_bytes()).hexdigest(),signer[0])
if platform_only:
    print("Platform rotation on separate AVD only. Missing key refused. App install and second signing NOT assessed.")
else:
    if failed_checks:
        raise SystemExit(f"Post-install checks failed: {failed_checks}")
    print("Two updates retained data markers, identity",identity,"and exact approved signing history")
