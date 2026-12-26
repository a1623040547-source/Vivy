"""Compare two isolated Vivy APKs to an independently supplied expected tree."""
import hashlib
import json
import re
import subprocess
import sys
import zipfile
from pathlib import Path


def inspect(apk):
    cert = subprocess.check_output(["apksigner", "verify", "--print-certs", apk], text=True)
    fingerprints = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)$", cert, re.M)
    if len(fingerprints) != 1:
        raise ValueError("Expected a single signer")
    manifest = subprocess.check_output(["aapt", "dump", "badging", apk], text=True)
    package, version = re.match(r"package: name='([^']+)' versionCode='(\d+)'", manifest).groups()
    with zipfile.ZipFile(apk) as z:
        identity = "assets/public-dev.p12"
        if z.namelist().count(identity) != 1 or z.read(identity) != (Path(__file__).resolve().parents[2]/"development/public-dev.p12").read_bytes():
            raise ValueError("Wrong public development identity")
        if any(k != identity and k.lower().endswith((".jks", ".keystore", ".p12", ".pk8", ".pem")) for k in z.namelist()):
            raise ValueError("Unexpected key material or certificate file")
        if z.namelist().count("assets/source.json") != 1 or not z.read("classes.dex").startswith(b"dex"):
            raise ValueError("Missing source tree or executable")
        source = json.loads(z.read("assets/source.json"))
    print(package, version, len(source), apk.stat().st_size, hashlib.sha256(apk.read_bytes()).hexdigest())
    return package, int(version), fingerprints[0], source


a, b, expected = map(Path, sys.argv[1:])
app, code, cert, old = inspect(a)
target, next_code, signer, new = inspect(b)
if app != "app.vivy.android.dev" or target != app or signer != cert or next_code != code + 1:
    raise ValueError("Update identity mismatch")
edits = json.loads(expected.read_text())
changed = sorted(k for k in old.keys() | new.keys() if old.get(k) != new.get(k))
print("Changed paths", changed)
if not changed or changed != sorted(edits) or new != {**old, **edits}:
    raise ValueError("Source tree does not match the expected change")
print("Verified exported source and upgrade identity")
