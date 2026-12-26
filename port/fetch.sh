#!/bin/bash
# Rust stable 1.101.0 minimal including aarch64-linux-android and the licensed Android SDK/NDK are prerequisites.
set -eu
sha=f8cc658d4616a071489aa0d2d67a04b57cb20412
curl -fsSL "https://codeload.github.com/openai/codex/tar.gz/$sha" -o codex.tar.gz
shasum -a256 -c - <<'SUMS'
81a189695c6e99687800a143ec8949ec5375caee698511b37ca01fe2a50fbd76  codex.tar.gz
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
bash src/port/compat.sh
"$py" src/port/android.py
