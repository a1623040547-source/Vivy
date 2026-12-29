"""Prepare the headless Android compiler inputs from pinned Termux packages."""
import argparse
import hashlib
import json
import lzma
import sys
import zipfile
from pathlib import Path
import re
import shutil
import struct
import subprocess
import tempfile
import urllib.request

MODULES = ("java.base,java.compiler,java.datatransfer,java.xml,java.prefs,java.desktop,"
           "java.instrument,java.logging,java.management,java.security.sasl,java.naming,"
           "java.transaction.xa,java.sql,jdk.compiler,jdk.crypto.ec,jdk.management,"
           "jdk.unsupported,jdk.zipfs")
SYSTEM = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libz.so", "libandroid.so"}


def check_elf(name, data):
    if data[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", data, 18)[0] != 183:
        raise ValueError(f"{name}: expected ARM64 ELF")
    offset = struct.unpack_from("<Q", data, 32)[0]
    size, count = struct.unpack_from("<HH", data, 54)
    loads = 0
    for index in range(count):
        kind, _, file, address, _, _, _, align = struct.unpack_from("<IIQQQQQQ", data, offset + index * size)
        if kind == 1:
            loads += 1
            if align < 16384 or align & (align - 1) or (address - file) % align:
                raise ValueError(f"{name}: PT_LOAD {index} incompatible with 16 KiB pages")
    if not loads:
        raise ValueError(f"{name}: missing PT_LOAD")


def verify(kit):
    for name in ("libaapt2.so", "libjrun.so"):
        check_elf(name, (kit / "jniLibs/arm64-v8a" / name).read_bytes())
    assets = kit / "assets"
    archive = assets / "kit.xz"
    if hashlib.sha256(archive.read_bytes()).hexdigest() != (assets / "kit.id").read_text().strip():
        raise ValueError("Bad compiler kit digest")
    with tempfile.TemporaryFile() as raw:
        with lzma.open(archive) as stream:
            shutil.copyfileobj(stream, raw, 1024 * 1024)
        with zipfile.ZipFile(raw) as contents:
            if not any(n.startswith("api/") and "jsch-2.28.10" in n
                       for n in contents.namelist()):
                raise ValueError("Missing SSH dependency. Re-export the mobile kit and rerun package.py.")
            names = [n for n in contents.namelist() if n.startswith("jre/lib/") and ".so" in n]
            for required in ("jre/lib/libjli.so", "jre/lib/server/libjvm.so", "jre/lib/libandroid-spawn.so"):
                if required not in names:
                    raise ValueError("Missing " + required)
            for name in names:
                check_elf(name, contents.read(name))
    print(f"Checked 16 KiB ELF segments in both executables and {len(names)} compiler libraries")


def fetch(cache, url, digest):
    target = cache / digest
    if not target.exists():
        with urllib.request.urlopen(url, timeout=90) as response, tempfile.NamedTemporaryFile(dir=cache, delete=False) as tmp:
            shutil.copyfileobj(response, tmp)
        Path(tmp.name).replace(target)
    if hashlib.sha256(target.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Unverified compiler dependency: {url}")
    return target


def prepare(args, root):
    cache, out = args.cache.resolve(), args.out.resolve()
    cache.mkdir(exist_ok=True, parents=True)
    out.mkdir(exist_ok=True, parents=True)
    lock = json.loads(Path(__file__).with_suffix(".lock.json").read_text())
    notices = []
    for source, digest in lock.items():
        if source.startswith("https://"):
            notices.append(fetch(cache, source, digest).read_text())
            continue
        deb = fetch(cache, args.mirror.rstrip("/") + "/" + source, digest)
        with (root / "data.tar.xz").open("wb") as data:
            subprocess.run(["bsdtar", "-xOf", deb, "data.tar.xz"], stdout=data, check=True)
        subprocess.run(["bsdtar", "-xf", root / "data.tar.xz", "-C", root], check=True)
    prefix = root / "data/data/com.termux/files/usr"
    lib = prefix / "lib"
    for f in sorted((prefix / "share/doc").glob("*/*")):
        if f.name in {"copyright", "LICENSE"}:
            notices.append(f.parent.name + "\n" + f.read_text(errors="replace"))
    (out / "NOTICE.txt").write_text("\n\n".join(notices))
    # The prelinked spawn library still uses 4 KiB LOAD segments.
    subprocess.run([args.bin / "aarch64-linux-android28-clang", "-shared", "-s",
                    "-Wl,-z,max-page-size=16384,-soname,libandroid-spawn.so,--whole-archive",
                    lib / "libandroid-spawn.a", "-Wl,--no-whole-archive", "-o", lib / "libandroid-spawn.so"], check=True)
    jre = out / "jre"
    subprocess.run([args.jlink, "--module-path", lib / "jvm/java-17-openjdk/jmods",
                    "--add-modules", MODULES, "--output", jre, "--no-header-files",
                    "--no-man-pages", "--strip-debug"], check=True)
    # No window system, sound or native desktop image codecs in compiler processes.
    for name in ("fontmanager", "javajpeg", "jsound", "lcms", "splashscreen", "awt_xawt", "jawt"):
        (jre / "lib" / f"lib{name}.so").unlink()
    aapt = out / "aapt2"
    shutil.copyfile(prefix / "bin/aapt2", aapt)
    pending = [aapt, *sorted(jre.rglob("*.so"))]
    seen = SYSTEM | {p.name for p in pending}
    while pending:
        binary = pending.pop()
        check_elf(binary.name, binary.read_bytes())
        dynamic = subprocess.check_output([args.bin / "llvm-readelf", "-d", binary], text=True)
        for name in re.findall(r"NEEDED.*?\[(.*?)\]", dynamic):
            if name in seen:
                continue
            if Path(name).name != name:
                raise ValueError(name)
            seen.add(name)
            target = jre / "lib" / name
            shutil.copyfile(lib / name, target)
            pending.append(target)


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--verify":
        verify(Path(sys.argv[2]))
        sys.exit(0)
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("bin", "jlink", "cache", "out"):
        parser.add_argument("--" + key, type=Path, required=True)
    parser.add_argument("--mirror", default="https://packages.termux.dev/apt/termux-main")
    with tempfile.TemporaryDirectory() as root:
        prepare(parser.parse_args(), Path(root))
