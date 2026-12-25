#!/bin/bash
set -eu
cd "$L/local/codex-rs"
if ! grep -q 'target.aarch64-linux-android.dependencies' tools/Cargo.toml;then
cat >>tools/Cargo.toml <<'TOML'

[target.aarch64-linux-android.dependencies]
openssl-sys = {workspace=true,features=["vendored"]}
TOML
fi
cargo +stable tree --offline --target aarch64-linux-android -p codex-core --prefix none -e normal,build >"$L/android.tree"
