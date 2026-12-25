# Source from the parent directory of the experimental Vivy checkout named src.
umask 077
export L="$PWD" CARGO_HOME="$PWD/cargo" RUSTUP_HOME="$PWD/rust" TMPDIR="$PWD"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="${ANDROID_HOME:-/Volumes/MacExtraSSD/Library/Andriod/sdk}"
export PATH="$L/cargo/bin:$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_AVD_HOME="$L/avd" ANDROID_SERIAL=emulator-5584
export N="$L/android-ndk-r27d/toolchains/llvm/prebuilt/darwin-x86_64/bin"
export CC_aarch64_linux_android="$N/aarch64-linux-android28-clang" CXX_aarch64_linux_android="$N/aarch64-linux-android28-clang++" AR_aarch64_linux_android="$N/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_aarch64_linux_android" CARGO_PROFILE_DEV_DEBUG=0 CARGO_BUILD_JOBS=4
export SERVER="$L/local/codex-rs/target/aarch64-linux-android/debug/codex-app-server"
