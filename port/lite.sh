#!/bin/bash
set -eu
p="$L/local/codex-rs"
mkdir -p "$p/port-lite/src"
cp src/port/lite/Cargo.toml "$p/port-lite/"
cp src/port/lite/main.rs "$p/port-lite/src/"
grep -q '"port-lite"' "$p/Cargo.toml" || sed -i '' '/^members = \[/a\
    "port-lite",
' "$p/Cargo.toml"
(cd "$p";cargo +stable tree --offline --target aarch64-linux-android -p port-lite --prefix none -e normal,build >"$L/lite.tree")
bash src/port/release.sh port-lite
