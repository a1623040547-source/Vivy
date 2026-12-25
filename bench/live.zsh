#!/bin/zsh
set -eu
unsetopt xtrace
cd "${0:A:h}"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="${ANDROID_HOME:-/Volumes/MacExtraSSD/Library/Andriod/sdk}/platform-tools:$PATH"
read -rs 'VIVY_BENCH_DEEPSEEK_KEY?DeepSeek temporary key (hidden): ' </dev/tty
echo >&2
export VIVY_BENCH_DEEPSEEK_KEY
exec node run.mjs --live "$@"
