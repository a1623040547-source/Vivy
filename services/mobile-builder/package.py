"""Prepare the embedded ARM64 compiler for the Vivy Android build."""

import argparse
import hashlib
import io
import lzma
import os
import shutil
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile

src = Path(__file__).resolve().parent
sdk = Path(os.environ["ANDROID_HOME"])
tools = sdk / "build-tools/36.0.0"
platform = sdk / "platforms/android-36/android.jar"
repo = (
    Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    / "caches/modules-2/files-2.1"
)


def dependency(name):
    return next(repo.glob("*/*/*/*/" + name + ".jar"))


def external(value):
    p = Path(value).resolve()
    if p == src.parents[1] or src.parents[1] in p.parents:
        raise ValueError("Use an external build directory")
    return p


def add(archive, path, name):
    # Let one dictionary span the class files. Restore each compact jar only
    # once, in a stream on the device, without keeping an expanded second copy.
    if name.endswith(".jar") and path.stat().st_size > 32768:
        with ZipFile(path) as jar:
            names = jar.namelist()
            signed = any(
                n.upper().endswith((".RSA", ".DSA", ".EC", ".SF")) for n in names
            )
            if not signed and len(set(names)) == len(names):
                data = io.BytesIO()
                with ZipFile(data, "w", ZIP_STORED) as flat:
                    for n in names:
                        flat.writestr(n, jar.read(n))
                archive.writestr(name + ".flat", data.getbuffer())
                return
    archive.write(path, name)


def kit(output, libraries, java):
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        raw = Path(tmp) / "kit.zip"
        contents(raw, libraries, java)
        with raw.open("rb") as source, lzma.open(output, "wb", preset=5) as sink:
            shutil.copyfileobj(source, sink, 1048576)


def contents(output, libraries, java):
    excluded = {"src.zip", "ct.sym", "classlist", "jspawnhelper", "jexec"}
    components = [
        "kotlin-compiler-embeddable-2.2.21",
        "kotlin-reflect-1.6.10",
        "kotlin-script-runtime-2.2.21",
        "kotlin-stdlib-2.2.21",
        "kotlinx-coroutines-core-jvm-1.8.0",
        "annotations-13.0",
    ]
    with ZipFile(output, "w", ZIP_STORED) as archive:
        for path in sorted(libraries.rglob("*")):
            part = path.relative_to(libraries)
            if path.is_file() and part.parts[0] in {
                "api",
                "runtime",
                "packages.txt",
                "resources.jar",
                "libs.zip",
            }:
                add(archive, path, str(part))
        for entry in ("lib", "conf", "legal"):
            for p in sorted((java / entry).rglob("*")):
                if p.is_file() and p.name not in excluded:
                    archive.write(p, "jre/" + str(p.relative_to(java)))
        archive.write(java / "release", "jre/release")
        # Normalize the SDK resource table for the ARM64 linker. Only the platform
        # symbols and class stubs are needed. The app's own locales are untouched.
        with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
            root = Path(tmp)

            def aapt2(*args):
                subprocess.run([tools / "aapt2", *args], cwd=root, check=True)

            aapt2("convert", "--output-format", "proto", "-o", "proto.apk", platform)
            aapt2(
                "convert", "--output-format", "binary", "-o", "binary.apk", "proto.apk"
            )
            aapt2(
                "optimize",
                "-c",
                "en",
                "--target-densities",
                "xhdpi",
                "-o",
                "symbols.apk",
                "binary.apk",
            )
            with (
                ZipFile(platform) as api,
                ZipFile(root / "symbols.apk") as symbols,
                ZipFile(root / "sdk.jar", "w", ZIP_DEFLATED) as jar,
            ):
                for name in api.namelist():
                    if name.endswith(".class"):
                        jar.writestr(name, api.read(name))
                jar.writestr(
                    "resources.arsc",
                    symbols.read("resources.arsc"),
                    compress_type=ZIP_STORED,
                )
                jar.writestr("AndroidManifest.xml", symbols.read("AndroidManifest.xml"))
            add(archive, root / "sdk.jar", "android/android.jar")
        add(archive, tools / "lib/d8.jar", "android/d8.jar")
        for name in components:
            add(archive, dependency(name), "compiler/" + name + ".jar")
        add(
            archive,
            dependency("kotlin-compose-compiler-plugin-embeddable-2.2.21"),
            "compiler/plugin.jar",
        )


