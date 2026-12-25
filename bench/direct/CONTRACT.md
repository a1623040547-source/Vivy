# 导出、工具注册与隔离执行复核

实验路径为 /Volumes/MacExtraSSD/Codex/task-artifacts/vivy/inplace-8da9888-proof/port64。以下命令从 lab/export-contract 执行。测试使用 API 37 ARM64 4096 B、target 36、Vivy37Turn 只读副本、离线 MLX Qwen3-4B 4bit，贪心、关闭思考、最多 512 输出 token。仅使用合成输入。实验签名、记录动作和本机 socket 接入由 fixture.py 注入副本。测试包不供安装到用户设备。

## 工具契约

export_apk.expected 是完整的预览变化对象，键、值和类型必须一致。预览变化为空且设置文件未改动时，只有 {"sourceOnly":true} 能发起纯源码导出。宿主从写入时记录的草稿摘要核对当前版本，交接后 Distribution 再核对。预览仅覆盖 ScreenSpec 编译出的可见原始类型设置，不能验证任意原生界面或证明用户意图。修改了设置文件却没有可核对的原始类型变化时会拒绝导出。宿主不从工具回执反填目标。普通工具与 vivy_action 都进入同一个宿主校验。移除了 build 在有编辑时猜测导出的分支。

```sh
export L=/Volumes/MacExtraSSD/Codex/task-artifacts/vivy/inplace-8da9888-proof/port64
export R="$L/trials96"
bash bench/protocol.sh "$L/../mobile-deps/json.jar"
node services/verification/agent.cjs "$L/../core96check/seed/source.json"
```

协议和宿主测试覆盖错误类型、遗漏、多余、歧义、空白、过期、纯源码、两种工具形态以及修正后再送。JS 场景测试仅使用模拟交接。真正的导出还要核对系统保存面板和签名 APK。

## 输入和执行环境对照

- trials94/compare.py 取 trials92 的追问、颜色更新后和错误回执后三份合成模型输入。保留模板、工具、采样。短版仅保留首句系统说明，移除首条实时状态。原输入重跑在 1278267188102000.raw 生成错误的两个右花括号，截短后改为重复补丁。两种条件收到错误后均要求人工提供已有值，追问仍在复述。原始输出及编解码结果见 trials94/trace。该实验不计入实际任务成绩。
- 94 的 Android 注册项新增 Git，Rust 仍要求固定数量，启动失败，没有实际模型请求。96 使用宿主在启动时提供的唯一注册表，拒绝重复或非函数定义，只分发已注册名称。模型不能注册工具。
- bench/direct/isolated 在不含任何权限的单次服务内分别运行系统 shell 和 Termux PTY。trials94/isolation.log 记录独立 UID 99001，管道排序成功。Termux JNI 返回 255。实验使用的 termux.c 在打开从端失败时执行 exit(-1)，未取得 errno，不能推断具体策略原因。
- 主应用 exec_command 使用 Android 系统 sh 和一次性 isolatedProcess，经界面确认。无 PTY、持久工作目录或宿主存储挂载。输出限定 4096 字节，子进程等待上限三秒。未验证任意后台进程树回收或敌对负载，不能等同完整 Termux 环境。源码由单独授权的工具操作，Git 使用固定参数和临时副本。不得以应用 UID 回退执行任意命令。

## 候选记录

- c570db8，96。Rust release 重建用时 5 分 02 秒。桌面 Codex CLI 0.150.1 同一推理权重与采样，单独临时 HOME、两份项目文件、仅限读取和这两份文件的补丁。与手机共用 goal1。第一条 rg 把文字当路径，退出码 2。随后 find 命令被对照环境拒绝。见 trials96/lastDesktop 指向的 engineering 和 server.log。此对照没有完整 Android 导出能力，不能据此排名。
- 96 四项无合格导出。颜色及欢迎语均提交了 sourceOnly，宿主拒绝。输入框实际改动后自主调用 git_diff，随后只承诺导出。未见任务是更改聊天标题，模型读完文件后仅给出解释。会话前后文得到解释但仍是能力清单。另设的工具探针通过 read_source、git_grep、git_diff 返回准确行号及空差异，见 trials96/opsProbe.log。exec_command 未收到 Android 动态工具事件，未出现确认框。该名称也在 Codex 内置工具中使用，未证明具体挂起原因。
- 2eaaabb，98。用 android_shell 避免与上游命名重叠。新增按真实草稿回执声明 expected 子字段类型的 JSON Schema，无预填目标值。预编译日志 preflight.log 属于改名前的构建，实际测试包以 build.log 为准。317 个协议断言，171 个 JS 场景。trials98/trace 按本机单调时钟记录合成输入 req、未经适配的 raw 和 Chat Completions 格式 res。检查实际测试应排除明确要求调用工具的探针。二进制由 trials96/native 提供。两版均未接入真实云端模型。

```sh
for n in 96 98; do
  d="$L/trials$n"
  python3 bench/direct/audit_receipts.py "$d/trace" "$d"/goal?
  python3 bench/direct/audit_export_schema.py "$d/trace"
done
```

## 98 逐项复核

