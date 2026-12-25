#!/bin/bash
set -eu
case "${ANDROID_SERIAL:?}" in
 emulator-5584) avd=VivyPort64; page=4096;;
 emulator-5586) avd=VivyPort16; page=16384;;
 *) exit 1;;
esac
test "$(adb emu avd name|head -1|tr -d '\r')" = "$avd"
test "$(adb shell getconf PAGE_SIZE |tr -d '\r')" = "$page"
test "$(adb shell getenforce|tr -d '\r')" = Enforcing
test "$(adb shell getprop sys.boot_completed|tr -d '\r')" = 1
"$ANDROID_HOME/build-tools/36.0.0/aapt2" dump badging "$1" | grep "^package: name='com.termux.terminal.vivyport'"
adb install --no-incremental -r "$1"
adb shell am start -W -S -n com.termux.terminal.vivyport/com.termux.terminal.ServerLab
sleep 3
pid=$(adb shell pidof com.termux.terminal.vivyport | tr -d '\r')
log=$(adb logcat --pid="$pid" -d -v brief -s PortCore:I)
echo "$log"
grep -q "PASS=true" <<<"$log"
