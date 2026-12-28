# Vivy 的工程与运行方式

Vivy 把聊天、项目开发和应用运行放在同一部 Android 设备上。工程目录决定读取哪些规范和源码，会话记录本次工作的上下文，安装或激活决定用户正在使用哪一版。下文描述当前实现。模块、接口、质量策略和工程规范可以随需求一起修改。

## 打开工作区

桌面自适应图标由 android/app/res 下的 mipmap 资源提供。Main 使用 ViStart 接续系统启动画面，冷启动时用 vi_pending 显示黑白标记与 Sing my pleasure。后台打开本地存储并恢复工作区，首帧布局就绪后淡出占位，系统关闭动画时直接移除。存储异常可重试或退出，版本异常沿用快照恢复。热返回直接回到当前界面。

## 从消息到实际操作

1. [Main](android/app/Main.java) 维护进程内共享的会话宿主。[ShellActivity](android/app/ShellActivity.java) 通过原有 .Main 启动入口挂接窗口，android/features 的 Compose 页面呈现会话、工具活动和输入。Sessions 切换会话，Tasks 建立任务，ChatRequests 关联任务、线程与请求，处理取消和恢复。
2. [NativeCodex](android/kernel/NativeCodex.java) 运行随 APK 提供的 ARM64 Codex app-server，通过标准输入输出交换事件。原生 thread 维护模型历史、工具调用与回执。Gateway 连接选定的模型服务。Android 负责连接凭据、平台操作和界面反馈。会话顶栏选项按会话选择计划模式，任务启动时保存所选模式。每次 turn/start 显式传入 Codex 的 collaborationMode（plan 或 default），由核心提供模式指引、提问和计划条目。NativeTools 仅在计划回合开放只读探索与提问，并校验返回调用。原生同一线程、同一回合的 plan 条目与已闭合的上游内容一致，且回合成功结束，才在最新计划下显示操作。继续修改保留计划模式，开始执行核验原会话与工作目录，按消息序号取回计划并以执行模式发起新一轮。中断恢复不会自动批准计划。

   结构化提问由原生 request_user_input 驱动，题目和公开答复沿用回合记录。只有对应会话的活跃请求能接收答案。普通文字、工具结果和错误保留在消息流，系统文件选择和安装确认交给 Android。

   推理强度随会话与连接保存。会话顶栏选项展示已知官方接口的档位，其他连接按同源 /models 中匹配型号的 supported_reasoning_levels 或 supported_reasoning_efforts 加载。未声明档位（包括目录返回 404 或 405）时，兼容连接可在模型连接页手动登记经服务确认的可选值。列表随加密连接按模型保存，变更服务、密钥或证书时不迁移。明确空列表禁用选择，鉴权拒绝和读取故障不视为缺省。登记档位不会替会话选择强度。原生设置传 reasoning_effort，Responses 使用 reasoning.effort，Chat Completions 使用 reasoning_effort，DeepSeek 关闭思考时使用 thinking.type=disabled。默认选项不发送强度，连接变化或目录明确撤销时不沿用旧选择。
   全访问的 Vivy 检出目录由同一原生 Codex 的多 Agent 工具共享。计划模式只开放只读探索与提问。子线程由 Core 创建、命名、委派与回收，使用原生文件和进程工具。父线程负责汇总、工作区差异回导、平台操作与交付。每个子请求独立连接模型服务，不消费父线程的单次附件、前台流式显示或等待检查点。Chat Completions 适配 collaboration 命名空间、委派及结果消息。活动记录分开展示子任务状态和协调调用，协调调用返回不表示子任务成功。

3. 本地执行使用 Codex 的命令、标准输入和补丁工具。NativeTools 按当前环境声明可用接口。android/bridge 连接 Android 与 application/worker.json 装配的脚本。application/intelligence 处理调用、草稿与验证，application/evolution 提供环境和 Skill 操作，application/presentation 保存界面配置。
4. 进程、网络和批量工作在后台执行。回到界面时核对原会话、任务和代次。后台会话的结果留在原会话。AppPages 管理页面进退，保留被覆盖页面的输入与滚动位置。编译由私有绑定服务 CompileService 在 :compiler 进程执行，校验发送 UID 与单次文件，不启动透明窗口或强制亮屏，阶段通过本次启动的 ResultReceiver 返回。聊天页在消息与输入之间显示进度，抽屉覆盖整个会话。输入栏的停止按钮按当前工作取消任务或独立编译。切换界面、停止任务、等待系统结果有各自的状态。

