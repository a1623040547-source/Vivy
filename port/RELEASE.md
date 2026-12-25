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

## Vivy Build 66

实验包只用于对照。开发包采用 port/mobile 的入口，复用上游 codex_core 的 ThreadManager、真实 turn、动态工具请求与响应。按前述说明准备校验过的上游源码和本机工具，在实验目录执行以下步骤。使用空的独立输入目录，避免 Gradle 合并其他资产。

    source src/port/env.sh
    export REL="$L/local/codex-rs/target/aarch64-linux-android/release"
    export VIVY_CODEX_INPUTS="$L/native66"
    bash src/port/mobile.sh
    python3 src/port/runtime.py

随后按项目的移动构建流程保留该环境变量并传入已有编译器目录和正确的开发签名目录。Gradle 不传 VIVY_CODEX_INPUTS 时仍能构建普通版。手机从宿主 APK 流式复制唯一的 ARM64 程序及声明文件。Rust 模块的更新需要重新交叉编译。手机没有附带 Rust 工具链。

聊天前缀 /codex 按任务启用。每个任务使用独立的临时目录和随机回环路径。Rust 只接受空环境列表和 vivy_action。宿主收到合法的模型请求并确认上次调用 ID 后，才调用现有 Gateway。配置里的模型名用于选择本地 Codex 协议和上下文元数据，真实外部提供商及模型仍由 Vivy Connection 决定。宿主将模型返回的动作转换成 Responses 事件。只有核心请求工具时，任务 ID、调用序号、名称和动作内容通过检查才进入原来的 Worker、权限和 Android 工具。后续步骤回传 checkpoint 的最新结果摘要。问答的终止消息必须获得 turn/completed。失败不自动切到另一引擎重复计费。网络重试仍按既有 Gateway 策略。

当前是混合模式。模型提示、上下文裁剪、验收和恢复使用 Vivy。恢复时新建临时 Codex 线程。未暴露任意 shell、MCP 或桌面文件系统，也没有把完整 Responses 请求、默认指令或未知环境信息转发至第三方。每个本地进程与 Vivy 同 UID，安全性依赖受信的签名代码与宿主工具策略。临时目录只存放在私有缓存，异常杀进程可能遗留缓存。使用 180 秒看门狗、单请求 4 MiB 上限及 96 次工具上限，Vivy 自身更低的预算仍然生效。
