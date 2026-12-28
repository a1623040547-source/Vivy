#!/bin/bash
# Dedicated clean, English AOSP API 37 test image, 1080x2340 @ 440 dpi.
set -eu
: "${ANDROID_SERIAL:?select the synthetic Perf567 emulator}"
[[ "$ANDROID_SERIAL" == emulator-* ]]
test "$(adb emu avd name | head -1 | tr -d '\r')" = Perf567
test "$(adb shell wm size | tr -d '\r')" = "Physical size: 1080x2340"
out=${1:?provide a new absolute artifact directory}
[[ "$out" == /* && ! -e "$out" ]]
mkdir "$out"
here=$(cd "$(dirname "$0")" && pwd)
bash "$here/../build-replay.sh" perf-replay "$out/probe.apk"
adb install --no-incremental -t -r "$out/probe.apk"
base=$(adb shell pm path app.vivy.android.dev|tr -d '\r'|sed -n '1s/^package://p')
test -n "$base"
adb shell sha256sum "$base" >"$out/apk.sha256"
run() {
  adb shell am instrument -w -e isolated Perf567 -e op "$1" local.qa.vivy.perf/.Replay >"$out/$1"
  grep -qx 'INSTRUMENTATION_CODE: -1' "$out/$1"
}
if [[ "${2:-}" == seed ]]; then
  for op in history heavy files bulk many; do run "$op"; done
fi
run count
grep -q 'bulk files=380 logical=6375342080' "$out/count"
grep -q 'many files=16384 logical=67108864' "$out/count"
run detail
for marker in 'obs=done' 'reached sixth file' 'equal=true'; do grep -q "$marker" "$out/detail"; done
for frame in before after;do adb pull "/sdcard/Android/data/app.vivy.android.dev/files/$frame.png" "$out/$frame.png";done
python3 "$here/parse.py" "$out/detail" >"$out/detail.csv"
