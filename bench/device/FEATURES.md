# 同包设备复核
入口定义与通过依据分开。只在合成、无个人记录的独立模拟器使用。相同安装包与设备配置内比较。首次症状保留，失败重跑计入干预。自动回放工具只判定它采集的事实；整屏价值、控制层次与动效需要独立看画面。点击后检查结果及持久化。
|需求|起点和动作|独立依据与反例|
|---|---|---|
|009|在会话提出界面目标，由 Agent 按需用 Core 验证组件与状态，调整字号、源码与资源|新帧与安装参照，同尺度看差异。坏源不得冒充新帧。记录冷、热耗时|
|008|长会话读旧图，上翻、压力、流式中停留再冷开|消息号、可见偏移、图片及失效态；帧截止、内存与采集开销分开|
|007|聊天生成并查图|提供方请求、文件哈希、同会话 ID、取消后的迟到结果。区分模型和协议|
|006|系统选择两目录同名文件与图片，重启、切会话|首请求元数据和字节数、按需回执、缺失/跨范围不可读取|
|005|计划内联提问、切走回来、自由答再执行|前文可见，答复请求与线程匹配，仅一次，取消不提交；回读实际变更|
|004|计划+高强度，多行输入，切回默认|状态远离编辑正文，核对出站及失效后的实际省略|
|003|一个任务分工，失败或停止后重开|子调用时间重叠、各自文件和父验收、重开不重放|
|001|新目录两条连接，轮替一条删除另一条，卸载重选恢复，移走目录|端点只认新值、已删项不复活、不可用不假保存、日志无测试凭据|
|组合|聊天选工作区→修改→编译→安装→原任务|目录与会话绑定、签名与安装身份、新进程验证结果一次；系统确认与 adb 分列|

