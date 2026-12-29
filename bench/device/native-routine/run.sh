#!/usr/bin/env bash
# Only target a disposable, explicitly selected arm64 emulator after build.sh.
set -eu
: "${ANDROID_SERIAL:?Set disposable emulator serial}" "${OUT:?Fixture build directory}"
[[ "$ANDROID_SERIAL" == emulator-* ]]
device(){ adb -s "$ANDROID_SERIAL" "$@"; }
[[ "$(device shell getprop sys.boot_completed)" == 1 ]]
[[ "$(device shell getprop ro.product.cpu.abi)" == arm64-v8a ]]
installed=$(device shell pm list packages lab.vivy.routine)
[[ -z "$installed" ]] || { echo "Use a fresh test emulator"; exit 1; }
device install --no-incremental -t "$OUT/fixture.apk"
start=$(device shell date '+%s')
device shell am start -W -n lab.vivy.routine/app.vivy.android.Trial
for _ in {1..360}; do
  device logcat -d -T "$start.000" -s RoutineTrial:I > "$OUT/trial.tmp"
  mv "$OUT/trial.tmp" "$OUT/trial.log"
  if grep -Eq 'RoutineTrial: (PASS|FAIL)' "$OUT/trial.log"; then
    cat "$OUT/trial.log"
    grep -q 'RoutineTrial: PASS' "$OUT/trial.log"
    exit
  fi
  sleep 1
done
echo 'Timeout'
exit 1
