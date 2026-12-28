#!/usr/bin/env bash
# Build an instrumentation APK, never part of Vivy's source snapshot.
set -eu
cd "$(dirname "$0")"
case "${1:-}" in replay|install-replay|web-replay|oauth-replay|pins-replay|perf-replay|schedule-replay) suite=$1 ;; *) echo "usage: $0 replay|install-replay|web-replay|oauth-replay|pins-replay|perf-replay|schedule-replay OUTPUT.apk" >&2; exit 2;; esac
: "${2:?Provide an absolute output path}"
case "$2" in /*.apk) ;; *) exit 2 ;; esac
test ! -e "$2"
android="${ANDROID_HOME:?}/platforms/android-36/android.jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p "$out/classes" "$out/dex"
javac -source 11 -target 11 -classpath "$android" -d "$out/classes" "$suite/Replay.java"
find "$out/classes" -name '*.class' -print > "$out/inputs"
d8 --lib "$android" --min-api 30 --output "$out/dex" @"$out/inputs"
aapt2 link -I "$android" --manifest "$suite/AndroidManifest.xml" -o "$out/raw.apk"
(cd "$out/dex"; zip -q "$out/raw.apk" classes.dex)
zipalign 4 "$out/raw.apk" "$out/aligned.apk"
# Only for the public development identity used by this repository.
sed -n "s/^ *storePassword '\\(.*\\)'/\\1/p" ../../build.gradle |
    apksigner sign --ks ../../development/public-dev.p12 --ks-pass stdin --out "$2" "$out/aligned.apk"
apksigner verify --print-certs "$2"
