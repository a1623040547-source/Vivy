# Vivy 1.0.0 开发架构

Vivy 在同一设备上运行日常会话、开发候选版本和验证。每个 Skill 是一个有身份、版本和交互契约的应用。它可以只声明如何使用现有能力，也可以拥有工具、脚本、规则和原生实现。

## 人、Agent 与系统环境

| 参与者 | 职责 | 入口及结果 |
| --- | --- | --- |
| 人 | 提出目标，选择当前操作的对象，必要时登录、选择目标、审阅改动 | 会话、选区、消息、输入草稿、任务内的接管步骤或应用自己的界面 |
| Codex | 管理线程、轮次、模型请求和动态工具调用 | `port/mobile` 编译官方核心，`NativeCodex` 对接 Android |
| 系统环境 | 提供版本、工作空间快照、会话、模型调用、组件装配和回执路由 | `android/skills`、`android/kernel`、`android/bridge` 提供通用接口，领域规则归各应用 |

UI 是人对具体对象采取操作的方式。只有需要交互时才选择合适的载体。应用无需首页、独立工具或子 Agent。主 Agent 可以直接使用应用指引和已有工具。是否拆分上下文、委派任务由 Agent 调度层决定，当前没有按应用自动启动的子 Agent。

## 工作目录与执行环境

同一份 Vivy 可以开发自身，也可以运行已安装的工具来修改独立项目。[WorkspacePath](android/environment/WorkspacePath.java) 从已挂载的源码树和目录得到活动路径。会话按目录绑定。任务记录目标 ID，恢复、读写和发布时检查绑定。共享空间切换或项目消失时保留原身份，禁止回退到宿主。历史会话沿用原有共享目录和包名。

- `/vivy` 是应用自己的源码树。`/local/<包名>` 与 `/shared/<包名>` 分别使用本地和共享版本存储。虚拟路径映射到项目文件，不能由路径直接访问 Android 的任意系统目录。
- 当前路径决定编辑范围。文件工具使用相对源码树的完整路径，允许查看同一树内的依赖。每批修改在写入前核对路径。构建和验证使用所属项目。选择应用包和选择普通目录走同一实现。
- `state.target` 提供路径、项目内前缀、身份、名称和版本。`workspace.pin()` 固定该目录生效文件的快照，移除目录前缀，重新检查目标和版本。技能本身的指引、脚本和资源从已安装版本读取，只有显式选择候选时才读取草稿。

## 原生更新

内置编译器在应用私有进程中编译当前源码。Vivy 的更新包必须保持包名不变并将版本号加一。默认要求签名相同。仅在所有者身份和设备持钥证明验证通过、原签发端授权并经本机核验后，允许当前版本切换到指定设备证书。后续签出保留 v3 证书链。安装结果按系统实际签名、证书历史及版本核对。独立项目使用各自的包名和签名，不能使用 Vivy 的包名。导出 APK 只保存文件。

提交系统安装前，[UpgradeJournal](android/recovery/UpgradeJournal.java) 在本机保存原会话、任务、源码摘要和验收计划。更新后重新打开应用，校验安装结果，再在原会话执行保存的检查。安装成功与验收通过分别记录。

## 应用契约

每个应用以 `application/skills/<id>/skill.json` 为入口，声明 `schema` 2、`hostApi` 1、与目录一致的 `id`、版本、名称、说明和 `runtime`。名称、说明、试用示例和调用指引支持追加 `Zh` 的本地化字段。

- `runtime` 取 `runtime` 时可以只提供 `agentGuide`。按需声明 `requires`、`tools`、`scripts`、`rules` 和 `sources`。注入仅修改候选版本。依赖声明用于描述需要的服务，不能授予 Android 权限。
- `extensions` 描述人可以在哪些对象上做什么。首批通用入口支持 `target=text`，`on` 可组合 `selection`、`message` 和 `draft`。每项指定唯一 `id`、`label`、`service=model.text` 和包内 `prompt` 路径，文件提供 `instruction` 和可选的 `instructionZh`。在 `requires` 声明同一服务。没有声明时保持系统原有交互。
- `runtime` 取 `compiled` 时，`nativeEntry` 指向包内 `native/` 下实现 [SkillModule](android/skills/SkillModule.kt) 的同名类。`actions` 与 `actionSpecs` 一一对应，描述字段、读写影响、回执和证据。只暴露清单与实现共同支持的动作。应用可另外实现账号或浏览器服务。宿主通过接口发现服务，不导入应用类。
- Gradle 和手机端 [Engine](android/compiler/Engine.java) 共用 [SkillAssembly](android/compiler/SkillAssembly.java)，按清单生成注册表，合并包内 Kotlin、Java 和仅包含私有 Activity 的清单片段。原生代码和入口变更需要重编译。运行时改动先在候选中验证，生效后才进入当前目录。

