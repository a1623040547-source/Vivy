#!/bin/bash
set -eu
export CARGO_PROFILE_RELEASE_DEBUG=0 CARGO_PROFILE_RELEASE_OPT_LEVEL=z CARGO_PROFILE_RELEASE_LTO=thin CARGO_PROFILE_RELEASE_STRIP=symbols
export CARGO_PROFILE_RELEASE_CODEGEN_UNITS=4 CARGO_BUILD_JOBS=6
export CFLAGS_aarch64_linux_android="-Oz -ffunction-sections -fdata-sections"
export CXXFLAGS_aarch64_linux_android="$CFLAGS_aarch64_linux_android"
bash src/port/build.sh "$@" --release
