# Android 原生工具

运行时使用 OpenAI Codex 官方 app-server 和本地 Git。Android 宿主在应用的 nativeLibraryDir 启动它们，模型连接保留在宿主中。开发模式下的进程共享应用 UID。工作目录和会话分开保存，同一 UID 内没有文件权限隔离。

端侧编译沿用宿主 APK 里的可执行文件。更新 Rust、Git 或 Android 编译器需要重新装配宿主输入。

## ARM64 宿主输入

使用独立父目录，仓库目录命名为 src。从父目录执行。需要已获许可的 Android SDK 36、NDK r27d 解压到 android-ndk-r27d、CMake 3.22.1 放在 cmake、Apple Silicon JBR 和 Python 3.13。按 env.sh 配置独立 Rust stable 1.101.0 和 aarch64-linux-android 标准库。fetch.sh 固定 Codex 提交 f8cc658d4616a071489aa0d2d67a04b57cb20412 及源码校验和，下载锁定的依赖并准备本地构建目录。compat.sh 启用 Android vendored OpenSSL，android.py 调整非 Android 目标使用的日志调用。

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

git-build.sh 校验 kernel.org Git 2.49.1 源码并以 NDK 链接本地命令。它不支持 HTTP 传输。远端操作由会话选择的 Git 应用经宿主执行。分发时保留对应完整源码及构建脚本，并复核 Codex 和工具链依赖的许可。不得将构建缓存、账号或签名凭据放入输入目录。

Gradle 与手机打包都要求 jniLibs/arm64-v8a 下的 libvivycore.so 和 libgit.so，以及 assets 下的 CODEX-NOTICES.txt 和 GIT-COPYING.txt。使用仓库 README 的编译器输入与递增版本号。核对最终产物、证书和自编译下一版的相同条目。
