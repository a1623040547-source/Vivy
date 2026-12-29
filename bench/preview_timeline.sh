#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
preview=$(find application/skills -path '*/ui_preview/skill.json' -type f)
test -f "$preview"
javac -d "$out" "${preview%/*}/native/TransitionAudit.java" bench/TransitionAuditTest.java
java -cp "$out" app.vivy.android.TransitionAuditTest
