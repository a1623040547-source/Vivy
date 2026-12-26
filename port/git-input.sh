#!/bin/bash
# Required for the native checkout. Distribute corresponding source and build instructions.
set -eu
test -n "$VIVY_CODEX_INPUTS"
d=$1
test -x "$d/git-2.49.1/git"
mkdir -p "$VIVY_CODEX_INPUTS/jniLibs/arm64-v8a" "$VIVY_CODEX_INPUTS/assets"
cp "$d/git-2.49.1/git" "$VIVY_CODEX_INPUTS/jniLibs/arm64-v8a/libgit.so"
cp "$d/git-2.49.1/COPYING" "$VIVY_CODEX_INPUTS/assets/GIT-COPYING.txt"
