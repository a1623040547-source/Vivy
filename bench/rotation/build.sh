#!/bin/bash
set -eu
umask 077
src=$(cd "$(dirname "$0")" && pwd)
mkdir "$1"
cd "$1"
sdk="$ANDROID_HOME/platforms/android-36/android.jar"
jar="$VIVY_COMPILER_INPUTS/apksig.jar"
mkdir classes
javac -source 11 -target 11 -classpath "$sdk:$jar" -d classes "$src/Rotate.java"
javac -classpath "$jar" -d . "$src/Grant.java"
d8 --lib "$sdk" --min-api 28 --output . classes/lab/vivy/rotation/*.class "$jar"
for v in 1 2 3; do
cat >AndroidManifest.xml <<EOF
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="lab.vivy.rotation" android:versionCode="$v"><uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36"/><application android:debuggable="true" android:allowBackup="false"><activity android:name=".Rotate" android:exported="true"/></application></manifest>
EOF
aapt2 link -I "$sdk" --manifest AndroidManifest.xml -o "raw$v.apk"
zip -q "raw$v.apk" classes.dex
zipalign 4 "raw$v.apk" "in$v.apk"
done
