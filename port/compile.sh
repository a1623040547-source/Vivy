#!/bin/bash
set -eu
cd "$L/local/codex-rs"
export RUSTUP_TOOLCHAIN=stable
for pkg in codex-tools codex-core codex-app-server;do
 cargo tree --offline --target aarch64-linux-android -e normal,build -p "$pkg" --prefix none >"$L/$pkg.tree"
done
cd "$L"
bash src/port/build.sh port-probe > probe.log 2>&1 || tail -25 probe.log
bash src/port/build.sh codex-core > full.log 2>&1 || tail -25 full.log
