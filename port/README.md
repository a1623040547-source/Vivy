# Native Android tools

The host starts the official OpenAI Codex app-server and local Git from `nativeLibraryDir`. Model connections stay in the host. Development processes share the app UID. Separate directories and chats do not enforce file isolation.

Phone builds reuse the installed executables. Reassemble the host inputs to upgrade Rust, Git, or the compiler.

## ARM64 inputs

Use a clean parent directory with the checkout named `src`. Run the commands from the parent. Prepare a licensed Android SDK 36, NDK r27d under `android-ndk-r27d`, CMake 3.22.1 under `cmake`, Apple Silicon JBR, and Python 3.13. Follow `env.sh` to isolate Rust stable 1.101.0 with the aarch64-linux-android standard library.

`fetch.sh` pins Codex f8cc658d4616a071489aa0d2d67a04b57cb20412 and its source checksum, fetches locked dependencies, and prepares the build directory. `compat.sh` enables vendored OpenSSL and `android.py` adapts logging calls for Android.

    source src/port/env.sh
    bash src/port/fetch.sh
    bash src/port/release.sh codex-app-server --bin codex-app-server
    (cd local/codex-rs && cargo +stable tree --offline --locked --target aarch64-linux-android -p codex-app-server --prefix none -e normal,build) > codex-app-server.tree
    export REL="$L/local/codex-rs/target/aarch64-linux-android/release"
    export VIVY_CODEX_INPUTS="$L/native" D="$L/git-build"
    mkdir -p "$D"
    bash src/port/git-build.sh
    bash src/port/git-input.sh "$D"
    python3 src/port/runtime.py

`git-build.sh` verifies Git 2.49.1 from kernel.org and links local commands with the NDK. HTTP transport is unavailable. The Git app selected in chat handles remote operations through the host. Preserve corresponding source and build scripts and review dependency licenses before distribution. Keep caches, accounts, and signing credentials out of the input directory.

Both builds require `libvivycore.so` and `libgit.so` in `jniLibs/arm64-v8a` and `CODEX-NOTICES.txt` and `GIT-COPYING.txt` in `assets`. Follow [Building](../BUILDING.md) for compiler inputs and versioning. Compare these entries and certificates in the final APK and its on-device successor.
