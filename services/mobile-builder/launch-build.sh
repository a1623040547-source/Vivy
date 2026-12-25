#!/bin/sh
set -eu
# Build outside the checkout. JRE is an ARM64 Android OpenJDK 17 image.
jre=${1:?Expected Android JRE directory}
out=${2:?Expected external output directory}
cc=${CC:?Set CC to the NDK aarch64-linux-android28-clang path}
test -f "$jre/lib/libjli.so"
test -f "$jre/lib/server/libjvm.so"
test -d "$out" && test -w "$out"
source_dir=$(CDPATH='' cd "$(dirname "$0")" && pwd)
export TMPDIR="$out"
"$cc" -std=c11 -Wall -Wextra -Werror -Os -fPIE -pie -s \
  -Wl,-z,max-page-size=16384,-z,noexecstack,-z,relro,-z,now \
  "$source_dir/launcher.c" -L"$jre/lib" -ljli -o "$out/libjrun.so"
