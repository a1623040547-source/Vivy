set -eu
here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$R/isolation"
cd "$R/isolation"
mkdir -p classes lib/arm64-v8a
J="$ANDROID_HOME/platforms/android-36/android.jar"
cp "$D/lib/arm64-v8a/libpty.so" lib/arm64-v8a/
javac --release 11 -classpath "$J" -d classes "$here/Isolated.java"
d8 --min-api 33 --lib "$J" --output . classes/com/termux/terminal/*.class
aapt2 link -I "$J" --manifest "$here/AndroidManifest.xml" -o unsigned.apk
zip -q unsigned.apk classes.dex lib/arm64-v8a/*.so
zipalign -f 4 unsigned.apk aligned.apk
apksigner sign --ks "$L/lab.jks" --ks-pass "file:$L/.labpw" --out isolated.apk aligned.apk
