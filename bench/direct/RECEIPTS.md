# 工具协议与隔离模拟器复核

对照点 04cc2f3，修复分支 lab/core-receipts。只用离线 MLX Qwen3-4B 4bit，贪心，关闭思考，最多 512 输出 token。API 37，ARM64，4096 B，target 36。应用内普通聊天，测试签名和本地 socket 替换仅在实验副本中启用。fixture.py 是差异清单。不能据此推断真实 DeepSeek、用户签名迁移、16 KiB 或系统安装确认已经通过。

## 复查

在本机实验目录 port64 下有 trials82、trials88、trials90 和 trials92，各有独立日志。以 port64 的绝对路径设置 L。在本分支根目录执行以下命令。需要 Android build-tools 的 aapt 和 apksigner。

```sh
bash bench/protocol.sh "$L/../mobile-deps/json.jar"
for n in 88 90; do
  d="$L/trials$n"
  python3 bench/direct/audit_receipts.py --before "$(cat "$L/trials92/start")" "$d/trace" "$d"/goal?
  (cd "$d" && shasum -a 256 -c SHA256SUMS)
done
d="$L/trials90"
for j in 0 1; do
  python3 bench/direct/verify_export.py "$d/Vivy-90.apk" "$(cat "$d/valid$j")" "$d/edits$j.json"
done
```

wire/ 保存此前独立测试中的单调用与混合调用。协议测试还覆盖跨分片的多个只读请求、按 ID 对应回执、非法混合和重复 ID。混合批次在分派之前拒绝。该组属于协议测试。真实模型的每个编辑任务单独开新会话，通过系统保存面板导出。audit_receipts 只核对模型侧调用和后续输入。导出交接后可能不再调用模型，需另查 ops、save、freshJob 和签名 APK。edits 文件由原始源码与预先选择的替换值生成。verify_export 检查包身份、版本、签名和整个源码树。安装验证仅对通过比对的包在只读 AVD 副本用 adb install -r 进行，核对 appId、首次安装时间、历史和新聊天画面。

## 观察

- 88（763a6e4）仅欢迎语通过，88 到 89 重启保留会话。输入框虽导出却多改了 ConversationUI.kt，拒绝安装。颜色搜索未命中。三项中一项通过。
- 90（b0b7386）新增以运行时声明标记设置定义，查无字面量时另列有限分词结果。输入框只改 screen.json。ui1/new91.png 显示新的占位文字。颜色查找、读取、修改成功，Git 差异和预览均显示目标颜色。模型把两个右花括号作为 expected 提交，拒绝导出，随后模型要求人工确认。此项失败。
- 另在 89 普通聊天中明确请求 workspace_patch，trials88/ui/probeEnd.png 及 trials90/trace/1277092962184625.req 可查真实回执。上游 codex-apply-patch 只处理已授权快照中的单文件更新。Git 2.49.1 以固定参数提供差异。上述自主任务选择 edit_source。未开放主应用 UID 的任意命令，Termux PTY 仍在独立实验。Git 仅作本地实验，分发前需落实 GPL 对应源码和构建资料。

### 对照边界

同一台 Mac，同一组本地权重与推理参数。trials88/replay.log 使用此前三次真实输入，动作与参数三次一致。此项仅控制采样和输入，不能证明任务成功。桌面 codex-cli 0.150.1 的 HOME 和 CODEX_HOME 独立，只给两份合成项目文件。模型走本地 Responses 适配器，只有 exec_command 和 apply_patch，系统说明与 Android 不同。trials88/lastDesktop 指向的 engineering 只有承诺，没有文件差异。trials90/desktopInitial 的只读过滤器拒绝了带路径参数的 rg --files。desk2 允许该参数之后，trials90/lastDesktop 下的 engineering 显示同一输入框任务把占位文字作为路径，rg 返回 2。第二次 find -exec 被评测器拒绝，见 server.log。Android 从 search_source 直接取得设置位置，编辑并导出。桌面差异受过滤器及缺少 Android 构建工具影响，不能作为模型性能排名。

### 会话复核

```sh
d="$L/trials90"
python3 bench/direct/audit_turns.py "$d/trace/1277428999942083.req" "$d/trace/1277483591530125.req" "$d/ui/freshQA90.xml" "$d/ui/clarifyQA90.xml"
```

两轮分别只有一条对应模型的完整回答，没有工具、误续跑、签名横幅。第二轮输入保留上一问、原回答和最新问题各一次。原始第二答只有引言发生明显变化，主要仍然复述能力列表。语义不通过。两轮耗时含共享推理队列等待，不作性能基准。桌面同模型对照保存在 trials82/desktop.k6VCjj，第二轮擅自转成英文解释。没有根据这两个问句加入产品规则。

