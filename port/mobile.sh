#!/bin/bash
set -eu
p="$L/local/codex-rs"
mkdir -p "$p/vivy-core/src"
cp src/port/mobile/Cargo.toml "$p/vivy-core/"
cp src/port/mobile/{main,patch}.rs "$p/vivy-core/src/"
# Only replace the snapshot helper, never truncate upstream code.
python3 - "$p/apply-patch/src/file_update.rs" <<'PYTHON'
from pathlib import Path
import sys
target = Path(sys.argv[1])
body = target.read_text()
start = body.find("pub fn vivy_update(")
if start >= 0:
    end = body.index("\n}", start) + 2
    body = body[:start] + body[end:]
helper = Path("src/port/mobile/in_memory.rs").read_text()
target.write_text(body.rstrip() + "\n\n" + helper[helper.index("pub fn vivy_update("):])
PYTHON
grep -q "pub use file_update::vivy_update" "$p/apply-patch/src/lib.rs" ||
  printf '\npub use file_update::vivy_update;\n' >>"$p/apply-patch/src/lib.rs"
grep -q '"vivy-core"'  "$p/Cargo.toml" || sed -i '' '/^members = \[/a\
    "vivy-core",
' "$p/Cargo.toml"
(cd "$p";cargo +stable tree --offline --target aarch64-linux-android -p vivy-core --prefix none -e normal,build >"$L/mobile.tree")
bash src/port/release.sh vivy-core
