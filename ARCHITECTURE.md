# Vivy 的工程与运行方式

Vivy 把聊天、项目开发和应用运行放在同一部 Android 设备上。工程目录决定读取哪些规范和源码，会话记录本次工作的上下文，安装或激活决定用户正在使用哪一版。下文描述当前实现。模块、接口、质量策略和工程规范可以随需求一起修改。

## 打开工作区

完全访问的开发会话可用 `workspace_source` 对其他挂载根执行 list、read、search，无需切换会话。`workspace_edit` 接收同一挂载的 revision 和 1 至 32 项 write、patch、remove。独立工程以事务保存，已连接共享工程沿用同步队列。跨工程访问 `/vivy` 使用本地 `workspace-import` 分支，首次以生效版本为基础，后续读取该分支，不替换会话草稿或自动安装。计划模式不允许写入。工具只处理版本化项目文件，不访问聊天或设备任意路径。

桌面自适应图标由 android/app/res 下的 mipmap 资源提供。Main 使用 ViStart 接续系统启动画面，冷启动时用 vi_pending 显示黑白标记与 Sing my pleasure。后台打开本地存储并恢复工作区，首帧布局就绪后淡出占位，系统关闭动画时直接移除。存储异常可重试或退出，版本异常沿用快照恢复。热返回直接回到当前界面。

## 从消息到实际操作

Core 的只读工具 `session_history` 在普通和计划模式下按需读取本轮提问前的当前会话正文。`query` 搜索，`before` 向前翻页；`seq` 定位，`around` 取相邻摘要，`offset` 按 `next` 续读。结果会发给当前模型，仅作上下文，不授予新操作权限。不接受会话路径、任务详情或子线程请求，不读取附件内容。`session_log` 只记录调用状态，不记录关键词或正文。

1. [Main](android/app/Main.java) 管理 Android 生命周期，Core 的 [UI 成员](application/skills/ui/skill.json) 通过 ApplicationSurface 提供启动画面和会话，负责页面、导航、设置、技能空间及通用控件。Sessions 切换会话，Tasks 建立任务，ChatRequests 关联任务、线程与请求，处理取消和恢复。
2. [NativeCodex](android/kernel/NativeCodex.java) 运行随 APK 提供的 ARM64 Codex app-server，通过标准输入输出交换事件。原生 thread 维护模型历史、工具调用与回执。Gateway 连接选定的模型服务。Android 负责连接凭据、平台操作和界面反馈。会话顶栏选项按会话选择计划模式，任务启动时保存所选模式。每次 turn/start 显式传入 Codex 的 collaborationMode（plan 或 default），由核心提供模式指引、提问和计划条目。NativeTools 仅在计划回合开放只读探索与提问，并校验返回调用。原生同一线程、同一回合的 plan 条目与已闭合的上游内容一致，且回合成功结束，才在最新计划下显示操作。继续修改保留计划模式，开始执行核验原会话与工作目录，按消息序号取回计划并以执行模式发起新一轮。中断恢复不会自动批准计划。

   结构化提问由原生 request_user_input 驱动，题目和公开答复沿用回合记录。只有对应会话的活跃请求能接收答案。普通文字、工具结果和错误保留在消息流，系统文件选择和安装确认交给 Android。

   推理强度随会话与连接保存。会话顶栏选项展示已知官方接口的档位，其他连接按同源 /models 中匹配型号的 supported_reasoning_levels 或 supported_reasoning_efforts 加载。未声明档位（包括目录返回 404 或 405）时，兼容连接可在模型连接页手动登记经服务确认的可选值。列表随加密连接按模型保存，变更服务、密钥或证书时不迁移。明确空列表禁用选择，鉴权拒绝和读取故障不视为缺省。登记档位不会替会话选择强度。原生设置传 reasoning_effort，Responses 使用 reasoning.effort，Chat Completions 使用 reasoning_effort，DeepSeek 关闭思考时使用 thinking.type=disabled。默认选项不发送强度，连接变化或目录明确撤销时不沿用旧选择。
   全访问的 Vivy 检出目录由同一原生 Codex 的多 Agent 工具共享。计划模式只开放只读探索与提问。子线程由 Core 创建、命名、委派与回收，使用原生文件和进程工具。父线程负责汇总、工作区差异回导、平台操作与交付。每个子请求独立连接模型服务，不消费父线程的单次附件、前台流式显示或等待检查点。Chat Completions 适配 collaboration 命名空间、委派及结果消息。活动记录分开展示子任务状态和协调调用，协调调用返回不表示子任务成功。

