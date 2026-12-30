#!/usr/bin/env bash
# Run only with ANDROID_SERIAL set to an isolated emulator.
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${ANDROID_HOME:?Android SDK}" "${ANDROID_SERIAL:?select an isolated emulator}"
[[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ ]]

android="$ANDROID_HOME/platforms/android-36/android.jar"
out=$(mktemp -d)
device=$(adb shell mktemp -d /data/local/tmp/vivy.XXXXXXXX | tr -d '\r')
[[ "$device" =~ ^/data/local/tmp/vivy\.[a-zA-Z0-9]+$ ]]
trap 'adb shell rm -rf "$device"; rm -rf "$out"' EXIT
mkdir "$out/classes" "$out/dex"
classes="${VIVY_OUT:?build release first}/intermediates/javac/release/compileReleaseJavaWithJavac/classes"
javac --release 17 -cp "$android:$classes" -d "$out/classes" bench/device/DeliveryReceiptsTest.java
cp "$classes"/app/vivy/android/{ConversationHistory*,DeliveredDocument,DeliveryReceipts,TaskHistory}.class "$out/classes/app/vivy/android/"
find "$out/classes" -name '*.class' >"$out/inputs"
d8 --lib "$android" --min-api 36 --output "$out/dex" @"$out/inputs"
adb push "$out/dex/classes.dex" "$device/classes.dex"
adb shell chmod 444 "$device/classes.dex"
for phase in write read; do
  adb shell "CLASSPATH=$device/classes.dex app_process /system/bin app.vivy.android.DeliveryReceiptsTest $device $phase"
done
