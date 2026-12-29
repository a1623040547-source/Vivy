#!/bin/bash
# Run the original folder and grant state machines with in-memory platform services.
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
for file in android/environment/FolderGrants.java android/kernel/ConnectionFolder.java; do
  sed '/^import android\./d' "$file" >"$out/${file##*/}"
done
javac -cp "$1" -d "$out" "$out"/*.java android/kernel/{ConnectionBook,ConnectionRecord,ImageGeneration,ModelFailure}.java bench/FolderRecoveryTest.java
java -cp "$out:$1" app.vivy.android.FolderRecoveryTest