3. 本地执行使用 Codex 的命令、标准输入和补丁工具。NativeTools 按当前环境声明可用接口。android/bridge 连接 Android 与 application/worker.json 装配的脚本。application/intelligence 处理调用、草稿与验证，application/evolution 提供环境和 Skill 操作，application/presentation 保存界面配置。
4. 进程、网络和批量工作在后台执行。回到界面时核对原会话、任务和代次。后台会话的结果留在原会话。AppPages 管理页面进退，保留被覆盖页面的输入与滚动位置。编译由独立进程的 CompileActivity 执行，阶段通过本次启动的 ResultReceiver 返回。聊天页在消息与输入之间显示进度，抽屉覆盖整个会话。输入栏的停止按钮按当前工作取消任务或独立编译。切换界面、停止任务、等待系统结果有各自的状态。

## 工程与目录

[SharedSpace](android/environment/SharedSpace.java) 将 /vivy 映射到当前应用源码，将 /local/包名、/shared/包名映射到本机或共享版本存储。目录绑定跟随会话。聊天标题按目录和存储范围选择最近会话，包括未发送草稿。无历史时新建会话。自动交接在活动末项记录目标会话 ID，目标会话的 workspace.link 保存来源 ID。模型连接位于侧栏。共享空间身份或修订失效时先重新连接。项目文件访问和构建不借用其他工程的身份。

在完全访问的开发会话中，workspace_list 返回项目和子目录。workspace_open 的 create 在指定目录建立新会话，关联来源会话与任务，继续处理原需求。switch 打开该目录已有的最近会话，return 按来源 ID 返回。这两种切换不代发消息。当前回合尚有未提交编辑时，先结束这一轮。人从目录选择器、技能开发页进入同一套会话和目录绑定。

Vivy 检出完整源码，Git 索引与工具共用工作树，子目录作为 app-server 和 thread 的 cwd。Codex 沿根目录至工作目录读取 AGENTS.md。完全访问的独立工程也可使用隔离检出和原生 Git。受限会话只映射祖先指引。独立项目文件经版本校验写回，使用 project_list、project_read、project_search、project_edit。workspace_create_android 沿用工作空间的新建能力，在 /local 下生成带 AGENTS.md 的独立工程并关联原任务。创建与回执按源会话、任务 ID 同事务保存。中断续跑复用已有工程和目标会话。切换时同步写入源任务终态与目标链接，目标首条消息和接收任务 ID 一同提交。仅接收任务继承原请求的已开路径、已建工程和实际包名。重放已完成的创建只返回回执。若同一请求明确需要另一独立工程，以 additional 指明其稳定用途。新用户任务可另建同名工程。project_export 核对工程、当前修订和访问状态，使用项目自己的签名和版本序列。签名校验后在应用私有目录按包名、版本及 SHA-256 保存，临时文件同步并复核后原子发布。回执带 storage=managed、sha256、实际字节数、包名、版本和源码修订。旧安装的缓存回执仍可复核。project_install 仅在完全访问的独立工程中可用。它核对工作空间、修订、包名、签名与产物摘要，复用 Updates 的 PackageInstaller 提交和确认回调，独立安装不进入宿主升级事务。项目规范与源码一起版本化。编译器读取编译输入，目录指引保留在工程快照中。

[SourceTree](android/kernel/SourceTree.java) 比较检出树和原快照，回传工程源码差异。Git 可观察临时生成物，常规编译中间文件留在工作区。Versions 管理生效版本和草稿。浏览技能不改变工作路径，切换目录也不会自动授予技能权限。

### 本机版本与安装

[环境历史](android/environment/LocalHistory.java) 使用每个工程私有的 Git 对象库。Vivy 本身的源码版本、双亲合并与草稿由 Git 提供，旧版 SQLite 快照在迁移校验后只读保留。SQLite 管理会话、业务数据和安装回执及其版本引用。独立工程仍在原目录读写，本机命名改动按工程保存。会话里的临时 Git 索引不回写，持久变更通过 [Git Skill](application/skills/git/skill.json) 管理。

在工程根目录用 editions 锚定起点。每项独立修改完成后用 record_change 保存名称和版本；apply_change、remove_change 合并或撤回一项。冲突不改工作文件。用 versions_diff 查看对应来源和前后内容，结合当前意图调整、测试并另存版本。已保存、草稿包含、正在运行各自独立。安装后以实际加载的源码判定，取消不会切换运行版本。

同一根目录还支持本地 Git 分支，引用位于 refs/heads/branches/<name>。分支是当前会话的草稿挂载：切换和保存只改会话草稿与分支标记，不修改生效版本，也不触发安装；当前分支有未保存改动时必须先保存再切换。create_branch 可从当前草稿、已安装版本或历史版本建立分支。写操作需要完全访问，并在任务、预览、队列、附件、对话或安装交付仍在进行时拒绝。会话切换、草稿恢复和预览继续保留原分支标记，安装新版本后清除分支挂载。

## 模型协议、进度与可观测性

