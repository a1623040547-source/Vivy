#!/bin/bash
set -eu
app=$1
case "$app" in codex-app-server|port-lite) ;; *) exit 2;; esac
out="$L/optimized/$app/$ANDROID_SERIAL"
mkdir -p "$out"
bash src/port/device.sh "$L/optimized/$app/lab.apk" >"$out/install.log"
run(){
 local id="$1";shift
 node src/bench/run.mjs --android "$@" >"$out/$id.jsonl"
}
run base --repeat
run candidate --candidate --repeat
run hold --heldout --repeat
run hold2 --heldout --candidate --repeat
for i in 401 7117;do run "$i" --dry --task=challenge --seed="$i";done
run livewire --dry --codex-context --task=repair
adb reverse --list >"$out/forward-after.txt"
node src/bench/measure.mjs "$out" >"$out/summary.json"
cat "$out/summary.json"
