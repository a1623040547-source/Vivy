#!/bin/bash
# Package one ABI and a single stripped executable. Never modify an existing Vivy package.
set -eu
case "$1" in codex-app-server|port-lite) ;; *) exit 2;; esac
bin="$L/local/codex-rs/target/aarch64-linux-android/release/$1"
out="$L/optimized/$1"
mkdir -p "$out"
stage=$(mktemp -d "$out/pkg.XXXXXX")
trap 'test -n "$stage" && rm -rf "$stage"' EXIT
J=$ANDROID_HOME/platforms/android-36/android.jar
export PATH=$ANDROID_HOME/build-tools/36.0.0:$JAVA_HOME/bin:$PATH
cd "$stage"
mkdir -p lib/arm64-v8a classes
"$N/llvm-strip" -o lib/arm64-v8a/libprobe.so "$bin"
"$N/llvm-readelf" -l -d lib/arm64-v8a/libprobe.so >"$out/elf.txt"
awk '/LOAD/{n++;if($NF!="0x4000"&&$NF!="0x10000")exit 1} END{if(!n)exit 1}' "$out/elf.txt"
javac --release 11 -classpath "$J" -d classes "$L/src/port/server/ServerLab.java"
d8 --min-api 28 --lib "$J" --output . classes/com/termux/terminal/*.class
aapt2 link -I "$J" --manifest "$L/src/port/server/AndroidManifest.xml" -o unsigned.apk
zip -q unsigned.apk classes.dex lib/arm64-v8a/libprobe.so
zipalign -P 16 -f 4 unsigned.apk aligned.apk
apksigner sign --ks "$L/lab.jks" --ks-pass file:"$L/.labpw" --out "$out/lab.apk" aligned.apk
cd "$out"
apksigner verify lab.apk
zipalign -c -P 16 4 lab.apk
unzip -lv lab.apk
shasum -a256 lab.apk
