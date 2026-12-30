#!/bin/bash
# Isolated emulators only. Supply a new output directory for ephemeral signing.
set -eu
cd "$(dirname "$0")"
dest=${1:?absolute output directory}
[[ "$dest" = /* ]] && mkdir "$dest" || exit 2
mkdir "$dest"/{classes,dex}
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/build-tools/36.0.0:$PATH"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
javac --release 17 -cp "$jar" -d "$dest/classes" ../../../android/bridge/DeviceControl.java PeerReplay.java
jar cf "$dest/code.jar" -C "$dest/classes" .
d8 --min-api 34 --lib "$jar" --output "$dest/dex" "$dest/code.jar"
aapt2 link -I "$jar" --manifest AndroidManifest.xml -o "$dest/base.apk"
(cd "$dest/dex" && zip -q "$dest/base.apk" classes.dex)
zipalign -f 4 "$dest/base.apk" "$dest/aligned.apk"
export TEMP_PASS="$(openssl rand -hex 16)"
keytool -genkeypair -keystore "$dest/debug.jks" -alias fixture -dname 'CN=Disposable Peer QA' -keyalg RSA -validity 3 -storepass:env TEMP_PASS -keypass:env TEMP_PASS
apksigner sign --ks "$dest/debug.jks" --ks-pass env:TEMP_PASS --out "$dest/fixture.apk" "$dest/aligned.apk"
apksigner verify "$dest/fixture.apk"
