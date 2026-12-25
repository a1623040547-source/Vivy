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

先按 ../port/README.md 安装实验 ServerLab。端口仅在隔离 AVD 测试期间用 adb reverse 映射至主机随机 loopback 端口，运行完移除。普通应用进程运行全部 Codex 代码，没有 root 或 shell 身份。仅允许合成轨迹，逐个校验收到的动作和本地预期完全一致。不要同时运行多个测试。

    node src/bench/run.mjs --heldout --repeat >hold.jsonl
    node src/bench/run.mjs --heldout --candidate --repeat >hold2.jsonl
    node src/bench/run.mjs --android --repeat >android.jsonl
    node src/bench/run.mjs --android --candidate --repeat >android2.jsonl
    node src/bench/run.mjs --android --heldout --repeat >androidhold.jsonl
    node src/bench/run.mjs --android --heldout --candidate --repeat >androidhold2.jsonl
    node src/bench/compare.mjs

每题重新启动官方 app-server，thread/start 禁用环境，turn/start 使用同一条自然语言需求。实验模型按预录动作返回 SSE，服务端经 item/tool/call 交给宿主，再由同一个 Vivy Worker 执行受限动作。下一次模型请求检查上一条 call_id 和 function_call_output。官方会话正常结束与工程任务判分是两个独立指标。中断题只重启 Vivy Worker。复用同一执行器、轨迹和判分意味着这是协议往返与回归一致性测试，不能解释为不同模型的自主决策对比。Android 时间额外包含进程、回环协议和主机测试反馈。
