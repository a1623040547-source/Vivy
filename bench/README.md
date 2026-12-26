# 原生会话验收

从仓库根目录运行。协议测试需要 JDK 17 及独立的 org.json JAR。桌面原生测试需要已安装的 codex 命令、Python 3 和 Node。每次在临时目录用隔离的 HOME 和 CODEX_HOME 启动官方 app-server，请求只到回环测试端。

    bash bench/protocol.sh "$JSON_JAR"
    node bench/run.mjs --task=trace
    node bench/run.mjs --task=resume
    node bench/terminal.mjs
    node bench/search.cjs "$VIVY_OUT/seed/source.json"

trace 检查真实 exec_command 读取两个文件后能否带回随机标记。resume 在工具产生副作用后关闭进程，按同一 thread ID 恢复并检查用户输入、工具回执和副作用次数。两者的模型端均为合成协议测试。terminal 和 search 检查 Worker 局部行为。verifyAgent 另行运行应用内回放。

在隔离 AVD 上安装候选，从普通聊天输入需求。仅在全合成环境保存受信测试端收到的 Chat Completions JSON 请求体，按时间递增命名为 *.req，每个目录限定同一条对话。禁止采集 HTTP 头或用户数据。覆盖普通命令、选择技能、只读操作、撤销选择和后续问答。

    node bench/run.mjs --task=device --captures="$SYNTHETIC_CAPTURE_DIR" --skills=required

该命令按真实 tool_calls 与 tool_call_id 核验已进入上下文的回执和选择变化。不能据此判断模型自主完成能力。模型任务须注明实际端点类型与模型，在干净项目运行独立需求，并核验文件和编译结果。direct/desktop.sh 配合 direct/provider.py 提供本地模型的独立桌面对照。direct/verify_export.py 接受初始 APK、导出 APK 与独立预期的修改 JSON，核验整棵源码、包名、证书及版本。设备测试不得将真实凭据或工作区放在样例中。

tasks.mjs 保留独立工程样本和评分函数。以其 initial 创建合成工程，prompt 是唯一任务输入。评分时传入实际读取集合、回答、编译与 javap 结果等证据。未定义自动评分的样本保留人工复核。切勿把评分函数或预期值发给模型。

### Skill 发现对照

在仓库根目录运行，使用已授权的桌面 Codex CLI，每种策略每题各一轮。只使用脱敏的隔离构建快照。每轮独立临时目录。结果目录不可复用，脚本会跳过已有答案。

    results=$(mktemp -d)
    cp bench/discovery-facts.json "$results/facts.json"
    python3 bench/discovery.py "$results"

查看每题回答能否区分已编译、已安装和已恢复，区分入口清单与改动，再统计命令完成时刻、无关读取、重复读取与用量。首题可另做消融，将“引用事件号”改为仅对涉及记录的问题引用证据。CLI 统计包含桌面指令、缓存和进程启动时间。用 cat 读取按清单生成的证据文件仅衡量检索策略，手机工具的真实注册与权限另测。
