#!/bin/bash
# Isolated platform check. Run with ANDROID_SERIAL set to a disposable emulator.
set -eu
cd "$(dirname "$0")/.."
case "${ANDROID_SERIAL:-}" in emulator-*) ;; *) exit 2 ;; esac
out=$(mktemp -d)
sdk="${ANDROID_HOME:?}"
api="$sdk/platforms/android-36/android.jar"
if [ ! -f "$api" ]; then api="$sdk/platforms/android-36.1/android.jar"; fi
tools="$sdk/build-tools/36.0.0"
mkdir "$out/dex" "$out/assets"
javac --release 17 -cp "$api" -d "$out" android/kernel/CheckoutDirectory.java android/bridge/AndroidMedia.java android/environment/AudioContainer.java bench/device/AndroidMediaProbe.java
"$sdk/build-tools/36.0.0/d8" --min-api 28 --lib "$api" --output "$out/dex" "$out"/app/vivy/android/*.class
"${FFMPEG:-ffmpeg}" -nostdin -loglevel error -f lavfi -i "color=red:s=320x180:r=10:d=1" \
  -f lavfi -i "color=blue:s=320x180:r=10:d=1" -f lavfi -i "color=green:s=320x180:r=10:d=1" \
  -f lavfi -i "sine=frequency=440:duration=3" -filter_complex "[0:v][1:v][2:v]concat=n=3:v=1:a=0[v]" \
  -map '[v]' -map 3:a -c:v libx264 -g 10 -bf 0 -c:a aac -b:a 24k "$out/assets/fixture.mp4"
"${FFMPEG:-ffmpeg}" -nostdin -loglevel error -f lavfi -i "color=blue:s=320x180:r=10:d=1" \
  -f lavfi -i "sine=frequency=440:duration=3" -c:v libx264 -bf 0 -c:a aac -b:a 24k "$out/assets/short.mp4"
# One silent second followed by opposite-polarity half-scale channels.
"${FFMPEG:-ffmpeg}" -nostdin -loglevel error -f lavfi -i "aevalsrc=0.5*gte(t\,1)|-0.5*gte(t\,1):s=16000:d=2" \
  -c:a pcm_s16le "$out/assets/stereo.wav"
cd "$out"
pkg=app.vivy.test.media.p$$
echo "$out"
cat > AndroidManifest.xml <<EOF
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$pkg">
  <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36"/>
  <application android:debuggable="true"/>
  <instrumentation android:name="app.vivy.android.AndroidMediaProbe" android:targetPackage="$pkg"/>
</manifest>
EOF
"$tools/aapt2" link -I "$api" --manifest AndroidManifest.xml -A assets -o base.apk
zip -qj base.apk dex/classes.dex
keytool -genkeypair -alias test -keystore temporary.jks -storepass testing -keypass testing \
  -keyalg RSA -dname CN=Test -validity 1
"$tools/apksigner" sign --ks temporary.jks --ks-pass pass:testing --out test.apk base.apk
if adb shell pm path "$pkg" | grep -q '^package:'; then exit 1; fi
adb install -t test.apk
trap 'adb uninstall "$pkg"' EXIT
adb shell am instrument -w "$pkg/app.vivy.android.AndroidMediaProbe" | tee log
grep -q 'PASS synthetic media' log
adb exec-out run-as "$pkg" tar -cf - files/media > results.tar
tar xf results.tar
