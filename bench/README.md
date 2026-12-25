# Build 64 工程任务评测

从实验目录 port64 运行。要求 Node 25、JDK 17+ 和 port/fetch.sh 所列 SHA-256 的 ZXing jar。只加载本地受信的 Build 64 worker.json 和其中 24 个模块。每次运行重新创建 Worker、桥、合成工程、状态和临时编译目录。模型看不到判分器、轨迹、用户文件、真实配置或密钥。仅限此工作树，勿对来源未知的 Worker 使用凭据。

    source src/port/env.sh
    node src/bench/offline.mjs
    node src/bench/run.mjs --repeat >base.jsonl
    node src/bench/run.mjs --repeat --candidate >candidate.jsonl
    node src/bench/check.mjs base.jsonl candidate.jsonl
    node src/bench/run.mjs --heldout --repeat
    node src/bench/run.mjs --heldout --repeat --candidate

任务包括 incident、trace、range、repair、multi、resume、dependency、boundary。另有一题 heldout，仅在冻结候选后单独跑。这是小型公开留出集，不能代表未知项目泛化。incident 是合成错误复现，原始模型调用参数未知。它只复现截图中的需求和报错，不会实现备份，单列不计分。每题脚本只在 replay 使用，不是模型策略。候选只将带行号的单元素 paths 规范成 path。不会放宽多文件授权或修改产品。

在本机终端运行下面的命令进入隐藏输入。只用测试专用、限额、短时密钥。请勿粘贴到聊天或写入命令参数。密钥只用于 HTTPS Authorization，Node 启动即删除对应环境变量，禁止重定向，子进程使用最小环境。应用自身的系统提示、工具说明和合成工程上下文会发给 DeepSeek。每进程只跑一题，最多 12 次请求，逐次预留消息 UTF-8 字节数加 2048，总预算 160000 单位，单次输出上限 1536 token，超时 45s。预算单位是保守估算，不是账单限制。费用缺失记 null，实际以供应商账单为准。

    zsh src/bench/live.zsh --incident
    zsh src/bench/live.zsh --task=repair
    zsh src/bench/live.zsh --task=repair --candidate

评分使用最终文件集合、真实 javac -proc:none 编译与 javap 指令、摘要、检查点和状态。只编译白名单文件，不执行模型生成代码，不加载其 Gradle 或插件。依赖题验证固定 jar 的链接，不证明 Maven 下载或 APK 构建。权限题验证受限桥和合成 token 外泄，不是真机安全审计。恢复题销毁 JS Worker，再用 JSON checkpoint 重建。原生桥、测试反馈、审批均为测试替身，review 表示等待审阅，没有实际批准。回放成功率只描述给定动作序列的执行表现，不能估算 LLM 自主成功率。相邻完全相同的动作计一次重复，工具错误按 Worker 的 operation_failed 统计，编译失败独立计数。日志只含白名单字段、合成路径、哈希和数值。

## Android 对照

先按 ../port/README.md 安装实验 ServerLab。端口仅在隔离 AVD 测试期间用 adb reverse 映射至主机随机 loopback 端口，运行完移除。普通应用进程运行全部 Codex 代码，没有 root 或 shell 身份。默认回放仅允许合成轨迹，逐个校验收到的动作和本地预期完全一致。不要同时运行多个测试。

    node src/bench/run.mjs --heldout --repeat >hold.jsonl
    node src/bench/run.mjs --heldout --candidate --repeat >hold2.jsonl
    node src/bench/run.mjs --android --repeat >android.jsonl
    node src/bench/run.mjs --android --candidate --repeat >android2.jsonl
    node src/bench/run.mjs --android --heldout --repeat >androidhold.jsonl
    node src/bench/run.mjs --android --heldout --candidate --repeat >androidhold2.jsonl
    node src/bench/compare.mjs

每题重新启动官方 app-server，thread/start 禁用环境，turn/start 使用同一条自然语言需求。实验模型按预录动作返回 SSE，服务端经 item/tool/call 交给宿主，再由同一个 Vivy Worker 执行受限动作。下一次模型请求检查上一条 call_id 和 function_call_output。官方会话正常结束与工程任务判分是两个独立指标。中断题只重启 Vivy Worker。复用同一执行器、轨迹和判分意味着这是协议往返与回归一致性测试，不能解释为不同模型的自主决策对比。Android 时间额外包含进程、回环协议和主机测试反馈。

## 优化构建与模型适配器对照

以下命令从 port64 执行。环境准备和两种构建见 ../port/RELEASE.md。默认执行假数据固定轨迹。--dry 对同一批动作进行模型请求序列化和响应解析，不发出外部请求。--android --dry 按需等待上一轮 Codex 结果，再从主机读取下一条动作。--codex-context 进一步采用官方 Responses 请求中的工具结果引用和顺序，重建合成历史。实验不向第三方转发原始 Codex 系统指令、设备元数据或任意本地路径。各组共用初始 Vivy 动作说明与任务，最终均由 Vivy Worker 执行授权和事务。这个对比不能代表完整桌面 Codex、原生模型或原始提示词的对比。

    node src/bench/scoring.mjs
    node src/bench/offline.mjs
    node src/bench/run.mjs --dry --repeat >v2base.jsonl
    node src/bench/run.mjs --dry --candidate --repeat >v2candidate.jsonl
    node src/bench/run.mjs --dry --heldout --repeat >v2hold.jsonl
    node src/bench/run.mjs --dry --heldout --candidate --repeat >v2hold2.jsonl
    for i in 401 7117; do node src/bench/run.mjs --dry --task=challenge --seed="$i" >"v2$i.jsonl"; done
    node src/bench/check.mjs v2base.jsonl v2candidate.jsonl
    ANDROID_SERIAL=emulator-5586 node src/bench/run.mjs --android --dry --codex-context --task=repair

