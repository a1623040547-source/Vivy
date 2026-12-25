#!/bin/bash
set -eu
test "$(adb emu avd name|head -1|tr -d '\r')" = VivyPort64
J=$ANDROID_HOME/platforms/android-36/android.jar
export PATH=$ANDROID_HOME/build-tools/36.0.0:$JAVA_HOME/bin:$PATH
kind=${2:-Probe}
base=src/port
tag=VivyPort
if test "$kind" = ServerLab;then base=src/port/server;tag=PortCore;fi
mkdir -p lib/arm64-v8a "classes-$kind"
"$CC_aarch64_linux_android" -Os -shared -fPIC -Wl,-z,max-page-size=16384 -s termux.c -o lib/arm64-v8a/libpty.so
cp "$1" lib/arm64-v8a/libprobe.so
"$N"/llvm-strip lib/arm64-v8a/libprobe.so
for i in lib/arm64-v8a/*;do ls -l "$i";"$N"/llvm-readelf -d "$i" |grep NEEDED;done
javac --release 11 -classpath "$J" -d "classes-$kind" "$base/$kind.java"
d8 --min-api 28 --lib "$J" --output . "classes-$kind"/com/termux/terminal/*.class
aapt2 link -I "$J" --manifest "$base/AndroidManifest.xml" -o unsigned.apk
zip -q unsigned.apk classes.dex lib/arm64-v8a/*.so
zipalign -f 4 unsigned.apk aligned.apk
if ! test -f lab.jks;then
 export LABPW=$(openssl rand -hex 20)
 printf '%s' "$LABPW" >.labpw
 keytool -genkeypair -keystore lab.jks -storepass:env LABPW -alias lab -keyalg RSA -dname CN=PortLab -validity 90
fi
apksigner sign --ks lab.jks --ks-pass file:.labpw --out lab.apk aligned.apk
ls -l lab.apk
adb install --no-incremental -r lab.apk
adb shell am start -W -n com.termux.terminal.vivyport/com.termux.terminal.$kind
sleep 3
adb logcat -d -v brief -s "$tag:I" |tail -23
