# ARM64 Release 复现

先完成 README.md 的依赖、AVD、临时签名准备，当前目录为 port64。全部构建使用锁文件离线完成。实验开发证书仅存在于实验目录。没有任何密钥进入 Git 或 APK。不要把实验 APK 当作 Vivy 升级包。

    source src/port/env.sh
    bash src/port/release.sh codex-app-server --bin codex-app-server >release.log 2>&1
    bash src/port/lite.sh >lite.log 2>&1
    for app in codex-app-server port-lite; do bash src/port/package.sh "$app"; done

Rust 1.101.0、NDK r27d、CMake 3.22.1。Cargo release，尺寸优先 z，4 个 codegen units，ThinLTO，无调试信息，符号剥离。NDK C/C++ 使用 -Oz 和独立函数、数据段。ELF 按 16384 对齐。最终 APK 只有测试 Activity、Manifest 和一个压缩的 ARM64 可执行文件。删除了开发包的 Termux PTY 库。Android 包管理器解压后从 nativeLibraryDir 运行。校验签名、zipalign -P 16 和所有 ELF LOAD 段，并实测 16 KiB 页面，单独使用 zipalign 不能证明兼容性。

另一个 AVD 采用同一 API 35 的 Google APIs 16 KiB ARM64 镜像。需要本地已授权 Android SDK。官方下载路径为 https://dl.google.com/android/repository/sys-img/google_apis/arm64-v8a-ps16k-35_r05.zip，Google 系统镜像索引 sys-img2-3.xml 提供校验。使用隔离副本，保留现有 SDK 和用户 AVD。

    echo '9d834fe640beff22d25025a8028b98ab4366be4d  ps.zip' | shasum -c -
    unzip -q ps.zip -d pssdk/system-images/android-35/google_apis_ps16k
    bash src/port/avd16.sh
    "$ANDROID_HOME/emulator/emulator" -avd VivyPort16 -port 5586 -no-window -no-audio -no-snapshot -gpu swiftshader_indirect

在另一个终端启动 VivyPort64，端口 5584。分别检查 sys.boot_completed、getconf PAGE_SIZE、getenforce 和 emu avd name。按 bench/README.md 的优化构建对照生成 v2*.jsonl，随后运行下列命令。测试仅面向创建的两台实验 AVD。

    for serial in emulator-5584 emulator-5586; do
      export ANDROID_SERIAL="$serial"
      for app in codex-app-server port-lite; do
        bash src/port/measure.sh "$app"
        bash src/port/sample.sh "$app"
      done
    done

optimized/<app>/<serial>/summary.json 汇总 39 个会话，包括 36 个原有回放、2 个参数化跨文件题及 1 个动态模型适配器 dry-run。每个会话一个新进程、目录和 Worker。记录初始化、线程就绪、整轮、VmRSS、VmHWM，单位毫秒和 KiB。summary 数组按最小、中位、P95、最大排列。其中完整包首轮回放与另一条编译并发，性能比较改用编译结束后的 idle.json。sample 额外跑同一只读题 11 次，每轮两次工具调用，包含 IPC、回环模型与主机处理时间，检查 11 次进程回收。启动计时从 Java 进入 session 开始到 stdio initialize 响应，包括实验目录准备，不含安装、Activity 启动或网络。两种初始化协议完成的工作量不同，另列 thread 就绪与整轮。系统可能缓存文件页，因此新进程不等于重启手机冷启动。

StorageStatsManager.getAppBytes 表示本 UID 的 APK 和系统提取的原生代码等。dataBytes 单独记录，包含前一阶段开发实验遗留的数据，不用于推算某一运行时的代码增量。两个 AVD 未清数据。不同模拟器镜像也存在差异，不能据此归因于页大小。整个实验没有加载真实用户工程或真实远程模型。