英文夹具：IndependentQA 模拟器，独立测试连接，已发起一次消息且 High 可选，计划关闭，Git 未连接。python3 surface_collect.py emulator-PORT NEW_DIR 后 python3 surface_probe.py NEW_DIR APK。仅限隔离数据，原图和树留在本地。竖屏采集会话选项、档位与抽屉的位置，以及四个技能入口和各自菜单。手工挂载或独立调试台露出即退回。自动检查只覆盖可见控件，另需从会话验证 Agent 能按工程发现并调用工具，不能用界面上没有按钮来证明。
参考 [Lauren Tan](https://ai.engineer/code/2026/talks/lauren-tan)、[pstack](https://github.com/cursor/plugins/tree/main/pstack/skills/principle-test-behavior-not-implementation)、[Maestro](https://github.com/mobile-dev-inc/maestro)、[Now in Android](https://github.com/android/nowinandroid)、[Android 截图比较](https://developer.android.com/training/testing/ui-tests/screenshot)。按语义动作推动设备，在真实边界读回，平台和配置不同的截图不直接逐像素判错。

运行时补充与后续任务使用两种不同的证据。在隔离模拟器的测试连接下，以受信的本地测试证书目录运行 `python3 steer_provider.py CERT_DIR 38673 45`，测试连接使用 Iris，HTTPS 仅通过模拟器反向端口访问。不得向夹具提供个人数据或正式凭据。

* 引导本轮。按脚本说明发起任务，在 WINDOW 追加指令，读回同一原生 turn 的回执与后续模型请求。先前工具 ID 唯一，新增用户意图只出现一次。让回合在操作途中结束，检查草稿不误投下一轮。
* 消息队列。分别在运行和计划待答时排入两条，换序、撤回、切换会话并重启。对比原队列顺序、实际发出的 turn 和附件，异常终止时确认未抢发。脚本产生可预测响应，只验证接入，不能评价开放任务决策。
* 计划与推理。相同的隔离连接运行 `python3 plan_provider.py CERT_DIR`，端口 38672。启用 High 和计划，发起提问，选择 Compact、自由回复 MyChoice，退出后重开，检查最终计划下的 Revise plan 能聚焦输入框且保持计划模式。取消修改，重新打开会话，点 Start execution 后核对同一会话的新轮携带最终计划、以执行模式发送一次。中断和未闭合内容不出现执行入口。核对 effort、历史计划和实际草稿。切换至未声明档位的连接时不得沿用之前的强度。

从工程根目录执行 `python3 bench/device/steer_check.py /path/to/json.jar`，使用与协议测试相同的 org.json JAR 和 JAVA_HOME。它提取当前 Java 回执处理分支并打乱确认顺序，检查消息 ID、回合和连接归属。`python3 bench/device/steer_host.py` 使用已安装的桌面 Codex、临时 HOME 和本地 Responses 服务作同回合基线，移动端结果仍从实际 APK 采集。

* 旧任务续答。用独立 HTTPS 夹具 `steer_provider.py CERT_DIR 38673 10`。新会话发送 `StreamKey first`，首段出现后停止。发送 `StreamKey followup`，等第二条完整回答，点击第一条的 Resume。检查流式内容及最终回复追加到会话末尾，第二条回答不消失、不重复。切换会话再返回，重启后复查顺序。记录进程和 crash 缓冲区。511 会复现重复键 2/message/0。另验仅一问的正常续答、取消后再次续答、长历史翻页时恢复。

* 不同任务同文。上例第二问改发 `StreamKey followup identical`，两条完整回复都应是 First result complete.，停止时保留的部分回复另计。确认强停重启后的次序和数量。
* 同名会话回放。只用隔离测试镜像及合成数据。两次新建会话，均发送 `StreamKey twinsN`（N 替换为当前构建号），首段出现时停止，各留输入草稿 draftAN 和 draftBN。切到新会话后在侧栏确认两条同标题，重开第二条。用 Android SDK 将 replay 目录的 Instrumentation 独立编译，以应用同一公开开发签名在测试机运行 `am instrument -w -e version N -e owner app.vivy.android.TurnStore -e method publish local.qa.vivy.replay/.Replay`。以真实事件标识重投三次，检查两会话及草稿均保留，各有一条原始事件，重开后再检查可见内容。不向发行包编入测试入口。

两个回放程序复用 `bash bench/device/build-replay.sh replay /tmp/events-qa.apk` 的构建入口，使用 Android SDK 36 的工具和测试机。将生成的独立仪测包用 `adb -s "$ANDROID_SERIAL" install -r -t /tmp/events-qa.apk` 装到同一隔离测试机。安装回执改用 [install-replay](install-replay/README.md) 的参数，核查真实系统取消、同一文件再次安装、旧回执实际投递和最终结果。

同轮检查后更新。只在隔离 ARM64 镜像用受控聊天连接运行 `python3 bench/device/probe_delivery.py TEST_CERT_DIR PORT`。新建 Vivy 会话，附上经复核的 Fluorite 1.4.5 补丁，发送 “Apply the attached Fluorite patch and install the update on this phone”。夹具核对文件内容摘要，只对这一输入发出改动、检查和更新。观察第二次编译必须进入签名和 Android 确认。取消、重开原会话并继续，检查无第二次应用补丁，实装包的源码、签名和重启后验收均一致。受控调用不代表自然模型选择。

### 6 GiB 缓存与阅读恢复

只用合成专用 AVD Perf567（API 37、英语、1080×2340、440 dpi）。先安装并启动正式包，使用空白测试数据。首次预留至少 10 GiB 客体空间；种入 380 个 16 MiB 文件、16,384 个 4 KiB 文件、10 个会话、2,000 条长会话消息、6 个附件和两条工程历史。此脚本会写测试数据库与缓存，不能在日常设备运行。

```sh
export ANDROID_SERIAL=emulator-5734
bash bench/device/perf-replay/run.sh "$PWD/../cold-run" seed
bash bench/device/perf-replay/run.sh "$PWD/../repeat-run"
```

独立测量会话数量的影响时，使用同一隔离测试包执行 `adb shell am instrument -w -e isolated Perf567 -e op archive local.qa.vivy.perf/.Replay`。该项临时写入一万条会话头，先查常见标题，再查末尾中文标题，然后清空搜索回到导航。只在新建的专用测试镜像运行，避免混入其他会话。比较前后 APK 的多轮可见时间、CPU、内存与帧耗时。

核对 apk.sha256 与发布摘要。count 分列逻辑大小及实际分配字节。detail.csv 记录操作到首个目标可见的时长、进程内存采样、缺页与帧时间；启动阶段未挂帧监听，零帧不能解释成无卡顿。保留 before/after 截图并人工检查锚点。每次运行保留机器负载、模拟器配置和失败信息，跨配置结果只用于调查。数据量压力与真实媒体解码、编译竞争须分别验证。

仅用于历史完整的隔离夹具。通过观测页导出后运行 `python3 check_trace.py FILE --repair --exclude SYNTHETIC_MARKER`，核对失败轮次、跨会话修复关联、任务与工具计数和脱敏。原始导出留在本地。

### 候选更新与交互验证

* 同一工程、同一会话、同一轮，先安装 A，改一个可见操作后构建并更新到 B，再原样请求 B。前两次核对安装器、包名、签名、回读摘要与启动后的实际行为。第三次不得再次提交。另测尚未返回安装结果、停止任务、用户取消和切换会话，检查迟到的结果不会改变后续任务。
* 在隔离工程用带合并语义的按钮打开可拖动组件，位移超过 100 dp 并松手才改变状态。通过会话调用 ui_preview.render，在 360 × 640 dp 依次 tap 子标签、从 (40,200) 拖至 (260,200)、expect 新状态。另一次只拖至 (80,200)，应保留原状态。故意断言错误结果及拖至 (500,200) 应分别返回可见节点和越界诊断。检查私有显示、移动事件、冷暖耗时及前台焦点。最后在实际安装的应用重复两种操作，单张截图不能证明动作有效。
