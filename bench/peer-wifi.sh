#!/usr/bin/env bash
# JDK 17 and an existing local Kotlin compiler cache. No Android or network services.
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for alias in a b; do
  keytool -genkeypair -alias "$alias" -keyalg EC -groupname secp256r1 -sigalg SHA256withECDSA -dname CN=temporary -validity 1 -storetype PKCS12 -keystore "$tmp/test.p12" -storepass fixture -noprompt
done
cache="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
cp=$(find "$cache"/org.jetbrains.kotlin/{kotlin-compiler-embeddable,kotlin-stdlib,kotlin-script-runtime,kotlin-reflect} "$cache"/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm "$cache"/org.jetbrains/annotations -name '*.jar'|paste -sd: -)
javac --release 17 -d "$tmp" android/bridge/{PeerLink,PeerDraft}.java
java -Xmx384m -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -jvm-target 17 -no-stdlib -no-reflect -cp "$tmp:$cp" android/bridge/PeerExchange.kt bench/PeerExchangeTest.kt -d "$tmp"
java -cp "$tmp:$cp" app.vivy.android.PeerExchangeTestKt "$tmp/test.p12"
