"""Materialize the dependency-only Android compiler kit from AGP task outputs."""

import json
import re
import shutil
import struct
import subprocess
import sys
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


def require(condition, message):
    if not condition:
        raise ValueError(message)


def add(archive, name, data):
    require(name not in archive.NameToInfo, f"Duplicate entry {name}")
    entry = ZipInfo(name, (1981, 1, 1, 0, 0, 0))
    archive.writestr(entry, data, ZIP_DEFLATED, compresslevel=9)


def library_classes(data):
    # Check class_defs. Type references to R are expected in the DEX.
    def word(offset):
        return struct.unpack_from("<I", data, offset)[0]

    require(data[:4] == b"dex\n", "Unexpected DEX format")
    strings, types, count, start = map(word, (60, 68, 96, 100))
    for index in range(count):
        type_id = word(start + index * 32)
        name_id = word(types + type_id * 4)
        offset = word(strings + name_id * 4)
        while data[offset] & 128:
            offset += 1
        yield data[offset + 1:data.index(0, offset + 1)].decode("utf-8", "replace")


def export(inputs, kit, work):
    namespace = inputs["namespace"]
    app = namespace.replace(".", "/") + "/"
    resource = re.compile(r"/R(?:[$][^/]*)?[.]class$")
    api, runtime = kit / "api", kit / "runtime"
    api.mkdir(parents=True, exist_ok=True)
    runtime.mkdir(exist_ok=True)
    jars = [Path(path) for path in inputs["api"]]
    dexes = [Path(path) for path in inputs["runtime"]]
    require(jars and dexes and inputs["libs"], "Incomplete dependency outputs")
    api_names = [f"{index:03d}-{jar.name}" for index, jar in enumerate(jars)]
    dex_names = ["classes.dex"] + [f"classes{i}.dex" for i in range(2, len(dexes) + 1)]
    require(sorted(path.name for path in dexes) == sorted(dex_names), "Missing DEX")
    for folder, names in ((api, api_names), (runtime, dex_names)):
        require(all(p.name in names and not p.is_symlink() for p in folder.iterdir()),
                f"Unexpected previous outputs in {folder}. Use a clean kit directory.")

    for jar, name in zip(jars, api_names):
        with ZipFile(jar) as src:
            require(not any(p.startswith(app) for p in src.namelist()), f"App code in {jar}")
            if not any(resource.search(p) for p in src.namelist()):
                shutil.copyfile(jar, api / name)
                continue
            # R stubs would shadow the symbols produced by aapt2 on the phone.
            with ZipFile(api / name, "w") as dest:
                for item in src.infolist():
                    if not item.is_dir() and not resource.search(item.filename):
                        add(dest, item.filename, src.read(item))

    classes = set()
    for dex in dexes:
        for name in library_classes(dex.read_bytes()):
            require(not name.startswith("L" + app) and not re.search(r"/R(?:[$].*)?;$", name),
                    f"Application or R class in dependencies: {name}")
            require(name not in classes, f"Duplicate DEX class {name}")
            classes.add(name)
        shutil.copyfile(dex, runtime / dex.name)

    with ZipFile(inputs["symbols"]) as symbols:
        packages = {p[:-8].replace("/", ".") for p in symbols.namelist() if p.endswith("/R.class")}
    packages.discard(namespace)
    require(packages, "No dependency resources")
    (kit / "packages.txt").write_text("".join(p + "\n" for p in sorted(packages)), encoding="utf-8")

    # Precompiled dependency files contain absolute Gradle cache paths. Compile
    # the originals from relative paths and retain AGP's merged values tables.
    with ZipFile(work / "raw.zip", "w") as raw:
        for path in sorted(map(Path, inputs["raw"])):
            add(raw, f"{path.parent.name}/{path.name}", path.read_bytes())
    subprocess.run([inputs["aapt"], "compile", "--zip", "raw.zip", "-o", "compiled.zip"],
                   cwd=work, check=True)
    with ZipFile(work / "compiled.zip") as compiled, ZipFile(kit / "libs.zip", "w") as libs:
        for path in sorted(map(Path, inputs["libs"]), key=lambda p: p.name):
            data = path.read_bytes() if path.name.endswith(".arsc.flat") else compiled.read(path.name)
            add(libs, path.name, data)
    with ZipFile(inputs["resources"]) as merged, ZipFile(kit / "resources.jar", "w") as out:
        for entry in sorted(merged.namelist()):
            add(out, entry, merged.read(entry))
        require(inputs["nativeLibs"], "No ARM64 native libraries")
        for path in sorted(map(Path, inputs["nativeLibs"])):
            add(out, f"lib/arm64-v8a/{path.name}", path.read_bytes())
    print(f"{len(jars)} API jars, {len(classes)} runtime classes, {len(packages)} R namespaces")


if __name__ == "__main__":
    manifest = Path(sys.argv[1])
    export(json.loads(manifest.read_text(encoding="utf-8")), Path(sys.argv[2]), manifest.parent)