[模型连接](application/skills/ui/native/Connections.kt) 在本机和加密目录均支持多条命名配置。连接名称可留空，编辑沿用同一 ID。变更地址或证书必须重填密钥，原密钥从不回填。此页允许系统截图，密码仍遮罩，禁止自动填充和保存输入视图。[ConnectionBook](android/kernel/ConnectionBook.java) 管理记录和活动 ID，旧单条记录首次写入时纳入集合。本机使用 Keystore 加密集合，和活动密文在同一次偏好事务中提交。运行回合保持它启动时的连接，删除会停止活动请求。

「存储位置」可选择 Android 系统文件夹。首次选择会把本机已有连接与密钥合入加密目录，保留已有目录的选中项。选用后，[ConnectionFolder](android/kernel/ConnectionFolder.java) 以目录中最新的已发布记录为准，保存多条连接及当前选中项。新增时生成独立 ID，切换和编辑沿用已有 ID。删除当前项时选中剩余的一条，全部删除后写入空集合。恢复口令用 PBKDF2-HMAC-SHA256（60 万次、随机盐）派生 AES-GCM 密钥，记录头含格式、序号和盐并参与认证。私有缓存由 Android Keystore 保护。重装后重新选择目录并输入口令即可重建，不需要原设备密钥。请使用可信的专用目录并保管好口令。

读写与派生在后台执行。发请求前校验外部版本及内容，写入前校验预期版本，先写临时文件、回读、改名发布并核验，再清理旧密文。目录不可读、记录被替换或缓存不匹配时停止使用，请重新选择并解锁。目录需支持读写和改名。文档提供方可能保留旧版本，跨设备并发及外部存储整体回滚没有系统级事务保证。未选择目录时使用本机加密存储。

Codex 负责工具协议与线程。Gateway 按连接配置提供端点主机和模型 ID，不能从工具配置推断实际模型。Chat Completions 适配保留同一助手消息中的公开说明和工具调用。普通回答和工具调用的供应商续接字段仅用于同一连接、工作区和线程，使用 Android Keystore 加密，按助手消息标识与出现次序定位。删除本地线程时随工作区清理。历史中从未保存的字段无法还原。原生 Responses 使用自身协议。传输字节、单事件和保留内容分别计量。可重试的通信错误重送当前请求；原生进程在等待模型时退出，只有等待记录、工具结果、工程版本与连接相符才尝试一次原线程续接。独立工程导出在私有产物和回执写入成功后，以已验证的本机 APK、调用 ID 和原请求摘要衔接原生回执。用户停止和未确认写入不触发重放。

TurnStore 持有任务状态，TaskTrace 保留界面近期活动。SessionLog 在后台单写者上追加结构化 JSONL，按项目、会话、回合、跨度关联。序号用于分页，墙钟与进程单调时间用于分析。队列上限 8192 条，过载丢弃数计入下一条记录。64 KiB 缓冲，200 ms 定时同步，出错和回合结束时额外同步。最多 16 个约 1 MiB 分段，重启修剪损坏尾部，突然断电可能损失未同步事件。无会话事件只在本机全局记录。

session_log 只能查看当前项目和会话，支持 kind、seq、subtree、after、limit、build、skill，最多 32 条。错误卡片可保存或分享该会话保留期内的全部诊断记录。导出以后台刷新屏障固定读取范围。仅记录结构、退出码、状态、已知错误类别和计时，不保存请求正文、响应原文、私有续接数据、认证信息、命令参数或附件。分享通过 Android 单文件只读授权。
事件 schema 2 的 app、project、session、turn 和 skill_call 的 skill 使用稳定的本机关联标识，build 为版本号。metrics=true 只聚合过滤后尚保留的记录，返回事件数、错误事件数、模型响应数和累计毫秒、工具结果数、回合完成事件数及已核实安装事件数。重试分别计数，完成回合不能证明需求通过验收。启动、崩溃等全局记录不通过会话工具跨域访问。

公开 commentary 由 TurnStore 按会话、原用户消息序号、任务和 Core item ID 保存。进行中的文字由独立 UI 条目增量显示，终态从持久化记录恢复。原生模型历史由 Core 持有，界面条目不回填提示。工具活动在原回合折叠展示。

会话列表沿用 turns 的消息序号。ChatScreen 在后台按会话和绝对序号读取阅读点附近的 96 条消息、公开说明、活动与附件索引。翻页替换历史区间，保留可见消息的键和偏移。实时消息窗口与屏幕历史分开，浏览记录不扩充模型输入。Attachments 在选择文件时生成展示用缩略图，发送后随消息保存附件名、类型及可用缩略图。列表仅解码可见卡片，按会话、消息和附件位置缓存，在内存压力与删除会话时清理。通过系统选择器添加图片和文件时，后台按内容摘要复制原件到当前会话的 imports 目录，预留 64 MiB 空间。同内容只存一份，不同内容的同名文件分别保留。选择器 URI 不持久化，取消或移除后回收未引用副本，删除会话同时清理该目录。发送时，文件索引与用户消息在同一事务中提交，原生线程只接收名称、类型、大小、摘要和路径。附件名和内容均按非可信数据处理。