候选 2eaaabb。测试输入包 113110095 字节，比 92 增加 4756 字节。四项普通聊天均经保存面板导出，按整棵源码树和预先生成的期望逐项核对，186 项仅 screen.json 有差异。四份 99 是互相独立的更新，每份 119777734 字节。相同包名和测试签名，非正式交付版。颜色、占位文字、欢迎语、标题任务分别用时 194、173、180、206 秒，包含模型排队和模拟器编译。Git 差异由颜色和标题任务主动请求。输入框及标题为英语任务。测试使用英语界面，未覆盖不同本地化渲染或多文件工程。

```sh
d="$L/trials98"
for i in 0 1 2 3; do
  python3 bench/direct/verify_export.py "$d/Vivy-98.apk" "$(cat "$d/valid$i")" "$d/edits$i.json"
done
```

独立 shell 探针明确要求运行一条不含私有数据的命令。1279815385480791.raw 为模型调用。UI 脚本仅在确认框内容逐字等于预设的无害命令后点 Continue，ui1/shellApproval.png 显示实际提示。1279834606721458.req 收到宿主输出 99006 和 2，分别是隔离 UID 和管道单词计数。含确认等待总计 6289 ms。没有使用 adb shell 的 UID 运行这个命令。

```sh
python3 bench/direct/audit_turns.py "$d/trace/1279793855912458.req" "$d/trace/1279846926884125.req" "$d/ui/freshQA98.xml" "$d/ui/clarifyQA98.xml"
python3 bench/direct/audit_restart.py "$d" 99 2 "$d/ui/clarifyQA98.xml" --slot '' --color
```

两轮普通聊天问题各出现一次，无无关工具、重复气泡或误续跑。第二轮模型仍主要复述能力，解释质量未通过。颜色更新后新聊天中 #FAFF0F 像素为 2145774，更新前为 0。像素检查用 Pillow 读取截图。覆盖安装仅在已核对的合成应用副本上通过 adb install -r。此证据不覆盖用户操作系统安装确认、自动恢复未完成任务或跨语言行为。

### 本机实验条件

重新测试必须复制脚本到新的空目录、生成新值并分配独立 AVD 端口，绝不覆盖旧收据。Gradle 8.13、JBR、Android SDK 36。trials96/rust 从 trials88/local 的离线副本重建 ARM64 core，使用本分支 port/mobile/main.rs。trials98/build 在独立 fixture 目录以 VIVY_CODE=98、VIVY_CODEX_INPUTS 指向 trials96/native、VIVY_COMPILER_INPUTS 指向 turnlab/kit，调用 Gradle 的 assembleRelease verifyProduct verifyArchitecture verifyAgent。测试签名只来自实验基线。trials98/go 和 ui/trial.py 分别经两个副本发送 goal2、goal0 和 goal1、goal3，系统选择器保存到 Downloads。trials98/local.py 仅服务回环 38490，由 adb reverse tcp:38468 tcp:38490 连接。真实模型调用需要本机 turnlab/env 和 turnlab/weights，未使用在线服务。另一个隔离副本中的故障实验只允许 fault/goal2，使用 fault_proxy.py 回环 38491 转发至同一模型端，首次生成 export_apk 时将其参数替换为非视觉声明，保留原调用 ID。此项单独记录，不加入自然任务分母。

故障用例在 1279983475738875 产生了正确参数，代理向测试应用传入 sourceOnly。1279996961740916 包含原调用 ID 的拒绝回执，模型以新调用 ID 一次纠正，2 分 04 秒后经保存面板导出，身份与整棵源码校验通过。audit_export_schema 读取注入前的模型输出，audit_fault 另核对注入内容、回执和纠正。故障 APK 未安装。

```sh
python3 bench/direct/audit_fault.py "$d"
python3 bench/direct/verify_export.py "$d/Vivy-98.apk" "$d/fault/Vivy-99.apk" "$d/fault/edits2.json"
python3 bench/direct/audit_restart.py "$d" 99 1 "$d/ui1/freshGit.xml"
python3 bench/direct/audit_restart.py "$d" 99 0 "$d/ui5604/freshHistory.xml" --slot 5604
python3 bench/direct/audit_restart.py "$d" 99 3 "$d/ui5606/freshHistory.xml" --slot 5606
```

颜色和输入框在各自原来的模拟器副本安装。另两份 99 为避免同版本覆盖，先分别在独立只读副本安装同一 98 测试包并建立一轮问答，再分别用已验证的更新包覆盖。核对首次安装时间、UID、版本、新聊天显示及保留的可见消息。没有将四项变化合并为一个包，也不能把同一份设置文件的四项变化外推成任意工程任务成功率。

四次覆盖后的界面与会话检查均通过。trials98/SHA256SUMS 有 306 项，清单 SHA-256 为 ea9a53e049bcac2688aa8faafe34c2e422cc4fc893ee350bd7b6e5dbd2f35408。trials94 和 trials96 分别有 107 和 197 项。每个目录内执行 shasum -a 256 -c SHA256SUMS。实验未解决 Git 分发合规材料、正式签名迁移、真实模型服务协议、完整交互式终端和系统安装授权后的任务续跑，需独立审查。
