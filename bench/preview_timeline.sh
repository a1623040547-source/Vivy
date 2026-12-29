#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -d "$out" application/skills/ui_preview/native/TransitionAudit.java bench/TransitionAuditTest.java
java -cp "$out" app.vivy.android.TransitionAuditTest
