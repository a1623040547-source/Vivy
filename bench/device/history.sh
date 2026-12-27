#!/usr/bin/env bash
# Isolated migration and merge checks with the candidate's actual executable and source.
set -euo pipefail
: "${ANDROID_HOME:?Android SDK}" "${ANDROID_SERIAL:?select an isolated ARM64 emulator}"
[[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ ]]
[[ "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" = arm64-v8a ]]
apk=${1:?candidate APK}
jar=$ANDROID_HOME/platforms/android-36/android.jar
temp=$(mktemp -d)
device=$(adb shell mktemp -d /data/local/tmp/vivy.XXXXXXXX | tr -d '\r')
[[ "$device" =~ ^/data/local/tmp/vivy\.[a-zA-Z0-9]+$ ]]
trap 'adb shell rm -rf "$device"; rm -rf "$temp"' EXIT
mkdir "$temp/classes" "$temp/dex"
unzip -p "$apk" lib/arm64-v8a/libgit.so >"$temp/git"
unzip -p "$apk" assets/source.json >"$temp/source.json"
# Only the database schema is needed from TurnStore.
sed -n '1,/^  static void open(/p' android/kernel/TurnStore.java >"$temp/TurnStore.java"
sed -n '/^  static void open(/,/^  }/ { /^  static void open(/!p; }' android/kernel/TurnStore.java >>"$temp/TurnStore.java"
echo '}' >>"$temp/TurnStore.java"
javac --release 17 -cp "$jar" -d "$temp/classes" "$temp/TurnStore.java" \
 android/environment/{ThreeWay,LocalHistory,EnvironmentStore}.java bench/{LocalHistory,EnvironmentStore}Test.java
"$ANDROID_HOME/build-tools/36.0.0/d8" --min-api 28 --lib "$jar" --output "$temp/dex" "$temp/classes/app/vivy/android/"*.class
adb push "$temp/dex/classes.dex" "$temp/git" "$temp/source.json" "$device/"
adb shell "cd $device && chmod 444 classes.dex && chmod 700 git"
for suite in LocalHistory EnvironmentStore; do
 adb shell "cd $device && mkdir $suite && CLASSPATH=$device/classes.dex app_process / app.vivy.android.${suite}Test $device/$suite $device/git $device/source.json"
 adb shell "cd $device && for repo in $suite/local-history/*; do ./git -c core.commitGraph=false -c core.multiPackIndex=false --git-dir=\$repo fsck --no-dangling || exit 1; done; du -sk $suite/local-history"
done