def ssh_notice(path):
    if hashlib.sha256(path.read_bytes()).hexdigest() != "df69bf8c042e9335fdd11542eab6f27413105f4b9789c56f0ffaf5c72a2abc38":
        raise ValueError("Expected com.github.mwiede:jsch:2.28.10")
    with ZipFile(path) as jar:
        return "JSch 2.28.10, https://github.com/mwiede/jsch\n" + "\n".join(
            jar.read("META-INF/LICENSE" + suffix + ".txt").decode("utf-8")
            for suffix in ("", ".JZlib", ".jBCrypt")
        )


def package(output, archive, launcher, aapt, xz):
    if (
        hashlib.sha256(xz.read_bytes()).hexdigest()
        != "95c63c1a55b22dd6453890a419cc1a640f790bbf7d8ae82db1e30aefefb08888"
    ):
        raise ValueError("Expected org.tukaani:xz:1.10")
    output.mkdir(parents=True, exist_ok=True)
    libs = output / "jniLibs/arm64-v8a"
    assets = output / "assets"
    for folder in (libs, assets):
        folder.mkdir(parents=True, exist_ok=True)
    with ZipFile(xz) as jar, ZipFile(output / "xz.jar", "w") as mobile:
        for n in jar.namelist():
            if n.startswith("org/") and n.endswith(".class"):
                mobile.writestr(n, jar.read(n))
    shutil.copyfile(dependency("apksig-8.13.2"), output / "apksig.jar")
    jars = [output / "apksig.jar", output / "xz.jar"]
    for jar in jars:
        shutil.copyfile(jar, assets / jar.name)
    with tempfile.TemporaryDirectory(dir=output) as dex:
        subprocess.run([str(tools / "d8"), "--release", "--min-api", "28", "--lib",
                        str(platform), "--output", dex, *map(str, jars)], check=True)
        shutil.copyfile(Path(dex) / "classes.dex", assets / "compiler.bin")
    shutil.copyfile(launcher, libs / "libjrun.so")
    shutil.copyfile(aapt, libs / "libaapt2.so")
    shutil.copyfile(aapt.parent / "NOTICE.txt", assets / "NOTICE-AAPT2.txt")
    (assets / "COMPONENTS.txt").write_text(
        "Termux OpenJDK 17.0.21.1 (jre/legal), https://github.com/termux/termux-packages/tree/master/packages/openjdk-17\n"
        "Termux aapt2 16.0.0.4-4 and dependencies (NOTICE-AAPT2.txt), https://github.com/termux/termux-packages\n"
        "XZ for Java 1.10, https://tukaani.org/xz/java.html\n"
        "Kotlin 2.2.21 and AndroidX libraries, Apache License 2.0\n"
        + ssh_notice(dependency("jsch-2.28.10")),
        encoding="utf-8",
    )
    shutil.copyfile(archive, assets / "kit.xz")
    (assets / "kit.id").write_text(
        hashlib.sha256(archive.read_bytes()).hexdigest(), encoding="ascii"
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--kit", type=external, required=True)
    parser.add_argument("--libraries", type=external)
    parser.add_argument("--java", type=external)
    parser.add_argument("--launcher", type=external)
    parser.add_argument("--aapt", type=external)
    parser.add_argument("--xz", type=external)
    parser.add_argument("--out", type=external)
    args = parser.parse_args()
    if args.java and args.libraries:
        kit(args.kit, args.libraries, args.java)
    if args.out:
        package(args.out, args.kit, args.launcher, args.aapt, args.xz)
