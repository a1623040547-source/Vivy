#!/bin/bash
set -eu
p=$L/local/codex-rs
mkdir -p "$p/port-probe/src"
cp src/port/Cargo.toml "$p/port-probe/"
cp src/port/main.rs "$p/port-probe/src/"
grep -q '"port-probe"' "$p/Cargo.toml" || sed -i '' '/^members = \[/a\
    "port-probe",
' "$p/Cargo.toml"
