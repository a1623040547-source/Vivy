set -eu
test "$(adb emu avd name|head -1|tr -d '\r')" = Vivy37Turn
test "$(adb shell getenforce |tr -d '\r')" = Enforcing
here=$(cd "$(dirname "$0")" && pwd)
cd "$D"
mkdir -p classes lib/arm64-v8a assets
J="$ANDROID_HOME/platforms/android-36/android.jar"
sed 's/ServerLab/Direct/g;s/vivyport/vivydirect/g' "$here/../../port/server/AndroidManifest.xml" >AndroidManifest.xml
sed 's/approval_policy = "never"/approval_policy = "on-request"/' "$here/config.toml" > assets/config.toml
unzip -p "$L/optimized/codex-app-server/lab.apk" lib/arm64-v8a/libprobe.so >lib/arm64-v8a/libprobe.so
"$L/android-ndk-r27d/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android28-clang" -Os -shared -fPIC -Wl,-z,max-page-size=16384 -s "$L/termux.c" -o lib/arm64-v8a/libpty.so
cp git-2.49.1/git lib/arm64-v8a/libgit.so
javac --release 11 -classpath "$J" -d classes "$here/Direct.java"
d8 --min-api 28 --lib "$J" --output . classes/com/termux/terminal/*.class
aapt2 link -I "$J" --manifest AndroidManifest.xml -A assets -o unsigned.apk
zip -q unsigned.apk classes.dex lib/arm64-v8a/*.so
zipalign -f 4 unsigned.apk aligned.apk
apksigner sign --ks "$L/lab.jks" --ks-pass "file:$L/.labpw" --out direct.apk aligned.apk
if test "${BUILD_ONLY:-false}" = true; then exit 0; fi
adb install --no-incremental -r direct.apk
adb reverse tcp:38172 tcp:38172
sleep 2
adb shell am start -W -S -n com.termux.terminal.vivydirect/com.termux.terminal.Direct --ez single "${SINGLE:-false}" --es nonce "$(cat nonce)"
