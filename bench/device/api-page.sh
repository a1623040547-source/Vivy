#!/usr/bin/env bash
# Offline production parser and Skill request checks on an isolated emulator.
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${ANDROID_HOME:?Android SDK}" "${ANDROID_SERIAL:?select an isolated emulator}"
[[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ ]]
node bench/api-selector.js
android="$ANDROID_HOME/platforms/android-36/android.jar"
out=$(mktemp -d)
device=$(adb shell mktemp -d /data/local/tmp/vivy.XXXXXXXX | tr -d '\r')
[[ "$device" =~ ^/data/local/tmp/vivy\.[a-zA-Z0-9]+$ ]]
trap 'adb shell rm -f "$device/classes.dex"; adb shell rmdir "$device"; rm -rf "$out"' EXIT
mkdir "$out/classes" "$out/dex"
{
  echo 'package app.vivy.android; import java.security.MessageDigest; final class Gateway {'
  sed -n '/^  static String hash(byte\[\] bytes)/,/^  }/p' android/kernel/Gateway.java
  echo '}'
} >"$out/Gateway.java"
javac -source 11 -target 11 -cp "$android" -d "$out/classes" "$out/Gateway.java" \
  android/bridge/{PublicSource,ApiPage}.java bench/PublicSourceTest.java bench/device/ApiPageTest.java
find "$out/classes" -name '*.class' >"$out/inputs"
d8 --lib "$android" --min-api 33 --output "$out/dex" @"$out/inputs"
adb push "$out/dex/classes.dex" "$device/classes.dex"
adb shell chmod 444 "$device/classes.dex"
for suite in PublicSourceTest ApiPageTest; do
  adb shell "CLASSPATH=$device/classes.dex app_process /system/bin app.vivy.android.$suite"
done