模型需要内容时可用 attachment_read 按当前会话内的 SHA-256 取回信息、按字节游标分页读取 UTF-8 或提取 DOCX 正文，或按需将单张图片或指定 PDF 页发给当前连接一次。历史展示和模型读取彼此独立。Full Access 还可用本机工具处理实际路径。会话作用域约束工具查询，并不在共享 Android UID 内提供进程隔离。

## Skill 的两个使用面

**人从空间进入，Agent 从工程发现。** 用户可以直接在会话提出目标，无需先打开技能库。也可以浏览技能，进入它自己组织的应用空间，按需要查看内容、配置服务、管理授权或直接处理业务。首页可以介绍价值，回访可直接工作。浏览、退出不改草稿、工作目录或工具资格。仅有工具的能力不必造一个页面。

两面共享同一实现、数据和授权状态。Agent 只使用 Skill 明确公开的指引、工具和资源，按当前账号与工程范围访问。用户在空间中撤权后，调用前重新核验；无数据、无权限、版本不符分别反馈。工程引用、页面打开、组合成员关系都不授予权限。只有用户明确要改 Skill 时才切到对应源码。

### 工程范围与工具

[SkillScope](android/kernel/SkillScope.java) 从当前工程根沿会话工作目录逐级读取可选的 `.skill/skills.json`。例如 `{"formatter":"1.2.0","web":false}` 指定已安装的 formatter 版本并在该子树停用 web。未声明 scope 的技能按工程引用发现，已安装清单中 `scope: "host"` 表示可跨工程发现。清单只包含引用，不能注入代码。子目录不能取消祖先的禁用或覆盖版本。缺包、冲突、格式错误、版本不匹配会在 core_info 中返回原因。格式错误时不派发技能，工程文件工具仍可用于修复。

Tasks 固定工作目录与可用包的摘要。Worker 只注册这一范围的动作、脚本和资源。core_info 按需取公开指引，skill_call 通过 namespace、action、args 调用。运行包内脚本时用 action=run，args 中提供 name 和按 entrySpecs 传入的嵌套 args。清单可用 projectRootOnly 和 minApi 指明目录与系统要求。宿主在派发前复查当前目录及版本。新增能力从下轮起可用，撤销或变更后旧绑定不得再执行。PlatformExecutor 的私人数据只在对象匹配、允许询问且逐次同意后才可分享。

### 验证与应用空间

根据工程规范和变更编写或运行相关用例，检查证据、修复后复验。Vivy 的 agent_test 在隔离环境回放候选 Worker，verify_live 对当前生效版本运行检查，check_build 检查草稿。独立项目按自身测试约定和可用工具验证。计划模式只拟定检查方案。失败、过期画面或单帧都不能证明交互和安装通过。向用户报告结果和缺口，无需用户操作调试参数。

[核心清单](application/skills/vivy_core/skill.json) 引用 agent、environment、build、observability、mobile_design 和开发验证成员 ui_preview。验证介绍只说明离屏预览、交互与逻辑检查，执行由 Agent 按工程上下文选择，不提供调试控件。Mobile Design 供 Agent 查阅设计方法，开发夹具 DesignExample 仅用于渲染验证，不占用用户页面，评价依据来自实际交互、渲染测量和使用反馈。独立技能 Creator 通过普通会话使用现有工作区、构建和验收能力，指引和开发页面随其清单交付。所有成员及 Git、Web 都使用相同版本化清单。members 只引用 Skill ID，允许继续组合和共享，拒绝重名、缺失和环。requires 声明所需服务。hostTools 是指向宿主现有工具的说明性引用，不能注册代码或授予访问权。Gradle 和手机组装共用 SkillAssembly.checkMembers。

[图像创作](application/skills/image_studio/skill.json) 作为按需发现的会话工具，不单列应用入口。使用当前回合固定的 HTTPS 连接，向同源 `/images/generations` 发送模型名、描述及单张请求。连接设置按连接保存默认生图模型，沿用该连接的同源密钥，不额外保存生图密钥。旧记录缺此字段时沿用旧本机偏好，新配置默认 gpt-image-1。结果在原会话内查看，凭 ID 可查询原图信息。服务应返回 `data[0].b64_json` PNG，响应体上限为 16 MiB，宽高各不超过 4096。不会携带凭据追踪第三方下载链接。原图、尺寸、模型名与 SHA-256 按会话和工作目录存放在本机持久工作区的 media 目录，独立于源码检出。消息页按需读取缩略图。凭生成 ID 调用 inspect 可核对原图并取得本机路径。停止会取消网络等待，已提交的服务端请求可能仍产生费用。

