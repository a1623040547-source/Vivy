# 本地返工复核

基线 e10af42 保持不动。在 lab/core-tools 上，840945d 负责追问历史，ef9444d 负责动态工具、错误定位和导出。Rust 和 Android 的动态工具表需要同时编译。本次 Android 运行时使用 codex-core 的 ThreadManager 和动态工具，文件读写仍经 Android 工作区授权。没有开放宿主 UID 的任意命令执行。独立 DirectLab 的 Termux 实验不计入此次入口结果。

## 复核已有样本

仅使用本机隔离实验数据。以下目录包含实验签名副本和合成输入，禁止外发。将 Android SDK build-tools 36.0.0 放入 PATH 后在候选工作树执行。

```sh
export L=/Volumes/MacExtraSSD/Codex/task-artifacts/vivy/inplace-8da9888-proof/port64
export R="$L/trials82" T="$L/turnlab"
bash bench/protocol.sh "$L/../mobile-deps/json.jar"
python3 bench/direct/audit_turns.py "$R/trace/1274353625282208.req" "$R/trace/1274384711986583.req" "$R/ui/freshQA81.xml" "$R/ui/clarifyQA81.xml"
python3 bench/direct/audit_turns.py "$R/trace/1275220087839416.req" "$R/trace/1275252014004958.req" "$R/ui/freshQA85.xml" "$R/ui/clarifyQA85.xml"
"$T/env/bin/python" "$R/token-audit"
python3 bench/direct/verify_export.py "$R/Vivy-84.apk" "$R/Vivy-85.apk" "$R/edits84.json"
python3 bench/direct/audit_export.py "$R" 84
python3 bench/direct/verify_export.py "$R/Vivy-85.apk" "$R/Vivy-86.apk" "$R/edits85.json"
```

基线追问与最后一个导出比较均应返回非零。人工复核时看 ui 目录的 XML、截图及 operations84.log、operations85.log。以模型请求与屏幕内容的对应关系、原始核验结果为准。独立输入探针与桌面 CLI 共享本地推理进程，不能按服务器请求总量计算手机任务数。Android 自编译时部分 UIAutomator 轮询被系统终止，后续单独捕获了文件选择、保存、重启结果。所有移动端版本号仅为实验编号。

## 重跑边界

使用独立模拟器的只读副本、独立测试签名和独立输出目录。禁止把测试签名、回环配置和动作日志插桩带入交付包。实验构建用 SDK 36、Gradle 8.13、API 37 arm64、4096 字节页。R 下的 rust.sh、build、fixture.py、local.py、ui/chinese.py 为本次本机运行记录，引用专用路径和端口，复跑要另建目录。用 port/mobile/main.rs 重编 vivy-core 并设置 VIVY_CODEX_INPUTS 指向成对构建的 native 输出。构建前端与测试签名沿用 REVIEW.md 的隔离步骤。Gradle assembleRelease 同步运行 verifyArchitecture、verifyProduct 和 verifyAgent。DraftCommandTest.java 对编译后、R8 前的 classes 运行，类路径由 compileReleaseJavaWithJavac 的 classpath 和 android.jar 提供。

推理使用 MLX Qwen3-4B、本地贪心采样、关闭 thinking、最多 512 输出 token。用独立的无凭据回环通道代替网络传输。每轮用新值，从普通聊天输入，不提供路径，不补发构建命令。只通过 Android 文档选择器保存。先独立生成期望源码树差异，再验证包和更新身份。仅在正确修改且证书匹配后用 adb install -r 验证同一模拟器跨版本数据。应用发起的安装授权不在本测试范围。

## 观察

- 原始 81 的两个模型返回格式不同，第一轮是 answer JSON，第二轮是普通文本，解码后的文字完全相同。聊天历史角色没有丢失。模板中当前问题各出现两遍。只保留三条上下文时，模型请求用户澄清。无法证明重复输入是唯一原因。
- 85 的两轮各输出一次，7.43 秒与 7.84 秒，模型输入 1698 和 1823 token。Qwen 指回前文但仍主要重复能力清单。换成请求通俗例子的问法后给出了在 Activity 添加 Toast 的实际例子，仍有技术术语。见 alt.log 和 ui/alt85.png。官方桌面 CLI 0.150.1 使用同一模型与回环适配器，首轮列出能力，次轮把追问误解为需要英文翻译。桌面使用独立 HOME 及 exec resume，工具与系统说明不同，不能据此归因于某单个组件。
- 中间版 83 搜索了猜测的路径，在 ProjectBuild.java 找到路径引用，未产生有效修改，测试被中止。84 不提供路径，模型连续发出 search_source、edit_source、export_apk。系统 Save 确认后得到 85，185 个源文件中只改变了预期欢迎语。隔离 adb 更新后原会话、导出状态和新的可见文本均保留。
- 85 的独立英文提示修改同样调用了三次工具，但改变的是 Kotlin 中的本地化比较条件，未改变实际显示值。86 未安装。另一项颜色修改只收到一次没有命中的精确搜索，模型请求文件路径。不能把这两项算成功。三个独立任务中一次完成，两次实际导出。
- 84、85 和失败样本 86 的 libvivycore.so 均为 91297384 字节，APK 内压缩为 39271567 字节，SHA-256 为 46942e3229b9bcf00797bb3106f61a41bd474a13c507f11a951748afb6b7380c。NativeCodex.java 额外记录动作名，Gateway、测试签名与正式环境不同。没有调用付费 API 或向外部传输数据。

## 追加协议复测

在 85 上单独启用相同模型的 thinking 模式，输出上限 1500 token，推理正文在本机丢弃。首个搜索后返回两个并行修改。重试时发现先前工具观察又作为用户消息附加，且协议纠正同时要求 JSON 和原生工具，实验已停止。56683a4 将原生工具纠正放回系统消息，把格式切换限制到提供商明确拒绝工具时。与 84 的导出验证分开记录。

87 是此补丁的隔离构建。重新请求英文输入提示变更，模型调用搜索后，一次返回两个修改与一个导出。重新生成两次仍然相同。手机仅执行了搜索，没有部分应用写操作，也没有安装。本轮仍显示 Not completed。不能把重试协议修复计为任务成功。检查 thinking 目录、operations87.log、ui/freshThink87.png，并运行以下命令。

```sh
python3 bench/direct/audit_retry.py "$R" 1275772911367458
```

87 关闭 thinking 后的普通聊天输入为 1705、1821 token，各生成一条普通文本，各耗时约 7.73 秒。第二答主要复述，不能认定语义验收通过。87 未完成新的自编译闭环，84 → 85 的证据不可转算给 87。

```sh
python3 bench/direct/audit_turns.py "$R/trace/1275872556238291.req" "$R/trace/1275904914115000.req" "$R/ui/freshQA87.xml" "$R/ui/clarifyQA87.xml"
```
