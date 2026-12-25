#!/bin/bash
# Reuse the same compressed, stripped server library, re-sign after updating only classes.dex.
set -eu
test "$(adb emu avd name|head -1|tr -d '\r')" = VivyPort64
J=$ANDROID_HOME/platforms/android-36/android.jar
export PATH=$ANDROID_HOME/build-tools/36.0.0:$JAVA_HOME/bin:$PATH
javac --release 11 -classpath "$J" -d classes-ServerLab src/port/server/ServerLab.java
d8 --min-api 28 --lib "$J" --output . classes-ServerLab/com/termux/terminal/*.class
zip -q unsigned.apk classes.dex
zipalign -f 4 unsigned.apk aligned.apk
apksigner sign --ks lab.jks --ks-pass file:.labpw --out lab.apk aligned.apk
adb install --no-incremental -r lab.apk
adb shell am start -W -n com.termux.terminal.vivyport/com.termux.terminal.ServerLab
sleep 3
adb logcat -d -v brief -s PortCore:I|tail -16