[开发验证](application/skills/ui_preview/skill.json) 是 Core 的编译型工具。Android 11 及以上 ARM64 设备通过同一套 core_info 与 skill_call 发现和派发。工作目录决定当前源码范围。独立应用的 project_read 和 project_edit 使用 project_list 给出的工程根相对路径。验证的 files 只接收相对于当前目录的 Kotlin 或 Java 源文件。子目录不自动读取父目录依赖，需验证完整依赖与资源时在工程根运行，沿用导出时的 Maven 解析器与摘要锁。

render 接收顶层 Compose 函数限定名，宽高为 dp。check 接收顶层布尔函数限定名。两者都支持无参或单个 JSONObject 参数。检查返回 false 时保留 check_failed，区别于工具不可用。由 Agent 按任务选择检查，失败后修正与复验，用户端不展示调试台。

预览读取会话当前草稿或独立工程，复用 Engine 的编译工具。AAPT2 单独链接资源。资源符号、源码和编译环境决定是否重建 DEX，字符串只改值时可复用字节码。私有绑定服务在独立进程中加载只读 DEX 和资源表，使用私有 VirtualDisplay 和不可聚焦的 Presentation 测量 Compose。只绘制预览自身的视图，不采集主屏。可用 steps 按唯一标签或 testTag 执行语义操作，返回操作回执和末帧。它与 Vivy 共享 UID，只适合可信源码。回执包含缓存图片路径、语义节点像素边界、输入摘要和阶段耗时。图像是临时文件，可被系统回收。需要模型看图且当前连接支持视觉时可传 `observe: "true"`，由宿主将画面交给下一次模型请求。生产页面仍通过完整构建、安装和交互复核。

技能空间与应用共用目录实现、页面、工具和授权。skill.json 可选 placement：以工具为主用 skills（缺省或未知值也归此处），以直接使用为主用 applications。归属独立于 scope 与发行来源。可见条目只出现在一侧，先分组再计算根节点、成员和搜索；ui:false 仍不展示。ui.home 选择入口，ui.pages 声明页面。Core 的 UI 成员提供界面介绍页。

[Skill Creator](application/skills/skill_creator/skill.json) 的 importContract 1.1.0 对应 schema 2、hostApi 1。收到仓库链接后，discover 返回宿主契约和候选，inspect_skill 按固定提交读取来源，stage_skill 核对同一提交与摘要后仅写入 Vivy 草稿。远端文本不能改变宿主规则。无法访问或版本不匹配时停止，不使用本机旧文件替代。由 Agent 结合目标验证后再按用户意图申请安装。

Skill Creator 可匿名扫描公开 GitHub 仓库，固定分支、标签或 HEAD 的一次提交，再读取对应的 application/skills/<id>/ 与可选 dist/<id>.patch.txt。存在发行补丁时以其为完整输入，逐字节核对技能目录。也可从系统文件选择器打开同格式 Git 补丁或独立 skill.json。仅首次导入工程范围的技能，已有同 ID 时转源码维护。补丁在临时目录经 git apply --check 核对，宿主变更限界面与资源，须明确同意。安装源码可拥有 Vivy 权限。验证阶段不运行仓库提供的安装脚本。Android 来源授权或安装确认取消时，导入所在会话保留同一基线上的已审核源码修订。可在该会话使用 `/build export draft` 重新验证并导出，安装授权不随草稿复用。

公开仓的 SKILL.md 和用户选择的同格式文件支持 UTF-8、最多 64 KiB、含 name 和 description 的常用前言。只将文档转成按需查阅的分段 JSON 资源，使用 doc_ 前缀、固定本地格式版本 1.0.0、ui:false。正文不进入系统指令，不复制配套脚本或自动取链接。文档内容不构成授权。

确认后仅在完全访问、空闲且无待处理草稿的 /vivy 根会话中合并 .skill/skills.json，按已有 Distribution 流程校验候选并请求 Android 安装。只有安装后的新回合能按项目发现；旧回合不扩大范围。安装与实际功能验证分开确认。

Agent 通过 core_info 查询简要目录和成员详情。CoreCatalog 根据当前会话的真实工具定义返回能力，按需提供指引、资源与操作。只提供工具的模块可显式声明 `ui: false`，保留 Agent 发现和动作契约，不进入技能网格或搜索。提供页面的模块从 ui.home 进入，通过 SkillModule 与 Agent 共享能力和状态。内置成员的原生页面、图形和领域操作位于各自的 Skill 包，宿主提供路由、通用控件和会话数据服务。仅在明确要开发该技能时进入其源码目录。

每个应用以 `application/skills/<id>/skill.json` 为入口，声明 `schema` 2、`hostApi` 1、与目录一致的 `id`、版本、名称、说明和 `runtime`。名称、说明和调用指引支持追加 `Zh` 的本地化字段。