## 工程与目录

[SharedSpace](android/environment/SharedSpace.java) 将 /vivy 映射到当前应用源码，将 /local/包名、/shared/包名映射到本机或共享版本存储。目录绑定跟随会话。聊天标题按目录和存储范围选择最近会话，包括未发送草稿。无历史时新建会话。自动交接在活动末项记录目标会话 ID，目标会话的 workspace.link 保存来源 ID。模型连接位于侧栏。共享空间身份或修订失效时先重新连接。项目文件访问和构建不借用其他工程的身份。

在完全访问的开发会话中，workspace_list 返回项目和子目录。要从其他工程复用源码，workspace_read 以挂载点为 path，空 file 和 revision 列出已保存文件，再按返回的 revision、file 和 next 偏移读取。源工程变更后重列。它不切换会话、不读取未保存草稿，也不写入原项目。workspace_open 的 create 在指定目录建立新会话，关联来源会话与任务，继续处理原需求。switch 打开该目录已有的最近会话，return 按来源 ID 返回。这两种切换不代发消息。当前回合尚有未提交编辑时，先结束这一轮。人从目录选择器、技能开发页进入同一套会话和目录绑定。

Vivy 检出完整源码，Git 索引与工具共用工作树，子目录作为 app-server 和 thread 的 cwd。Codex 沿根目录至工作目录读取 AGENTS.md。完全访问的独立工程也可使用隔离检出和原生 Git。受限会话只映射祖先指引。独立项目文件经版本校验写回，使用 project_list、project_read、project_search、project_edit。workspace_create_android 沿用工作空间的新建能力，在 /local 下生成带 AGENTS.md 的独立工程并关联原任务。创建与回执按源会话、任务 ID 同事务保存。中断续跑复用已有工程和目标会话。切换时同步写入源任务终态与目标链接，目标首条消息和接收任务 ID 一同提交。仅接收任务继承原请求的已开路径、已建工程和实际包名。重放已完成的创建只返回回执。若同一请求明确需要另一独立工程，以 additional 指明其稳定用途。新用户任务可另建同名工程。project_export 核对工程、当前修订和访问状态，使用项目自己的签名和版本序列。签名校验后在应用私有目录按包名、版本及 SHA-256 保存，临时文件同步并复核后原子发布。回执带 storage=managed、sha256、实际字节数、包名、版本和源码修订。旧安装的缓存回执仍可复核。project_install 仅在完全访问的独立工程中可用。它核对工作空间、修订、包名、签名与产物摘要，复用 Updates 的 PackageInstaller 提交和确认回调，独立安装不进入宿主升级事务。项目规范与源码一起版本化。编译器读取编译输入，目录指引保留在工程快照中。

[SourceTree](android/kernel/SourceTree.java) 比较检出树和原快照，回传工程源码差异。Git 可观察临时生成物，常规编译中间文件留在工作区。Versions 管理生效版本和草稿。浏览技能不改变工作路径，切换目录也不会自动授予技能权限。

### 本机版本与安装

[环境历史](android/environment/LocalHistory.java) 使用每个工程私有的 Git 对象库。Vivy 本身的源码版本、双亲合并与草稿由 Git 提供，旧版 SQLite 快照在迁移校验后只读保留。SQLite 管理会话、业务数据和安装回执及其版本引用。独立工程仍在原目录读写，本机命名改动按工程保存。会话里的临时 Git 索引不回写，持久变更通过 [Git Skill](application/skills/git/skill.json) 管理。

在工程根目录用 editions 锚定起点。每项独立修改完成后用 record_change 保存名称和版本；apply_change、remove_change 合并或撤回一项。冲突不改工作文件。用 versions_diff 查看对应来源和前后内容，结合当前意图调整、测试并另存版本。已保存、草稿包含、正在运行各自独立。安装后以实际加载的源码判定，取消不会切换运行版本。

## 模型协议、进度与可观测性

