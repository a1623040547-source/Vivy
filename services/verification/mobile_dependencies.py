"""Compare signed APKs exported from the same Vivy host with and without ZXing."""
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import sys
import zipfile


def definitions(data):
    """Read DEX class_defs, excluding method references and the bundled source snapshot."""
    if not data.startswith(b"dex\n"):
        raise ValueError("Expected standard DEX")
    def word(offset):
        return struct.unpack_from("<I", data, offset)[0]
    strings, types = word(60), word(68)
    for i in range(word(96)):
        type_id = word(word(100) + i * 32)
        string_id = word(types + type_id * 4)
        offset = word(strings + string_id * 4)
        while data[offset] & 128:
            offset += 1
        start = offset + 1
        yield data[start:data.index(b"\0", start)]


def inspect(path):
    cert = subprocess.check_output(["apksigner", "verify", "--print-certs", path], text=True)
    signer, = [line for line in cert.splitlines() if "certificate SHA-256 digest:" in line]
    badging = subprocess.check_output(["aapt2", "dump", "badging", path], text=True)
    manifest = subprocess.check_output(["aapt2", "dump", "xmltree", path,
                                        "--file", "AndroidManifest.xml"], text=True)
    resources = subprocess.check_output(["aapt2", "dump", "resources", path], text=True)
    with zipfile.ZipFile(path) as apk:
        names = apk.namelist()
        assert len(set(names)) == len(names)
        assert not any("maven-v1" in n or n.endswith((".pom", ".aar")) for n in names)
        assert sorted(n for n in names if n.endswith(".jar")) == ["assets/apksig.jar", "assets/xz.jar"]
        kit = apk.read("assets/kit.xz")
        source = json.loads(apk.read("assets/source.json"))
        lock = json.loads(source.pop("application/native-libraries.json", "{}"))
        classes = {c for n in names if n.startswith("classes") and n.endswith(".dex")
                   for c in definitions(apk.read(n))}
        print(path, Path(path).stat().st_size, "bytes", "kit", len(kit),
              "compressed dex", sum(i.compress_size for i in apk.infolist() if i.filename.endswith(".dex")),
              "locked artifacts including POMs", len(lock.get("sha256", {})))
        evidence = [
            b"Lcom/journeyapps/barcodescanner/CaptureActivity;" in classes,
            b"Lcom/google/zxing/MultiFormatReader;" in classes,
            b"Lcom/google/zxing/client/android/R$layout;" in classes,
            "com.journeyapps.barcodescanner.CaptureActivity" in manifest,
            "android.permission.CAMERA" in badging,
            "layout/zxing_capture" in resources,
        ]
        print("AAR, transitive JAR, R, activity, permission, layout", evidence)
        return (signer, badging.splitlines()[0], hashlib.sha256(kit).digest(), source), lock, evidence


if __name__ == "__main__":
    baseline, candidate = map(Path, sys.argv[1:])
    before, _, old = inspect(baseline)
    after, lock, new = inspect(candidate)
    assert before == after, "Host sources, signer, version or embedded toolchain differ"
    assert not any(old) and all(new)
    assert "com.google.zxing:core:3.4.1@jar" in lock["sha256"]
    assert "com.journeyapps:zxing-android-embedded:4.3.0@aar" in lock["sha256"]
    print("APK delta", candidate.stat().st_size - baseline.stat().st_size, "bytes")
