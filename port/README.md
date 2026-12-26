# Android 直接移植实验

当前 exp/native-workspace 在 VivyScroll 的合成会话中运行完整 app-server，仅用于隔离测试。应用 UID 下的子进程仍可访问应用私有数据，禁止连接真实账户和分发。按下文准备交叉编译树后，在 port64 中运行以下命令。将 VIVY_CODEX_INPUTS 指向独立实验目录并另行放入项目 Git 二进制与许可。构建 APK 前必须确认 app-server 和 codex-app-server.tree 来自同一源码与目标。

    bash src/port/release.sh codex-app-server --bin codex-app-server
    export REL="$L/local/codex-rs/target/aarch64-linux-android/release"
    python3 src/port/runtime.py

下方为移植基准的复现记录。独立分支 experiment/codex-native，基线 1d7db1c。仅对本机隔离 AVD VivyPort64，禁止发送实验 APK。应用 com.termux.terminal.vivyport 使用临时实验签名，min 28 / target 36，API 35 ARM64 4 KiB。未修改正式应用、凭据、系统权限设置或用户数据。

## 复现

实验父目录名 port64，当前工作树位于其下 src。使用 Apple Silicon macOS、Android SDK platform 36 / build-tools 36.0.0、JBR、Python 3.13、Node 25。以下指令从 port64 运行。先通过官方渠道准备最小 Rust stable 1.101.0 及 Android 标准库至 env.sh 指定的本地目录。上游开发工具链固定 1.99.1，本实验明确使用 1.101.0。NDK r27d 解压为 android-ndk-r27d，CMake 3.22.1 解压为 cmake。Google repository2-3.xml 对应 darwin 压缩包 SHA1 分别为 2970926d705988f79baa9b04c51b4f7914dd8c56 和 8604eeef9adadb626dbb70a7ff58a87e6a7b967a。使用已有授权 SDK 和本机 license。

    source src/port/env.sh
    rustup target list --installed
    bash src/port/fetch.sh
    bash src/port/build.sh port-probe
    bash src/port/build.sh codex-app-server --bin codex-app-server
    mkdir -p avd
    echo no | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd -n VivyPort64 -k 'system-images;android-35;google_apis_playstore;arm64-v8a'
    "$ANDROID_HOME/emulator/emulator" -avd VivyPort64 -port 5584 -no-window -no-audio -no-snapshot -gpu swiftshader_indirect

新终端重新 source，确认完成启动、序列号和名称。

    adb emu avd name
    bash src/port/apk.sh local/codex-rs/target/aarch64-linux-android/debug/port-probe
    bash src/port/apk.sh "$SERVER" ServerLab

已存在上次实验文件时直接复用 server 二进制或 lab.apk。首次获取源码、原始失败和本地构建分阶段执行，fetch.sh 是复现顺序汇总，未另起全新环境跑第二套下载。GitHub 的归档若重新生成导致散列不同须重新核验。保留上游源码与锁文件，另复制 local 做本地路径适配。gitdeps.py 按 Cargo.lock 中精确 revision 拉取 9 个仓库，vendor.py 以锁定 SHA-256 检查 crates。源归档没有递归取 Chromium，不能据此构建 V8 Code Mode 子进程。测试工具是本实验专用，不得将实验本地路径或开发签名用于正式打包。

## 实测

- openai/codex f8cc658d4616a071489aa0d2d67a04b57cb20412，Apache-2.0，保留 LICENSE、NOTICE 及第三方许可。exec 和 app-server 都依赖 core。Android normal + build 树按名称版本去重，tools 400、core 937、app-server 975，均不含 v8。原始 cargo build --locked -p codex-core --target aarch64-linux-android 在 V8 的 Chromium 递归子模块阶段人工停止，并非源码报错。
- probe.log、full.log 记录真实 openssl-sys 0.9.118 失败。compat.sh 只在 Android 对 tools 打开现有 vendored feature。core2.log 及 server.log 有三处 mxc-sdk E0433。android.py 使仅桌面存在的日志函数不在 Android 引用，三条路径仍先执行 ensure_host_supported 并拒绝启动不支持的后端。未修改官方 Agent Loop、模型客户端或分发逻辑。server3.log 编译链接成功。
- termux/termux-app e61a5bec9cb0a4b69476c35d08381a3ab94c6c4d 整体 GPLv3-only，LICENSE.md 指出 terminal-emulator 等含 Apache-2.0 例外。仅验证该模块原版 termux.c，不据此断言所有文件可闭源混用。完整 bootstrap 包名和前缀需要重编，每个包还有独立许可证。原生库 9280 字节，PTY 可执行 /system/bin/sh、回收子进程。可写目录同一程序 chmod 成功但 exec 被拒绝，系统提取的 nativeLibraryDir 可执行。不能作为任意下载二进制的安装器。
- lab.log 是官方工具 crate + 实验循环，剥离后 5235184 字节，codex-tools.apk 1524317 字节。runserver.log 是官方完整 app-server + Java stdio + 回环 Responses 固定 SSE，首次 232 ms。最终 lab.apk 为含套件入口的独立测试包 87843421 字节，未优化 dev profile，不能当作 release 增量。原始 ELF 762525136 字节，剥离后 332357040 字节，仅动态链接 libdl、libm、libc，LOAD 对齐 0x4000。suite.log 有 38 次完成且已回收，含两次独立烟测和 36 次固定轨迹会话。子进程 VmHWM 抽样中位数 201648 KiB，非整机 PSS。真实设备、16 KiB 页、后台进程死亡、Code Mode、实际远端模型与桌面沙箱均未验证。
- 对照入口见 ../bench/README.md。优先探索裁剪版 core 或独立按需安装模块，使用明确授权的 Android 工具桥和受限文件视图。sandboxing/src/manager.rs 在 Android 返回 None，environments 为空只限此次实验，不能将普通应用 UID 当作 Skill 间隔离。未验证发布体积前不默认内嵌完整服务端。
