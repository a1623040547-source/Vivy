#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -cp "$1" -d "$out" android/kernel/{ModelFailure,ImageGeneration}.java bench/ImageGenerationTest.java
java -cp "$out:$1" app.vivy.android.ImageGenerationTest