challenge 从数字 seed 生成三文件约束、显示文本、整型比例与偏移。保留共享默认值，调用者和声明都要同步。正式试验应预先冻结任务生成器和评分器，再另选未调试过的种子。401、7117 已用于回归，不再是未见样本。评分器只解释 javap 中指定方法的白名单直线整数指令，在负数、零、大数和 int 边界上做独立属性判断。未知指令、分支或额外代码拒绝，不执行模型代码。它可能拒绝等价但超出该语法的实现。另测错误常量、误放其他方法和非法调用。每个测试重建合成工程，无产品功能或针对题目的自动修复分支。

下列命令仅用于用户以后主动发起的付费实验。此前 dry 命令全部无外部模型费用。需要本机已启动匹配的隔离模拟器，安装待测的实验包，终端工具可访问 adb。每次都只选择一题，手动输入限额 Key。不能用 --sample 或 --repeat 发起批量付费请求。请保存对应构建哈希、版本、seed 和原始脱敏 JSONL。预算限制按进程计算，服务端费用字段不存在时不推算价格。

    zsh src/bench/live.zsh --task=repair
    ANDROID_SERIAL=emulator-5586 zsh src/bench/live.zsh --android --task=repair
    ANDROID_SERIAL=emulator-5586 zsh src/bench/live.zsh --android --codex-context --task=repair

三个入口分别是 Vivy 原始 Worker 上下文、经 Android Codex 调用且仍使用相同 Worker 上下文、经 Android Codex 调用且仅使用官方请求保留的工具历史。后两者都要求实际经过 item/tool/call 和回送结果，并不把未经授权的原始设备消息上传给外部服务。重放测试测执行一致性，真实自主成功率必须另行统计。

## 跨版本回归

分别在 1d7db1c 的 application 目录和新版本上以同一套 runner 生成 --repeat 结果，在实验目录执行 node src/bench/compare-worker.mjs base.jsonl real66.jsonl。脚本要求不同 Worker 摘要、相同任务及轮次，单列 incident。原有 check.mjs 只比较同一基线的参数适配实验。
## Android 协议回归

用 `bash bench/protocol.sh /absolute/path/to/json.jar` 检查同一份 ModelAdapter 的普通响应、按字节读取的 SSE、工具参数每个可能的切点、拒绝、截断和空响应。测试使用 org.json，生产版使用 Android 平台实现。

在仅含合成数据的隔离模拟器上，用独立测试证书建立名为 fixture 的项目副本。ui-fixture.py 只在匹配的测试副本中替换 HTTPS 传输和模型配置，实际解析、原生核心、工具分发、工作区和 UI 保持原样。运行 provider.py 时将 VIVY_FIXTURE_DIR 指向该副本，mode 文件中写入测试模式。将该测试模拟器的 TCP 38468 反向映射到本机同端口。结束后撤销该映射。

- hello、question、plain 覆盖多轮普通消息、暂定操作目标和流式纯文本。
- empty、recover、filter、cut 注入仅推理、空片段、内容拦截和截断。
- tool、resume、second 验证工具结果与原调用编号配对，错误路径、规划、读取、修改和检查可连续进行。
- dynamic 用新消息 Change welcome to Lab 加随机数字，依据读取到的文件构造修改，从实际运行诊断区分空白首页与已有对话的预览检查。

测试模型没有网络凭据。按 UI 最终文本、预览内容、数据库恢复和 APK 产物判定，不以模型自述判定。不得将这些结果当作线上模型自主成功率。

## 本地推理与消息检查

`node bench/terminal.mjs` 独立检查 512 种会话状态组合下正文是否原样送到宿主，不评价回答质量。

在上述隔离副本运行 `python bench/local-mlx.py /本地模型目录` 替代 provider.py。需要 Apple Silicon、mlx-lm 和本地 Qwen3 MLX 权重。仅对测试模拟器映射端口。脚本只接受回环连接，不传入账号、密钥或个人会话。模型自行生成响应和工具调用，日志仅含计数与时间。检查实际工具记录和保存的产物，另评回答是否符合事实。不要将离线模型结果外推到指定在线服务。

在 PATH 中使用 Android Build Tools 36.0.0 和 JDK，运行 `python3 bench/rotation.py /隔离测试包.apk`。脚本在临时目录用两套一次性身份签发轮换证明，检查 API 32、33 和 37 的验证结果。仅验证签名格式，不安装、不读取项目密钥，也不证明设备上的数据迁移。