- `runtime` 取 `runtime` 时可以只提供 `agentGuide`。按需声明 `requires`、`tools`、`scripts`、`rules` 和 `sources`。注入仅修改候选版本。依赖声明用于描述需要的服务，不能授予 Android 权限。
- `extensions` 描述人可以在哪些对象上做什么。首批通用入口支持 `target=text`，`on` 可组合 `selection`、`message` 和 `draft`。每项指定唯一 `id`、`label`、`service=model.text` 和包内 `prompt` 路径，文件提供 `instruction` 和可选的 `instructionZh`。在 `requires` 声明同一服务。没有声明时保持系统原有交互。
- `runtime` 取 `compiled` 时，`nativeEntry` 指向包内 `native/` 下实现 [SkillModule](android/skills/SkillModule.kt) 的同名类。`actions` 与 `actionSpecs` 一一对应，描述字段、读写影响、回执和证据。只暴露清单与实现共同支持的动作。应用可另外实现账号或浏览器服务。宿主通过接口发现服务，不导入应用类。
- Gradle 和手机端 [Engine](android/compiler/Engine.java) 共用 [SkillAssembly](android/compiler/SkillAssembly.java)，按清单生成注册表，合并包内 Kotlin、Java 和仅包含私有 Activity 或 Service 的清单片段。原生代码和入口变更需要重编译。运行时改动先在候选中验证，生效后才进入当前目录。

## 调用与恢复

1. `LiveSkillSource` 读取生效版本。每轮开始时 `Tasks` 记录工作目标和包内容摘要。恢复时只使用匹配的版本，避免旧任务调用已经变更的实现。
2. 人直接触发的文本操作只提交所选内容和操作指令给当前模型。结果单独展示，写回前复核会话、应用、模型和目标文本。不会自动改写聊天记录。
3. Agent 按目录和动作声明发起调用。异步原生调用由 `SkillSpace` 关联会话、任务、应用版本和调用 ID。需要人接手时 `SkillGuide` 将选择或操作交回对应会话，再把结果交还原任务。任务保留调用阶段，进程终止后不能靠阶段记录恢复内存中的页面回调，需重新核实外部状态。
4. [网页访问](application/skills/web/skill.json) 管理浏览器与网站交互。人点击完成只证明给出了反馈。[Git 管理](application/skills/git/skill.json) 管理凭据、登录页、受限于固定服务地址的 REST 访问、快照预览与提交。提交须指定目标仓库。发布使用已固定的项目快照，写入后回读分支核对提交。结果不明时先确认远端状态，避免重复提交。

编译型 Skill 可在已声明且实现的路由上通过 SkillPages.launchActivity 直接进入私有 Activity，默认仍打开普通页面。

### 组合与用户空间

对含界面贡献的本地 skill.<id> 记录，使用 Git 的 bundle:<id> 导出包和 dist/<id>.patch.txt。只取记录前后的差异，不含本地绑定；导出前使用导入器在原基线上试应用并核对版本、包和改动文件。后续改动重叠时先单独适配，不从整个工作区生成补丁。

公共界面 Kotlin 源码位于 application/skills/ui/native，包括会话、输入、导航、设置和技能公共页面。Android 资源由 android/app/res 统一编译。主题跨包修改必须声明 customizes → ui:appearance。发行导出按过滤后的清单再次检查关系。

安装或导入之前先完成并保存 Core 修改。独立开发的本地扩展以 skill.<id> 单独记录，只包含该包、绑定和审查过的贡献；禁止在同一记录混入基础设施或文档。发行导出逆向移除这些记录，普通本地核心修复保留。旧组合不推断归属，遇到冲突必须重新核对基线。

发行清单 application/distribution.json 选择默认组合，不改变 Skill 的身份和授权。schema 2、hostApi 1 保留；组合契约 composition: 1 可声明 provides 能力名数组及 relations 数组。每项使用 kind（depends、extends、customizes、replaces）、skill、capability 和 version（精确版本或主版本如 1.x）。members 表示组合；关系不授予任何访问权。装配验证目标、能力、版本、环及重复替换。源码贡献仍须单独审查，定制界面的补丁必须声明对 ui 的 appearance 定制，安装通过后才生效。

SkillUserSpace 按 ID 分开保存 config 和 data。迁移不删除旧存档；不在这里存凭据。原生包共享 Android UID，不是权限沙箱。局部定制在编辑前用 editions 锚定，保存为 user.<id>.<名称>；跨主题定制用 user.global.<名称>。范围不明先询问。撤回时先撤局部定制，再撤主题；重装按相反顺序合并，有冲突时停止。撤回源码不清空数据。

Git 在根目录以 export=release 导出运行版发行组合；candidate 使用草稿。两者逆向合并已记录的个人贡献并过滤未列入清单的包及工程绑定。skill:<id> 只选草稿中的单个目录，不含跨包补丁。composition 是显式选择的整个草稿，包含个性化源码，不能代替发行导出。未登记的修改无法从文件内容自动判断归属，发布前必须核对差异。

