#!/bin/bash
set -eu
case "$1" in codex-app-server|port-lite) ;; *) exit 2;; esac
out="$L/optimized/$1/$ANDROID_SERIAL"
test -f "$out/summary.json"
bash src/port/device.sh "$L/optimized/$1/lab.apk" >"$out/sample-install.log"
node src/bench/run.mjs --android --task=trace --sample >"$out/sample.jsonl"
sleep 1
adb logcat -d -v brief -s PortCore:I |tail -140 >"$out/sample.log"
node src/bench/sample.mjs "$out" |tee "$out/idle.json"
