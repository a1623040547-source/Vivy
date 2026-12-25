#!/bin/bash
set -eu
p="$L/local/codex-rs"
mkdir -p "$p/vivy-core/src"
cp src/port/mobile/Cargo.toml "$p/vivy-core/"
cp src/port/mobile/main.rs "$p/vivy-core/src/"
grep -q '"vivy-core"' "$p/Cargo.toml" || sed -i '' '/^members = \[/a\
    "vivy-core",
' "$p/Cargo.toml"
(cd "$p";cargo +stable tree --offline --target aarch64-linux-android -p vivy-core --prefix none -e normal,build >"$L/mobile.tree")
bash src/port/release.sh vivy-core