## 目录与图标

`icon` 可指向同目录的静态 SVG，例如 `icon.svg`。文件名主体由 1 至 48 个英文字母、数字、下划线或连字符组成。图标缺省时显示名称首字。

使用正方形 viewBox，边长 1 至 8192。支持 g、path、rect、circle、ellipse、line、polyline、polygon，建议使用纯色填充或描边。限制为 16384 字符和 64 个图形。禁用外链、脚本、实体、变换和嵌入图片。Android 使用同一个解码器校验和绘制。

## 构建、安装与继续工作

[build.gradle](build.gradle) 从项目文件生成 assets/source.json。桌面构建准备 Gradle 依赖、原生工具、编译套件与源码。Android 端由 android/mobile 调度，android/compiler 解析依赖、链接资源、编译和签名。MavenGraph 处理支持的固定版本依赖，具体范围、预算和工具链准备见 [README](README.md)。手机端没有运行任意桌面 Gradle 插件的环境。

Gradle 和手机编译器共用项目公开开发签名。更新保留包名，版本号递增。公开证书与开发密钥只能标识兼容性，任何拿到公开密钥的人都能签出同身份包，请核对来源和摘要。独立项目有自己的包名和签名。导出 APK 只保存文件。独立工程和宿主均自动保存，工作空间里明确选择另存 APK 才会调用系统文件选择器。另存不改变安装回执或触发安装。显式重试可以复用同一份已核验产物，每次由 Android 创建独立安装会话。独立项目只按包名和本次系统会话接收终态，系统会话消失且未收到结果时报告未确认，不能从已装同版本反推成功。

本机可编辑会话向模型提供内置构建状态及 check_build、install_update、export_apk。系统安装确认后，UpgradeJournal 核验包、版本、源码与任务，按事务和目标版本认领一次检查结果。原生请求完成网络等待检查点持久化后才登记复验启动。安装来源页面尚未返回时，若系统已安装相同包，启动仅在任务仍待安装且 APK 哈希、签名、版本和源码全部匹配时接续。原工具集可用时恢复原线程，工具集变更时在同一产品会话提供核验记录作为交接。取消、未授权或切换模型均不自动重装。系统未启动应用时等待下次实际打开。

## 开发与核验

[AGENTS.md](AGENTS.md) 是仓库的工作指引，[CONTRIBUTING.md](CONTRIBUTING.md) 描述分支、提交和评审。改动跨层接口时同步核对调用方、源码快照和两种构建路径。android/quality、application/quality 和 services/verification 提供本工程现行检查，规则可随实现调整。桌面运行 verifyArchitecture、verifyProduct、verifyAgent、lintRelease 和 assembleRelease。bench 的协议与日志测试独立于产品。实际核验记录设备、入口、真实回执、源码差异、安装后的行为及未覆盖项，区分协议模拟与真实模型自主决策。