### 本机复现条件

从对应提交的独立工作树开始。读取 port/mobile.sh 和 port/git-input.sh 生成候选输入。本轮复用 trials88/native，重建记录见 trials88/rust.sh 及 rust.log。Gradle 8.13，JBR，Android SDK 36。只在新目录运行以下构建，原始证据不覆盖。G 是 Gradle 程序路径。脚本依赖本机预先制备的 labclean68 合成签名基线。严禁代入正式开发签名。

```sh
export R="$(mktemp -d)" VIVY_CODE=92 VIVY_CODEX_INPUTS="$L/trials88/native"
export VIVY_COMPILER_INPUTS="$L/turnlab/kit" VIVY_OUT="$R/out"
cp "$L/trials92/build" "$L/trials92/fixture.py" "$R/"
bash "$R/build" verifyProduct verifyArchitecture verifyAgent
```

在专用 Vivy37Turn 只读克隆启动测试副本，核对测试证书后用 install 脚本安装。trials90/local.py 由 turnlab/env/bin/python 加载 turnlab/weights，监听本机 38488，adb reverse tcp:38468 tcp:38488。用普通新聊天分别输入 goal 文件内容，在 Downloads 保存弹窗点击保存。脚本 ui/trial.py 依赖已预装的实验剪贴板助手和指定模拟器端口，若变更端口需同步更新 ui.py。保存前生成独立预期，保存后用 extract 比对，再以 restart 复核。不能对个人设备运行。

### 最新复测

7156b81，测试版 92。协议 281 断言，24 模块、31 个桥接调用、171 场景，离线 assembleRelease 及 verifyProduct、verifyArchitecture、verifyAgent。测试 APK 113105339 字节，对比 87 的 111414434 字节增加 1690905 字节。Git 压缩后 1676430 字节，core 39273499 字节。两个 ARM64 ELF 所有 LOAD 段对齐均为 16384。尚无这版在 16 KiB 设备上运行的证据。

trials92/start 记录共享推理服务器上首次 92 请求的编号。trials90/trace 是原始目录，其中还包括另一模拟器和桌面对照。trials92/split.py 仅从该编号起复制证据，未改原始请求。92 保留同一颜色失败用例定位回执，输入框与欢迎语换新值。颜色试验中，输入和改动正确，导出时模型再次提交错误的 expected 值。1277562224591083.req 包含拒绝原因、实际参数与预览值。模型识别了错误却要求再次提供值。无 APK，未安装。第三轮明确要求举例后 90 给出 Android 代码示例，见 clarifyExample90，不能抵消前一轮的失败。

```sh
python3 bench/direct/audit_restart.py "$L/trials90" 91 0 "$L/trials90/ui/clarifyExample90.xml"
python3 bench/direct/audit_restart.py "$L/trials90" 91 1 "$L/trials88/ui/probeEnd.xml"
d="$L/trials92"
python3 bench/direct/audit_receipts.py "$d/trace" "$d"/goal?
```

92 同一构建两台隔离副本，输入框 138 秒，欢迎语 144 秒，均通过系统文件保存。两份 93 各 119773638 字节，185 条源码只有设置文件变化，逐字等于各自预期。输入框保留原任务，欢迎语副本在安装前先进行普通问答。问答均只有一条模型结果，第二轮仍在复述。三项导出两项成功，不能作为发布依据。

```sh
d="$L/trials92"
python3 bench/direct/audit_turns.py "$d/trace/1277803673771875.req" "$d/trace/1277835916550875.req" "$d/ui/freshQA92.xml" "$d/ui/clarifyQA92.xml"
for j in 0 1; do
  python3 bench/direct/verify_export.py "$d/Vivy-92.apk" "$(cat "$d/valid$j")" "$d/edits$j.json"
done
python3 bench/direct/audit_restart.py "$d" 93 1 "$d/ui1/freshJob1.xml"
python3 bench/direct/audit_restart.py "$d" 93 0 "$d/ui/clarifyQA92.xml"
(cd "$d" && shasum -a 256 -c SHA256SUMS)
```

两次 92 到 93 均通过 audit_restart，appId 与首次安装时间未变，输入框副本保留任务，欢迎语副本保留最后的问答，新聊天分别显示两处不同的变更。证据目录相对于本机 /Volumes/MacExtraSSD/Codex/task-artifacts/vivy/inplace-8da9888-proof/port64。trials92/SHA256SUMS 共 129 项，清单 SHA-256 为 a1a3634abe22959f99f84e58ed4b206222aaec4aa69c77a2c1c9c1c8548bcee6。
