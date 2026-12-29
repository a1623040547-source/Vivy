#!/usr/bin/env bash
# Build the isolated fixture, never an installation candidate. Use a release javac
# output as the compile-only classpath for Engine's unrelated APK packaging paths.
set -eu
umask 077
cd "$(dirname "$0")/../../.."
suite=bench/device/native-routine
: "${OUT:?Empty absolute output directory}" "${VIVY_COMPILER_INPUTS:?Packaged mobile compiler}" "${HOST_CLASSES:?Host javac output}"
a="$ANDROID_HOME/platforms/android-36/android.jar"
mkdir -p "$OUT"/{classes,dex,lib/arm64-v8a,assets}
kit="$VIVY_COMPILER_INPUTS"
cp "$kit/jniLibs/arm64-v8a/libjrun.so" "$OUT/lib/arm64-v8a/"
cp "$kit"/assets/kit.{xz,id} "$OUT/assets/"
{ echo 'package app.vivy.android; import java.security.MessageDigest; final class Gateway {'
  sed -n '/^  static String hash(byte\[\] bytes)/,/^  }/p' android/kernel/Gateway.java
  echo '}'
} >"$OUT/Gateway.java"
javac -proc:none --release 17 -cp "$a:$HOST_CLASSES:$kit/xz.jar:$kit/apksig.jar" -d "$OUT/classes" \
  "$OUT/Gateway.java" android/environment/RoutineFiles.java android/compiler/{RuntimeCache,Engine}.java "$suite/Trial.java"
jar cf "$OUT/code.jar" -C "$OUT/classes" .
d8 --min-api 29 --lib "$a" --output "$OUT/dex" "$OUT/code.jar" "$kit/xz.jar"
aapt2 link -I "$a" --manifest "$suite/AndroidManifest.xml" -o "$OUT/test.apk"
cd "$OUT"
cp dex/classes.dex .
zip -q -0 -r test.apk classes.dex lib assets
zipalign -f 4 test.apk aligned.apk
test -e fixture.p12 || keytool -genkeypair -keystore fixture.p12 -storepass fixture -alias test -keyalg RSA -validity 3 -dname CN=RoutineTest
apksigner sign --ks fixture.p12 --ks-pass pass:fixture --out fixture.apk aligned.apk
