#!/bin/bash
set -eu
export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
work=$(mktemp -d)
aapt2 link -I "$jar" --manifest AndroidManifest.xml -o "$work/app.apk"
javac --release 8 -cp "$jar" -d "$work" Paste.java
cd "$work"
d8 --lib "$jar" --output . dev/synthetic/pastecheck/*.class
zip -q -u app.apk classes.dex
zipalign -f 4 app.apk aligned.apk
keytool -genkeypair -alias demo -keystore demo.jks -storepass synthetic -keyalg RSA -dname CN=Test -validity 2
apksigner sign --ks demo.jks --ks-pass pass:synthetic --out paste.apk aligned.apk
echo "$work/paste.apk"