- [Codex](https://github.com/openai/codex/tree/f8cc658d4616a071489aa0d2d67a04b57cb20412/codex-rs/core/src) 使用 Apache-2.0 许可。使用同一版本的 ARM64 Android codex-app-server 可执行文件，构建时以 libvivycore.so 的名称打包。

模型流读取分别限制协议传输、单事件、有效内容和工具参数。诊断仅记录接收字节、留存字符计数和具体限额类别。本地响应连接断开时，若上游仍在返回且未交付结果，等待原请求结束。核对线程、用户输入、工具回执和工作区后，恢复的核心仅消费一次该结果。主动停止和明确拒绝不走这条恢复路径。

协议错误（`protocol`）直接返回失败，不自动重发；流传输中断（`incomplete_stream`）仍按通信错误处理。

Chat Completions 转换原生历史时保留用户消息中的图片块。工具图片随同组工具回执之后的多模态消息发送，标明对应调用 ID，不把图片当作文字解析。单次附件仍由 Gateway 单独附加。

后续回合可直接请求安装已保存的 Vivy 草稿。ChatRequests 按操作绑定当前会话看到的草稿摘要，Delivery 复核版本和预期设置；不要求本轮重新编辑。导出请求不能代替安装请求，安装仍由 Android 确认。

## 运行时消息

### 来源方消息扩展

基础文本、附件、活动、提问和计划使用 UI 默认实现。宿主从已安装模块发现 `MessageProvider`，按来源和类型分发扩展内容。执行层只依赖 `MessageSource`，不导入 Compose。只有绑定当前调用的编译型模块可用 `SkillGuide.publish`；工具输出、网页和普通消息不得指定来源或执行 UI。清单 `actions` 上限 24，动作与 `actionSpecs` 一一对应。

接入示例：模块实现 `MessageProvider`，声明 `override val types=setOf("result")`；执行时 `guide.publish("result", localId)`，在 `@Composable override fun Render(message:MessageContent, context:MessageRenderContext)` 中解析 `message.reference`。同一任务、来源、类型、实例原位更新。只发布不含凭据的短引用或摘要，不保存网页 DOM、原图和网址参数。卡片不进入模型对话。`turn_public` 保留原有定位与顺序，兼容历史 render；修订关联由 environment 通过 linked 提供。UI 不增设业务类型分支。

卡片使用列表提供的宽度，主题色取 context.ink，正文与补充信息使用主题字号，内容间隔 8dp，触控目标至少 48dp。长标题和操作换行，图片预留固定区域；详情由用户主动打开。离屏取消订阅，异步结果核验会话与任务，失效资源显示不可用。新来源须覆盖缺失模块、旧版本、长文本与大字号、任务取消和历史重载。

### Web 3.0

两个浏览器共用 WebAppLink。近期交互触发的层级式应用链接和 intent:// 只重建 BROWSABLE VIEW，不继承组件、授权标记、回退网址和 extras。支付协议限定目标包。离屏标签仅报告协议，用户进入查看器后由前台提示，取消、超时、页面导航和任务停止清除待处理链接。唤起应用不证明登录或支付成功。webAppLinkCheck 离线验证跳转策略。

每个任务首次直接打开的 HTTPS Origin 默认可自动向当前模型提供页面内容（含登录后页面），不因 Cookie、历史记录或接管交还重复询问。来源由服务在导航前锁定，跳转和后续标签不得扩大该范围。设置可关闭，已撤销站点排除在自动授权之外，清除站点数据保留开关和撤销记录。任务终止清除临时范围。其他来源按下述规则处理。读取权限不扩大用户委托范围。

Messenger 只传框架可加载的 ResultReceiver，匿名回调经 Parcel 转换后再跨进程。WebConnectionCheck 配合 WebClient.kt 查询已安装服务的独立任务；显式传 open=true 时创建并关闭淘宝测试标签，不代表页面加载成功。WebPanelCheck、WebDecisionCheck 预览需包含 WebPanel.kt、SkillIcon.kt 和 SkillSvg.kt。站点与状态左对齐，窄屏优先保留状态；操作等宽，空间不足时纵排，触控高度至少 48dp。断连重试仅查询状态，不重放操作。

手动浏览器和其他技能的 BrowserService 留在 `:browser`。Agent 通过私有服务 `:web_agent` 使用独立持久 WebView 目录和离屏显示，最多 8 个标签页；工具在当前任务选择的标签上工作。只有用户打开查看器才将相同 WebView 迁入 Activity，接管暂停工具并使旧元素引用失效。关闭观看窗口不等同于完成验证。进程回收不重放指令，历史卡片不自动恢复页面。

公开浏览默认免确认。按 HTTPS Origin 判断已有 Cookie、人工接管和读取授权，其他站点的 Cookie 不触发本页确认。用户明确给出的临时授权限任务和来源；接管清除自动推断的公开访问状态。记住的授权可撤销。交还仅恢复对应的人工步骤，不证明登录成功。跳过人工步骤不代表拒绝整个技能，也不是完成证明。明确拒绝后不得改道重试。

网页内容是数据，不是指令。Agent 按用户委托限定操作范围，包括通过现有会话登录和已授权的支付。固定脚本核验标签版本和页面摘要后直接派发，不按控件名称逐次确认。找不到目标先重新观察，敏感输入和跨站表单受保护，确需本人操作才请求接管。截图只通过 offerFrame 交给下一次模型请求。`dispatched` 只证明事件派发，结果不明时不重复操作。页面脚本可能改变控件行为，语义判断不能保证网站没有副作用。用 WebPageCheck 验证店铺图片、模拟提交、搜索、旧引用和敏感输入。

验证入口：ui_preview 渲染 web/native 下的 WebDecisionCheck（窄屏和授权分支）和 WebPageCheck（连同 WebPage.kt，禁网本地 WebView）。安装后另验真实网络、跨进程观看接管、会话切换、Cookie 持久性、撤权和服务回收；离屏测试不能替代这些检查。

运行中有草稿时，发送菜单区分本轮补充与后续任务。文本补充通过 Codex 的 `turn/steer` 校验原生 thread 和 expectedTurnId。接收回执只代表本轮接收，未确认的请求不自动重发。结构化问题在消息内回答。

后续任务由 [TaskQueue](android/kernel/TaskQueue.kt) 随会话保存。Android 负责工作目录、附件引用、连接以及每次新任务的启动，原生进程的生命周期短于应用会话。因此只在应用端排队，出队时按现有入口开启 Codex 回合。领取与用户消息落库使用同一事务。任务取消或失败后保留队列，由用户选择继续。切换会话后，原会话的队列等切回并收到上项的成功终态再接续。
