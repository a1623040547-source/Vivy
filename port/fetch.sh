#!/bin/bash
# Rust stable 1.101.0 minimal including aarch64-linux-android and the licensed Android SDK/NDK are prerequisites.
set -eu
sha=f8cc658d4616a071489aa0d2d67a04b57cb20412
curl -fsSL "https://codeload.github.com/openai/codex/tar.gz/$sha" -o codex.tar.gz
curl -fsSL https://raw.githubusercontent.com/termux/termux-app/e61a5bec9cb0a4b69476c35d08381a3ab94c6c4d/terminal-emulator/src/main/jni/termux.c -o termux.c
curl -fsSL https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar -o zxing.jar
shasum -a256 -c - <<'SUMS'
81a189695c6e99687800a143ec8949ec5375caee698511b37ca01fe2a50fbd76  codex.tar.gz
a60a2654ee85de607748135997ebd50ec00c52343ba06612dc7487e93cb239da  termux.c
8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82  zxing.jar
SUMS
tar xzf codex.tar.gz
ln -s "codex-$sha" upstream
mkdir -p archives vendor
py=/opt/homebrew/bin/python3.13
"$py" src/port/gitdeps.py
"$py" src/port/bulk.py
"$py" src/port/vendor.py
"$py" src/port/missing.py |grep '^0 '
"$py" src/port/local.py
bash src/port/prepare.sh
bash src/port/compat.sh
"$py" src/port/android.py
