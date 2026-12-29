#!/bin/bash
# Build both signed ARM64 test versions into one fresh private directory.
set -eu
umask 077
cd "$(dirname "$0")"
: "${OUT:?Absolute new output directory}" "${LLD:?Path to rust-lld or ld.lld}"
case "$OUT" in /*) ;; *) exit 1;; esac
mkdir "$OUT"
sdk="$ANDROID_HOME/platforms/android-36/android.jar"
mkdir "$OUT"/{classes,dex}
javac -source 17 -target 17 -cp "$sdk" -d "$OUT/classes" Arithmetic.java Multiply.java
jar cf "$OUT/classes.jar" -C "$OUT/classes" .
d8 --min-api 29 --lib "$sdk" --output "$OUT/dex" "$OUT/classes.jar"
export FIXTURE_PASS="$(openssl rand -hex 16)"
keytool -genkeypair -storepass:env FIXTURE_PASS -keystore "$OUT/test.p12" -alias test -keyalg RSA -validity 30 -dname CN=ArithmeticFixture
for v in 1 2; do
    scale=3
    if [ "$v" = 2 ]; then scale=7; fi
    d="$OUT/$v"
    mkdir -p "$d/lib/arm64-v8a"
    clang -target aarch64-linux-android29 -DSCALE="$scale" -ffreestanding -fPIC -c multiply.c -o "$d/fixture.o"
    "$LLD" -flavor gnu -shared -z max-page-size=16384 -soname libmultiply.so -o "$d/lib/arm64-v8a/libmultiply.so" "$d/fixture.o"
    aapt2 link -I "$sdk" --version-code "$v" --version-name 1.0.0 --manifest AndroidManifest.xml -o "$d/raw.apk"
    cp "$OUT/dex/classes.dex" "$d/"
    (cd "$d"; zip -q raw.apk classes.dex lib/arm64-v8a/libmultiply.so)
    zipalign -P 16 4 "$d/raw.apk" "$d/aligned.apk"
    apksigner sign --ks "$OUT/test.p12" --ks-pass env:FIXTURE_PASS --out "$d/test.apk" "$d/aligned.apk"
    apksigner verify --print-certs "$d/test.apk" | grep 'certificate SHA-256'
    aapt2 dump permissions "$d/test.apk"
    shasum -a 256 "$d/test.apk"
done