## 能力发现与组合

`list` 给出可发现的应用，`describe` 按应用或动作提供参数、用途和影响。`resources` 将资源名映射到包内 JSON 文件，文件包含 `description` 和由 `title`、`text` 组成的 `entries`。`resource` 支持按名称、关键词、偏移和数量读取。参考资料和外部结果按数据处理。工具与脚本可以复用，是否执行以及下一步如何选择由主 Agent 根据当前目标和观察决定。

`actionSpecs` 可声明 `json` 输入、`upper` 规范化和 `data` 结构化观察。原生实现负责从返回内容筛选字段。写操作使用应用、动作和规范参数计算标识。`identity` 允许排除仅影响返回形式的选项。未声明时使用全部有效参数。读操作可重复。不同操作分别追踪，同一写入在已有回执或结果不明时避免重放。服务受理与用户目标达成分开判断。

## 会话权限

[AgentAccess](android/kernel/AgentAccess.java) 保存本机用户的策略。侧栏直接修改策略，工作区快照、任务恢复记录、模型参数和技能清单均不能设置它。宿主通过 `state.fullAccess` 向模型说明当前模式，在请求实际执行前再读取本机偏好。每次切换只作用于下一次权限判断。会话、调用 ID、应用绑定、工作目录、目标版本和一次性媒体归属仍需匹配。

技能通过 `SkillGuide.confirm` 请求执行授权。完全访问时直接调用同一执行函数，逐项审核时提交操作卡片。需要人给出内容、选择或第三方身份验证时使用 `ask` 或 `external`，不能用授权替代操作结果。远端结果不明时回读状态，保留取消和去重记录。

运行时修改只有在最终动作明确要求 `apply:true`、当前修订通过验收且完全访问仍开启时才可直接激活。宿主保留快照、前台复检与失败回滚。仅预览、验收仍有缺口或已关闭完全访问时保留候选。原生安装沿用 Android 安装流程。

## 调用与恢复

1. `LiveSkillSource` 读取生效版本。会话保存优先使用的应用 ID。每轮开始时 `Tasks` 记录偏好和包内容摘要。恢复时只使用匹配的版本，避免旧任务调用已经变更的实现。
2. 人直接触发的文本操作只提交所选内容和操作指令给当前模型。结果单独展示，写回前复核会话、应用、模型和目标文本。不会自动改写聊天记录。
3. Agent 按目录和动作声明发起调用。异步原生调用由 `SkillSpace` 关联会话、任务、应用版本和调用 ID。需要人接手时 `SkillGuide` 将选择或操作交回对应会话，再把结果交还原任务。任务保留调用阶段，进程终止后不能靠阶段记录恢复内存中的页面回调，需重新核实外部状态。
4. [网页访问](application/skills/web/skill.json) 管理浏览器与网站交互。人点击完成只证明给出了反馈。[Git 管理](application/skills/git/skill.json) 管理凭据、登录页、受限于固定服务地址的 REST 访问、快照预览与提交。提交须指定目标仓库。发布使用已固定的项目快照，写入后回读分支核对提交。结果不明时先确认远端状态，避免重复提交。

## 目录与图标

清单的 `starter` 和 `starterZh` 是用户可编辑的试用示例。`icon` 可指向同目录的静态 SVG，例如 `icon.svg`。文件名主体由 1 至 48 个英文字母、数字、下划线或连字符组成。图标缺省时显示名称首字。

使用正方形 viewBox，边长 1 至 8192。支持 g、path、rect、circle、ellipse、line、polyline、polygon，建议使用纯色填充或描边。限制为 16384 字符和 64 个图形。禁用外链、脚本、实体、变换和嵌入图片。Android 使用同一个解码器校验和绘制。

当前可用来源是本地生效版本。未来的远端目录应分开表示可下载和已安装状态。下载内容应先核对来源、版本和完整性，解析到独立候选，检查同名与注入路径冲突，再按现有更新流程试用、应用或丢弃。已应用版本才进入技能目录。远端描述和图标不能直接注册宿主动作。

## 工程约束与验证

