#!/bin/bash
# JVM smoke test using Android SDK signatures and a JVM org.json implementation.
set -eu
json=${1:?supply org.json jar}
sdk=${2:-${ANDROID_HOME:?supply android.jar or ANDROID_HOME}/platforms/android-36/android.jar}
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cd "$(dirname "$0")/.."
javac -cp "$sdk" -d "$out" android/kernel/ChatGpt{Grant,OAuth}.java
javac -cp "$out:$json:$sdk" -d "$out" bench/ChatGptOAuthTest.java
java -cp "$out:$json:$sdk" app.vivy.android.ChatGptOAuthTest