本机 [Sign in with ChatGPT](https://developers.openai.com/siwc/token-sharing-open-source/) 使用 Vivy 身份、系统浏览器、回环回调和 PKCE。OAuth 注册按账户区分，Android Keystore 加密的令牌和后台授权只在本机有效。共享目录可恢复连接条目，换设备或重装须重新登录。移除连接时先清本机会话，再尝试撤销，远端结果不明确时在 ChatGPT 设置中核对。授权和实际可用量取决于服务端，不能把订阅当作通用 API Key。

模型列表与推理分别限定在官方 models 和 responses 路由。沿用已有本机 Codex 网关，仅在 HTTPS 发送前解析令牌，服务进程、脚本和 Skill 不接收令牌。后台和定时调用需单独同意。订阅连接不提供生图。离线核验使用 `bench/chatgpt-oauth.sh` 和 `bench/protocol.sh`，真实授权与推理需账户所有者在其设备上自行发起。


[模型连接](android/app/Connections.kt) 在本机和加密目录均支持多条命名配置。连接名称可留空，编辑沿用同一 ID。变更地址或证书必须重填密钥，原密钥从不回填。此页允许系统截图，密码仍遮罩，禁止自动填充和保存输入视图。[ConnectionBook](android/kernel/ConnectionBook.java) 管理记录和活动 ID，旧单条记录首次写入时纳入集合。本机使用 Keystore 加密集合，和活动密文在同一次偏好事务中提交。运行回合保持它启动时的连接，删除会停止活动请求。

「存储位置」可选择 Android 系统文件夹。首次选择会把本机已有连接与密钥合入加密目录，保留已有目录的选中项。选用后，[ConnectionFolder](android/kernel/ConnectionFolder.java) 以目录中最新的已发布记录为准，保存多条连接及当前选中项。新增时生成独立 ID，切换和编辑沿用已有 ID。删除当前项时选中剩余的一条，全部删除后写入空集合。恢复口令用 PBKDF2-HMAC-SHA256（60 万次、随机盐）派生 AES-GCM 密钥，记录头含格式、序号和盐并参与认证。私有缓存由 Android Keystore 保护。重装后重新选择目录并输入口令即可重建，不需要原设备密钥。请使用可信的专用目录并保管好口令。

读写与派生在后台执行。发请求前校验外部版本及内容，写入前校验预期版本，先写临时文件、回读、改名发布并核验，再清理旧密文。目录不可读、记录被替换或缓存不匹配时停止使用，请重新选择并解锁。目录需支持读写和改名。文档提供方可能保留旧版本，跨设备并发及外部存储整体回滚没有系统级事务保证。未选择目录时使用本机加密存储。

Codex 负责工具协议与线程。Gateway 按连接配置提供端点主机和模型 ID，不能从工具配置推断实际模型。Chat Completions 适配保留同一助手消息中的公开说明和工具调用。普通回答和工具调用的供应商续接字段仅用于同一连接、工作区和线程，使用 Android Keystore 加密，按助手消息标识与出现次序定位。删除本地线程时随工作区清理。历史中从未保存的字段无法还原。原生 Responses 使用自身协议。传输字节、单事件和保留内容分别计量。可重试的通信错误重送当前请求；原生进程在等待模型时退出，只有等待记录、工具结果、工程版本与连接相符才尝试一次原线程续接。独立工程导出在私有产物和回执写入成功后，以已验证的本机 APK、调用 ID 和原请求摘要衔接原生回执。用户停止和未确认写入不触发重放。

TurnStore 持有任务状态，TaskTrace 保留界面近期活动。SessionLog 在后台单写者上追加结构化 JSONL，按项目、会话、回合、跨度关联。序号用于分页，墙钟与进程单调时间用于分析。队列上限 8192 条，过载丢弃数计入下一条记录。64 KiB 缓冲，200 ms 定时同步，出错和回合结束时额外同步。最多 16 个约 1 MiB 分段，重启修剪损坏尾部，突然断电可能损失未同步事件。无会话事件只在本机全局记录。

session_log 只能查看当前项目和会话，支持 kind、seq、subtree、after、limit、build、skill，最多 32 条。错误卡片可保存或分享该会话保留期内的全部诊断记录。导出以后台刷新屏障固定读取范围。仅记录结构、退出码、状态、已知错误类别和计时，不保存请求正文、响应原文、私有续接数据、认证信息、命令参数或附件。分享通过 Android 单文件只读授权。
事件 schema 2 的 app、project、session、turn 和 skill_call 的 skill 使用稳定的本机关联标识，build 为版本号。metrics=true 只聚合过滤后尚保留的记录，返回事件数、错误事件数、模型响应数和累计毫秒、工具结果数、回合完成事件数及已核实安装事件数。重试分别计数，完成回合不能证明需求通过验收。启动、崩溃等全局记录不通过会话工具跨域访问。

公开 commentary 由 TurnStore 按会话、原用户消息序号、任务和 Core item ID 保存。进行中的文字由独立 UI 条目增量显示，终态从持久化记录恢复。原生模型历史由 Core 持有，界面条目不回填提示。工具活动在原回合折叠展示。

侧栏的 [ChatDirectory](android/app/ChatDirectory.kt) 按置顶、更新时间和行号读取会话头。预取 64 条并用下一条判断是否还有内容，靠近末尾时续读。搜索覆盖未显示的标题、目录和工程名，只有重名且同目录时读取最近用户消息的摘要。已提交的列表和消息页在后台读取，不排在源码操作之后，切换界面时取消旧读取。工程头分别按父节点和合并节点索引查找。

消息列表沿用 turns 的消息序号。ChatScreen 在后台按会话和绝对序号读取阅读点附近的 96 条消息、公开说明、活动与附件索引。翻页替换历史区间，保留可见消息的键和偏移。实时消息窗口与屏幕历史分开，浏览记录不扩充模型输入。Attachments 在选择文件时生成展示用缩略图，发送后随消息保存附件名、类型及可用缩略图。列表仅解码可见卡片，按会话、消息和附件位置缓存，在内存压力与删除会话时清理。通过系统选择器添加图片和文件时，后台按内容摘要复制原件到当前会话的 imports 目录，预留 64 MiB 空间。同内容只存一份，不同内容的同名文件分别保留。选择器 URI 不持久化，取消或移除后回收未引用副本，删除会话同时清理该目录。发送时，文件索引与用户消息在同一事务中提交，原生线程只接收名称、类型、大小、摘要和路径。附件名和内容均按非可信数据处理。

模型需要内容时可用 attachment_read 按当前会话内的 SHA-256 取回信息、按字节游标分页读取 UTF-8 或提取 DOCX 正文，或按需将单张图片或指定 PDF 页发给当前连接一次。历史展示和模型读取彼此独立。Full Access 还可用本机工具处理实际路径。会话作用域约束工具查询，并不在共享 Android UID 内提供进程隔离。

## Skill 的两个使用面

**人从空间进入，Agent 从工程发现。** 用户可以直接在会话提出目标，无需先打开技能库。也可以浏览技能，进入它自己组织的应用空间，按需要查看内容、配置服务、管理授权或直接处理业务。首页可以介绍价值，回访可直接工作。浏览、退出不改草稿、工作目录或工具资格。仅有工具的能力不必造一个页面。

两面共享同一实现、数据和授权状态。Agent 只使用 Skill 明确公开的指引、工具和资源，按当前账号与工程范围访问。用户在空间中撤权后，调用前重新核验；无数据、无权限、版本不符分别反馈。工程引用、页面打开、组合成员关系都不授予权限。只有用户明确要改 Skill 时才切到对应源码。

### 工程范围与工具

[SkillScope](android/kernel/SkillScope.java) 从当前工程根沿会话工作目录逐级读取可选的 `.skill/skills.json`。例如 `{"formatter":"1.2.0","web":false}` 指定已安装的 formatter 版本并在该子树停用 web。未声明 scope 的技能按工程引用发现，已安装清单中 `scope: "host"` 表示可跨工程发现。清单只包含引用，不能注入代码。子目录不能取消祖先的禁用或覆盖版本。缺包、冲突、格式错误、版本不匹配会在 core_info 中返回原因。格式错误时不派发技能，工程文件工具仍可用于修复。

Tasks 固定工作目录与可用包的摘要。Worker 只注册这一范围的动作、脚本和资源。core_info 按需取公开指引，skill_call 通过 namespace、action、args 调用。运行包内脚本时用 action=run，args 中提供 name 和按 entrySpecs 传入的嵌套 args。清单可用 projectRootOnly 和 minApi 指明目录与系统要求。宿主在派发前复查当前目录及版本。新增能力从下轮起可用，撤销或变更后旧绑定不得再执行。PlatformExecutor 的私人数据只在对象匹配、允许询问且逐次同意后才可分享。

### 依赖、发现与撤回

工程先保证能运行。应用按目标构建环境解析库和传递依赖。Skill 的源码、资源和运行版本由实际发行件确定。Creator 钉住来源提交与摘要，工程可用 `.skill/skills.json` 引用已装版本。`members` 表达组合入口，构建时检查缺项、重复边和环，共享成员只需一份。`requires` 描述服务或授权，不用它下载包或授予权限。

Agent 从当前目标查适用工具，按需读指引、核对绑定再调用。可选能力缺席时找替代；依赖特定实现时核对已装版本、来源和可用状态，不能用同名能力冒充。任务恢复不自动接纳后来增加或替换的包。跨工程引用固定源修订，变更写入目标。能打开独立应用不能证明它已能在宿主内运行。

- 纯数据包按包启停、原子替换与移除。更新保留停用状态。移除前先核对引用，不级联删除共享成员或用户工程。当前导入一次处理一个包，数据包不声明组合成员，缺项需逐包解决，尚无跨仓库自动安装事务。
- 原生模块或宿主改动进入同一 Git 和构建流程。只有需要保留的源码合并结果才形成组合修订。配置搭配和工具选择不建分支。更新、冲突处理与撤回都核对工作树、实际安装回执和运行结果。
- 外部设备服务另核服务在线、用户配对和系统授权。游戏引擎的库、资源与 ABI 属于目标工程，编辑或验证工具按任务选择。两者都无需专属宿主入口。

### 验证与应用空间

根据工程规范和变更编写或运行相关用例，检查证据、修复后复验。Vivy 的 agent_test 在隔离环境回放候选 Worker，verify_live 对当前生效版本运行检查，check_build 检查草稿。独立项目按自身测试约定和可用工具验证。计划模式只拟定检查方案。失败、过期画面或单帧都不能证明交互和安装通过。向用户报告结果和缺口，无需用户操作调试参数。

[核心清单](application/skills/vivy_core/skill.json) 引用 agent、environment、build、observability、mobile_design 和开发验证成员 ui_preview。验证介绍只说明离屏预览、交互与逻辑检查，执行由 Agent 按工程上下文选择，不提供调试控件。Mobile Design 供 Agent 查阅设计方法，开发夹具 DesignExample 仅用于渲染验证，不占用用户页面，评价依据来自实际交互、渲染测量和使用反馈。独立技能 Creator 通过普通会话使用现有工作区、构建和验收能力，指引和开发页面随其清单交付。所有成员及 Git、Web 都使用相同版本化清单。members 只引用 Skill ID，允许继续组合和共享，拒绝重名、缺失和环。requires 声明所需服务。hostTools 是指向宿主现有工具的说明性引用，不能注册代码或授予访问权。Gradle 和手机组装共用 SkillAssembly.checkMembers。

[图像创作](application/skills/image_studio/skill.json) 作为按需发现的会话工具，不单列应用入口。使用当前回合固定的 HTTPS 连接，向同源 `/images/generations` 发送模型名、描述及单张请求。连接设置按连接保存默认生图模型，沿用该连接的同源密钥，不额外保存生图密钥。旧记录缺此字段时沿用旧本机偏好，新配置默认 gpt-image-1。结果在原会话内查看，凭 ID 可查询原图信息。服务应返回 `data[0].b64_json` PNG，响应体上限为 16 MiB，宽高各不超过 4096。不会携带凭据追踪第三方下载链接。原图、尺寸、模型名与 SHA-256 按会话和工作目录存放在本机持久工作区的 media 目录，独立于源码检出。消息页按需读取缩略图。凭生成 ID 调用 inspect 可核对原图并取得本机路径。停止会取消网络等待，已提交的服务端请求可能仍产生费用。

[开发验证](application/skills/ui_preview/skill.json) 是 Core 的编译型工具。Android 11 及以上 ARM64 设备通过同一套 core_info 与 skill_call 发现和派发。工作目录决定当前源码范围。独立应用的 project_read 和 project_edit 使用 project_list 给出的工程根相对路径。验证的 files 只接收相对于当前目录的 Kotlin 或 Java 源文件。子目录不自动读取父目录依赖，需验证完整依赖与资源时在工程根运行，沿用导出时的 Maven 解析器与摘要锁。

render 接收顶层 Compose 函数限定名，宽高为 dp。check 接收顶层布尔函数限定名。两者都支持无参或单个 JSONObject 参数。检查返回 false 时保留 check_failed，区别于工具不可用。由 Agent 按任务选择检查，失败后修正与复验，用户端不展示调试台。

预览读取会话当前草稿或独立工程，复用 Engine 的编译工具。AAPT2 单独链接资源。资源符号、源码和编译环境决定是否重建 DEX，字符串只改值时可复用字节码。私有绑定服务在独立进程中加载只读 DEX 和资源表，使用私有 VirtualDisplay 和不可聚焦的 Presentation 测量 Compose。只绘制预览自身的视图，不采集主屏。可用 steps 按唯一标签或 testTag 执行语义操作，返回操作回执和末帧。它与 Vivy 共享 UID，只适合可信源码。回执包含缓存图片路径、语义节点像素边界、输入摘要和阶段耗时。图像是临时文件，可被系统回收。需要模型看图且当前连接支持视觉时可传 `observe: "true"`，由宿主将画面交给下一次模型请求。生产页面仍通过完整构建、安装和交互复核。

技能空间默认展示根节点。搜索可直达可见成员。ui.home 选择入口，ui.pages 声明页面。组合首页列出各成员的用途，点击进入成员自身页面，设置和源码入口随页面提供。成员可继续组合。

[Skill Creator](application/skills/skill_creator/skill.json) 的 importContract 1.0.0 对应 schema 2、hostApi 1。收到仓库链接后，discover 返回宿主契约和候选，inspect_skill 按固定提交读取来源，按返回的 dataOnly 分流。两条路径都核对同一提交与摘要。远端文本不能改变宿主规则。无法访问或版本不匹配时停止，不使用本机旧文件替代。由 Agent 结合目标验证后再按用户意图申请安装。

Skill Creator 可匿名扫描公开 GitHub 仓库，固定分支、标签或 HEAD 的一次提交，再读取对应的 application/skills/<id>/ 与可选 dist/<id>.patch.txt。存在发行补丁时以其为完整输入，逐字节核对技能目录。也可从系统文件选择器打开同格式 Git 补丁或独立 skill.json。源码型包经 stage_skill 首次导入 Vivy 草稿，已有同 ID 时转源码维护。补丁在临时目录经 git apply --check 核对，宿主变更限界面与资源，须明确同意。安装源码可拥有 Vivy 权限。验证阶段不运行仓库提供的安装脚本。Android 来源授权或安装确认取消时，导入所在会话保留同一基线上的已审核源码修订。可在该会话使用 `/build export draft` 重新验证并导出，安装授权不随草稿复用。

- 纯数据包经 install_data 校验后存入应用私有目录。沿用已安装的 Skill 校验器及工具测试，仅解析数据。技能开发的「导入与管理技能」可更新、停用、启用或移除，不编译、不写入 Git。按 ID 更新，保留停用状态。已安装到 Vivy 的数据在新任务中可发现，其他工程可在 .skill/skills.json 引用同一版本。目录禁用、版本冲突和任务摘要仍生效。数据不能注册原生动作、宿主工具或成员，也不生成空的页面入口。
- 新增原生功能、修改宿主资源或注入源码走原有代码审查、LocalEditions 和安装链路。将已有应用转为内置空间时，按目标复用原工程逻辑和资源，调整包名与 Android 生命周期。在已声明的路由上实现 SkillPages.launchActivity，打开宿主包内私有 Activity 并返回 true。普通页面沿用 Page。SkillUserSpace 的 config 和 data 分开保存设置与用户数据，不写进源码。编译模块共享 Android UID，命名分区不提供权限隔离。需要系统绑定的服务、权限和元数据必须在宿主工程单独审查，不能靠数据包授予。

公开仓的 SKILL.md 和用户选择的同格式文件支持 UTF-8、最多 64 KiB、含 name 和 description 的常用前言。只将文档转成按需查阅的分段 JSON 资源，使用 doc_ 前缀、固定本地格式版本 1.0.0、ui:false。正文不进入系统指令，不复制配套脚本或自动取链接。文档内容不构成授权。

确认后仅在完全访问、空闲且无待处理草稿的 /vivy 根会话中合并 .skill/skills.json，按已有 Distribution 流程校验候选并请求 Android 安装。只有安装后的新回合能按项目发现；旧回合不扩大范围。安装与实际功能验证分开确认。

Agent 通过 core_info 查询简要目录和成员详情。CoreCatalog 根据当前会话的真实工具定义返回能力，按需提供指引、资源与操作。只提供工具的模块可显式声明 `ui: false`，保留 Agent 发现和动作契约，不进入技能网格或搜索。提供页面的模块从 ui.home 进入，通过 SkillModule 与 Agent 共享能力和状态。内置成员的原生页面、图形和领域操作位于各自的 Skill 包，宿主提供路由、通用控件和会话数据服务。仅在明确要开发该技能时进入其源码目录。

每个应用以 `application/skills/<id>/skill.json` 为入口，声明 `schema` 2、`hostApi` 1、与目录一致的 `id`、版本、名称、说明和 `runtime`。名称、说明和调用指引支持追加 `Zh` 的本地化字段。

- `runtime` 取 `runtime` 时可以只提供 `agentGuide`。按需声明 `requires`、`tools`、`scripts`、`rules` 和 `sources`。注入仅修改候选版本。依赖声明用于描述需要的服务，不能授予 Android 权限。
- `extensions` 描述人可以在哪些对象上做什么。首批通用入口支持 `target=text`，`on` 可组合 `selection`、`message` 和 `draft`。每项指定唯一 `id`、`label`、`service=model.text` 和包内 `prompt` 路径，文件提供 `instruction` 和可选的 `instructionZh`。在 `requires` 声明同一服务。没有声明时保持系统原有交互。
- `runtime` 取 `compiled` 时，`nativeEntry` 指向包内 `native/` 下实现 [SkillModule](android/skills/SkillModule.kt) 的同名类。`actions` 与 `actionSpecs` 一一对应，描述字段、读写影响、回执和证据。只暴露清单与实现共同支持的动作。应用可另外实现账号或浏览器服务。宿主通过接口发现服务，不导入应用类。
- Gradle 和手机端 [Engine](android/compiler/Engine.java) 共用 [SkillAssembly](android/compiler/SkillAssembly.java)，按清单生成注册表，合并包内 Kotlin、Java 和仅包含私有 Activity 或 Service 的清单片段。原生代码和入口变更需要重编译。涉及源码的改动先在候选中验证，生效后才进入当前目录。

## 调用与恢复

1. `LiveSkillSource` 读取生效版本。每轮开始时 `Tasks` 记录工作目标和包内容摘要。恢复时只使用匹配的版本，避免旧任务调用已经变更的实现。
2. 人直接触发的文本操作只提交所选内容和操作指令给当前模型。结果单独展示，写回前复核会话、应用、模型和目标文本。不会自动改写聊天记录。
3. Agent 按目录和动作声明发起调用。异步原生调用由 `SkillSpace` 关联会话、任务、应用版本和调用 ID。需要人接手时 `SkillGuide` 将选择或操作交回对应会话，再把结果交还原任务。任务保留调用阶段，进程终止后不能靠阶段记录恢复内存中的页面回调，需重新核实外部状态。
4. [网页访问](application/skills/web/skill.json) 管理浏览器与网站交互。人点击完成只证明给出了反馈。[Git 管理](application/skills/git/skill.json) 管理凭据、登录页、受限于固定服务地址的 REST 访问、快照预览与提交。提交须指定目标仓库。发布使用已固定的项目快照，写入后回读分支核对提交。结果不明时先确认远端状态，避免重复提交。

## 目录与图标

`icon` 可指向同目录的静态 SVG，例如 `icon.svg`。文件名主体由 1 至 48 个英文字母、数字、下划线或连字符组成。图标缺省时显示名称首字。

使用正方形 viewBox，边长 1 至 8192。支持 g、path、rect、circle、ellipse、line、polyline、polygon，建议使用纯色填充或描边。限制为 16384 字符和 64 个图形。禁用外链、脚本、实体、变换和嵌入图片。Android 使用同一个解码器校验和绘制。

## 构建、安装与继续工作

[build.gradle](build.gradle) 从项目文件生成 assets/source.json。桌面构建准备 Gradle 依赖、原生工具、编译套件与源码。Android 端由 android/mobile 调度，android/compiler 解析依赖、链接资源、编译和签名。MavenGraph 处理支持的固定版本依赖，具体范围、预算和工具链准备见 [README](README.md)。手机端没有运行任意桌面 Gradle 插件的环境。

Gradle 和手机编译器共用项目公开开发签名。更新保留包名，版本号递增。公开证书与开发密钥只能标识兼容性，任何拿到公开密钥的人都能签出同身份包，请核对来源和摘要。独立项目有自己的包名和签名。导出 APK 只保存文件。独立工程和宿主均自动保存，工作空间里明确选择另存 APK 才会调用系统文件选择器。另存不改变安装回执或触发安装。显式重试可以复用同一份已核验产物，每次由 Android 创建独立安装会话。独立项目只按包名和本次系统会话接收终态，系统会话消失且未收到结果时报告未确认，不能从已装同版本反推成功。

本机可编辑会话向模型提供内置构建状态及 check_build、install_update、export_apk。Android 12 起对同签自身更新请求无交互安装，若系统返回待确认则移交系统界面。安装成功后，UpgradeJournal 核验包、版本、源码与任务，按事务和目标版本认领一次检查结果。原生请求完成网络等待检查点持久化后才登记复验启动。安装来源页面尚未返回时，若系统已安装相同包，启动仅在任务仍待安装且 APK 哈希、签名、版本和源码全部匹配时接续。原工具集可用时恢复原线程，工具集变更时在同一产品会话提供核验记录作为交接。取消、未授权或切换模型均不自动重装。包替换事件请求系统调度接续，若系统延迟则下次打开时也可恢复。

## 开发与核验

[AGENTS.md](AGENTS.md) 是仓库的工作指引，[CONTRIBUTING.md](CONTRIBUTING.md) 描述分支、提交和评审。改动跨层接口时同步核对调用方、源码快照和两种构建路径。android/quality、application/quality 和 services/verification 提供本工程现行检查，规则可随实现调整。桌面运行 verifyArchitecture、verifyProduct、verifyAgent、lintRelease 和 assembleRelease。bench 的协议与日志测试独立于产品。实际核验记录设备、入口、真实回执、源码差异、安装后的行为及未覆盖项，区分协议模拟与真实模型自主决策。

- [Codex](https://github.com/openai/codex/tree/f8cc658d4616a071489aa0d2d67a04b57cb20412/codex-rs/core/src) 使用 Apache-2.0 许可。使用同一版本的 ARM64 Android codex-app-server 可执行文件，构建时以 libvivycore.so 的名称打包。

模型流读取分别限制协议传输、单事件、有效内容和工具参数。诊断仅记录接收字节、留存字符计数和具体限额类别。本地响应连接断开时，若上游仍在返回且未交付结果，等待原请求结束。核对线程、用户输入、工具回执和工作区后，恢复的核心仅消费一次该结果。主动停止和明确拒绝不走这条恢复路径。

## 运行时消息

运行中有草稿时，发送菜单区分本轮补充与后续任务。文本补充通过 Codex 的 `turn/steer` 校验原生 thread 和 expectedTurnId。接收回执只代表本轮接收，未确认的请求不自动重发。结构化问题在消息内回答。

后续任务由 [TaskQueue](android/kernel/TaskQueue.kt) 随会话保存。Android 负责工作目录、附件引用、连接以及每次新任务的启动，原生进程的生命周期短于应用会话。因此只在应用端排队，出队时按现有入口开启 Codex 回合。领取与用户消息落库使用同一事务。任务取消或失败后保留队列，由用户选择继续。切换会话后，原会话的队列等切回并收到上项的成功终态再接续。

## 调度、熄屏与更新

- 通过会话提出定时任务，或在执行回合用 `schedule`。内置 Skill 以 `SkillGuide.schedule` 调用同一接口。作用域为该会话、工程与模型连接。计划模式与只读任务不写调度。侧栏「定时任务」可核对、修改提示、暂停、恢复或移除。移除不撤销已经开始的工作。
- `action` 支持 list、create、update、pause、resume、delete、signal。创建指定 prompt，可带 atMs（Unix 毫秒）、everyMinutes（至少 15）、network、charging。网络与充电是就绪条件。event 是等待具名信号的另一种触发方式，使用相同会话的 signal + event 唤醒。接收外部事件的 Skill 负责鉴别来源；没有对任意应用开放广播入口。到期只触发一次，积压周期跳过，等待执行期间的同名信号合并。编辑和移除按 id 定位。
- 私有 SQLite 保存规则与最近执行回合，JobScheduler 保存唤醒条件。JobService 持有执行期，转给现有 Tasks 与 TaskQueue。发生项的领取、任务与会话首条消息共享事务。设备忙或原模型、工程未就绪交还系统退避，不夺取用户正在查看的其他会话。系统批处理、Doze、限额和强制停止均可能延迟执行，重新打开时校正缺失的系统作业。
- 用户发起的模型交互及编译由可见时启动的 dataSync 前台服务保护，工作阶段持有有超时的局部 CPU 锁。冷恢复和安装后检查通过应用私有虚拟显示挂接同一宿主，无需启动用户窗口。恢复只消费对应会话已有安全检查点，副作用待核实、等待人工输入或主动停止时不盲目重放。
- 「驻机」只调暗当前窗口并覆盖黑色背景，单击提示、长按或返回退出，切到后台恢复亮度。不改变系统亮度、自动休眠或锁屏设置，也不保证不同屏幕的节能比例。