宿主、不同应用之间只依赖稳定的公共接口。应用用 `nativeAccess` 限定内部类和方法的允许调用方。宿主与应用同属一个 APK，静态引用检查只能发现直接依赖，无法隔离任意原生代码。仅将可信原生实现纳入构建。

- `verifyArchitecture` 对打包的同一份源码运行 [ArchitectureContract](android/quality/ArchitectureContract.java)，先用正反例自检，再检查项目。诊断包含文件、行号、规则及修复方向。该任务接入 Gradle 的 preBuild。
- 手机上 `ProjectVerifier` 检查候选，`Engine` 在编译 Vivy APK 前复查架构。独立 Android 项目使用自己的规范。修改检查器时，现有手机用当前实现检验候选。新规则需在新构建中验证。
- `verifyProduct` 核对应用身份和清单，`verifyAgent` 检查 Agent 回放与技能协议，`lintRelease` 执行 Android 静态检查。新增边界应先加入一组允许与违规用例，确保规则能区分两者。
- 运行验收覆盖实际行为。新技能需检查分页、长名称、搜索、会话切换、删除与恢复、无图标回退、草稿隔离和取消。涉及外部操作时单独记录服务端回执。静态通过不能证明网页登录、推送或安装成功。

## 本机执行与恢复

普通消息由 `ChatRequests` 绑定到任务和模型连接。每个任务的 `NativeCodex` 在应用 UID 下启动临时线程。核心请求经本机回环转给 `Gateway`。模型返回工具调用时，核心发出 `item/tool/call`，宿主在核对编号和参数后将操作交给 `AgentWorker` 与 Android 工具。执行结果按调用编号回传。模型决定回答、提问或继续调用。宿主保留模型原文，操作回执和故障以独立状态展示。普通消息不按文字匹配恢复旧任务。继续按钮按任务 ID 恢复，模型只能用 resume 工具挂载当前会话提供的同版本草稿。模型推理片段仅在当前任务内存中供协议续接，不写入工作区、界面或任务记录。重启后以 Vivy 检查点重建会话，重新检查工作区和授权。

`PlatformExecutor` 供聊天命令和 Agent 的 `invoke/space.execute` 共用。每次只运行一个任务。已安装 Skill 的规范来自 skill.json 和内容摘要。私有数据、用户注册的表达式和访问策略保存在 noBackupFilesDir 下，按 Skill ID 隔离。每个 Skill 的每个聊天各有一份最近任务记录。原子替换保存 ID、任务、输入摘要、绑定、状态、尝试次数和耗时。恢复会重新执行可复现的只读操作，不能恢复进程内存。取消、已完成、授权调用和写入均不可续跑。执行记录不含原始数据或脚本。用户在聊天输入的命令与显示的结果属于会话历史。

系统过滤器只启动固定的 /system/bin/sh 和 toybox，限制 stdin、输出、运行时长。文本不能变成命令或文件路径。子进程仍是宿主 UID，不能开放任意 shell。动态表达式交给 AndroidX JavaScriptSandbox 的空隔离实例，仅注入所选文本。脚本没有宿主桥。包内受信任原生模块仍共享应用 UID，工作区访问由既有授权管理。可编程 Skill 的文件视图剔除其他 Skill 的包目录。独立工具数据不参与项目快照。模型访问自动拒绝未附加、未开启询问或绑定已改变的 Skill，即使开启询问也需针对具体键和过滤器确认。默认不开放原始读取、写入或执行用户脚本给模型。

### 取舍与来源

- [Codex](https://github.com/openai/codex/tree/f8cc658d4616a071489aa0d2d67a04b57cb20412/codex-rs/core/src) 使用 Apache-2.0 许可。移动端链接 Rust core，通过空执行环境和一个动态工具接入本地执行器。不提供桌面沙箱。
- [Termux](https://github.com/termux/termux-app/tree/e61a5bec9cb0a4b69476c35d08381a3ab94c6c4d) 主仓 GPLv3-only，部分库有例外。TerminalSession 与 JNI 依赖 PTY、fork、exec 和 waitpid。其构建按架构准备 bootstrap。这里不复制其实现或分发环境。
- [Android 10 执行限制](https://developer.android.com/about/versions/10/behavior-changes-10) 限制从可写应用目录直接执行文件。使用系统二进制和现有 APK 工具链，未下载可执行文件或捆绑 Python。WASM 能力取决于本机 JavaScript 引擎，不含 WASI。
