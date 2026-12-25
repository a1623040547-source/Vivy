#!/bin/bash
set -eu
p="$L/local/codex-rs"
mkdir -p "$p/vivy-core/src"
cp src/port/mobile/Cargo.toml "$p/vivy-core/"
cp src/port/mobile/main.rs "$p/vivy-core/src/"
grep -q "pub fn vivy_update" "$p/apply-patch/src/file_update.rs" ||
  cat src/port/mobile/in_memory.rs >>"$p/apply-patch/src/file_update.rs"
grep -q "pub use file_update::vivy_update" "$p/apply-patch/src/lib.rs" ||
  printf '\npub use file_update::vivy_update;\n' >>"$p/apply-patch/src/lib.rs"
grep -q '"vivy-core"'  "$p/Cargo.toml" || sed -i '' '/^members = \[/a\
    "vivy-core",
' "$p/Cargo.toml"
(cd "$p";cargo +stable tree --offline --target aarch64-linux-android -p vivy-core --prefix none -e normal,build >"$L/mobile.tree")
bash src/port/release.sh vivy-core
