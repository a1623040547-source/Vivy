# 官方工作区工具对照

只在隔离模拟器和临时桌面目录使用，模型端口不接入个人账户。实验 APK 与 Vivy 分属不同 UID。Android 的 app-server 直接处理 Responses 原生工具事件，应用不负责解释或执行模型生成的补丁。系统 shell、Toybox 和 Git 共用这次会话的真实目录。Termux PTY 负责初始化、检查 Git 索引与文件差异，Codex 通过自身的 exec_command 调用系统 shell。

使用 port 目录的独立实验环境，沿用其 L、NDK、已签出的 Termux terminal-emulator 的 termux.c、优化 app-server 测试包和实验签名。设置 D 为私有临时目录，PATH 包含 Android build-tools 36.0.0、platform-tools 和 JDK。只连接 Vivy37Turn，先核对 ANDROID_SERIAL。使用下列命令运行。

```sh
mkdir -p "$D"
openssl rand -hex 3 > "$D/nonce"
bash bench/direct/git.sh
python3 bench/direct/provider.py /path/to/local/MLX-weights
# 在另一个终端按顺序运行
bash bench/direct/desktop.sh "Sky$(cat "$D/nonce")"
bash bench/direct/android.sh
adb logcat -d -s DirectLab:I
adb reverse --remove tcp:38172
```

默认文件有字段前缀。两个命令同时设置 SINGLE=true 可试单行纯值。每轮都创建新目录，只有桌面 cmp 或设备 exact=true 表示磁盘内容匹配。保留失败记录。服务端最多接受 18 次推理，结束后停止进程。配置中的 gpt-5.5 只选择官方工具描述，推理由本地权重完成。桥接层将 freeform 映射为 input 参数，过滤不属于合成测试的工具和文件，拒绝越界命令。测试仅覆盖这一子集，不能用于个人工作区。Android 应用 UID 内没有独立的 Codex 文件系统隔离。

Git 2.49.1 仅验证本地操作，关闭网络传输和外部脚本。未随产品发放。分发前需按 Git 的 GPLv2 和各组件实际许可证提供对应源码与声明，重新审查版本及依赖。不要把此 APK 或仅供测试的剪贴板入口合入产品。

## 实测记录

测试机为 API 37 ARM64、4096 字节页、SELinux Enforcing，应用 target 36。桌面为 codex-cli 0.150.1，手机使用 port 目录记录的 f8cc658d 官方源码构建。两端由同一份本地 Qwen3-4B 4-bit 权重推理。模板和官方版本有差异，未测在线 GPT 或 DeepSeek。对照只记录实际观测，样本数不足以估计成功率。

- 带字段前缀的输入在两端都未改动。首次补丁没有匹配整行。两端都再次调用系统 shell 读取了原文，最后模型只说明下一步要改。两个官方 turn 都正常结束。
- 去掉前缀后桌面写入成功。Android 默认拒绝自动批准。Android 侧改用独立测试配置 on-request，在应用内确认这一次文件修改。初次授权后报 ENOTDIR。应用进程内 /data/user/0 是到 /data/data 的符号链接，官方 no_follow 按目录逐层打开并拒绝符号链接。入口改为用 toRealPath 并核对 isSameFile，保留官方文件保护。
- Android 完整测试工具子集中，模型自行选择 exec_command 运行 sed。耗时约 50 秒，命令返回 0，Git numstat 只有 note.txt 的一行删除和一行新增，exact=true。最初仅允许 cat 等只读命令的测试桥会拒绝这一调用。此次补充的是合成文件的测试范围，不可用作生产沙箱。
- 单独验证官方补丁时，启动模型服务前设置 PATCH_ONLY=1。只暴露补丁工具，模型生成参数。核对合成文件和实际补丁后，点击一次文件授权。约 55 秒，fileChange completed、turn completed、Git numstat 一增一删、exact=true。不能将受限工具试验算成自由选工具成功。
- 独立测试 APK 59,523,834 字节，旧 app-server 实验包 57,848,320 字节。差额包含测试代码、Git 和终端库。Git ELF 3,369,384 字节。未在 Vivy 内重复嵌入 app-server，也未向产品加入运行时下载或测试授权。
