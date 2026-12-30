#!/usr/bin/env bash
# Exercise production authorization using deterministic Android callback doubles.
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
sed '/^import android\./d' android/bridge/DeviceAuthorization.java >"$out/DeviceAuthorization.java"
javac --release 17 -cp "$1" -d "$out" "$out/DeviceAuthorization.java" android/bridge/DeviceControl.java bench/DeviceWindowTest.java
java -ea -cp "$out:$1" app.vivy.android.DeviceWindowTest
