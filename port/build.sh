#!/bin/bash
set -eu
cd "$L/local/codex-rs"
export RUSTUP_TOOLCHAIN=stable
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
export CARGO_PROFILE_DEV_INCREMENTAL=false
export ANDROID_NDK_HOME="$L/android-ndk-r27d"
export PATH="$L/cmake/bin:$N:$PATH"
cargo build --offline --locked --target aarch64-linux-android -p "$@"
