# Vivy for Android

**1.0.0 开发中，尚无正式版本。** 包中的 1.0.0 表示开发目标。请用 Build 编号、应用包名和提交信息区分测试结果。跨设备恢复、连续多代自编译、真实账号授权和远端发布仍需扩大验证范围。

Vivy 在同一台手机上提供对话、开发、预览与更新。用户提出目标后，Agent 在当前工作空间查找依据、修改草稿、运行验证。可以在预览中试用运行时改动。变更涉及原生实现时，手机端编译器可以生成 Android 安装包，由系统决定安装流程。

## 对话与开发

直接发送问题或开发任务。Codex 核心使用当前连接，Vivy 提供受权限约束的 Android 工具。工具结果回到同一个模型会话。普通答复不代表已修改或已安装。中断后可从原消息继续，工作区已变化时先重新读取源码。安装包内含 ARM64 核心，手机自编译会保留核心与许可说明。

## 项目结构

| 目录 | 职责 |
| --- | --- |
| `android/app`、`android/features` | 原生 Compose 交互、会话和附件 |
| `application/intelligence`、`application/presentation` | 工具执行、检查点和运行时界面 |
| `android/kernel`、`android/bridge`、`android/environment` | 模型请求、工具调用、工作空间及版本状态 |
| `application/skills`、`android/skills` | 应用实现与资源、通用宿主接口与交互入口 |
| `android/quality`、`services/verification` | 项目约束和 Agent 行为回放 |
| `android/compiler`、`services/mobile-builder` | 设备编译、工具链装配 |

## 会话权限

本开发版默认开启「工作空间 → Agent 权限」中的「完全访问」（Full Access）。该设置适用于本机这份应用的所有会话，跨重启保存。开启时，Agent 可以按任务需要访问公开网页、调用或切换已连接的模型、向当前模型发送应用内截图、修改偏好与记忆，以及使用已连接账号创建仓库、写入远端和发布当前目录。上述操作可能消耗 API 额度或改变外部数据。要求只看预览时，修改留在沙盒中。

关闭后，后续需要审核的操作恢复逐项确认。切换开关不会代替用户回答已经出现的卡片，也不会撤销已发出的请求。首次登录、第三方验证、选择文件及 Android 要求的安装确认仍需本人操作。

## 任务进度与诊断

公开工作说明按出现顺序显示。点执行状态可查看工具活动。Agent 通过 session_log 分页查询当前项目与会话的诊断，错误卡片可保存或分享保留期内的记录。日志不包含认证信息、模型私有续接字段和文件正文。

默认不限制整轮任务的时长。取得新证据或保存修改后，Agent 可继续执行。重复失败、连续无进展、需要用户决定或系统授权时会停下。单次网络超时、用户主动停止和已设置的固定步数限制仍然生效。配置项 `agent.stepLimit` 取 0 时按进展调整，取 6 至 60 时限制每轮决策次数。

## 模型连接和工作空间

从侧栏进入「模型连接」或「工作空间」，页面顶部可逐级返回。键盘弹出后可以滚动表单。系统返回键先收起键盘，再返回上一页。连接页禁止系统截屏，退出未保存的表单会丢弃输入的凭据。

## 工作目录

侧栏打开「工作空间」，选中源码树内的任意目录，点「在此目录新建会话」。顶部显示当前项目或目录名。新对话继承当前目录，切换历史会话会恢复原目录。可以在会话列表按路径查找，从更多菜单置顶常用会话。同名对话显示更新时间和目录。工作中的操作提示与公开说明分开展示，结束后点状态查看步骤。

| 虚拟路径 | 开发内容 | 保存与交付 |
| --- | --- | --- |
| `/vivy` | 当前 Vivy 的生效源码 | 先编辑候选，预览或编译后应用 |
| `/vivy/application/skills/git` | Git 应用包 | 只修改该目录，集成验证仍在 Vivy 中进行 |
| `/local/<包名>` | 本机独立 Android 项目 | 保存在本应用数据中，可构建 APK 或导出 ZIP |
| `/shared/<包名>` | 共享目录中的 Android 项目 | 固定共享空间身份，按版本同步 |

完全访问下可以直接描述想要的独立 Android 应用，由 Agent 选择包名、创建工程、在新会话继续原需求并导出 APK。保存后可以在工程会话中请求安装，Android 可能先要求允许此来源，再显示安装确认。仅复用同工程、同修订的最近一次已验证导出。APK 自动保存在应用私有目录。需要外部副本时，在工作空间打开项目菜单，选择“另存 APK”。若旧版未保留产物，需要重新导出。

也可让 Agent 查找工作目录，在指定目录新建会话继续当前需求，或切换到已有会话。目录内的 AGENTS.md 随工程维护。子目录采用相同规则。工具可以读取同一源码树内的依赖，提交文件修改时检查整批路径。需要跨目录修改时在共同的父目录开始会话。工具接入和目录选择独立，调用 Git 不会把当前目录切换到 Git 的源码。

## 技能空间

在会话里直接说出目标。Agent 按[当前工程](ARCHITECTURE.md#工程范围与工具)发现技能。侧栏「技能空间」用于浏览、配置账号和直接处理业务。浏览不会改变会话草稿、工作目录或权限。要修改某个技能时，可从其详情进入源码目录。

[应用架构与技能扩展](ARCHITECTURE.md) 说明了工程引用、自动检查和自定义 SVG 的支持范围。每个技能都是独立组织的应用，可直接使用主 Agent 和系统服务，按需提供交互、工具和原生实现。Git 登录页和网页浏览器分别由各自的应用包提供。技能目录以 `application/skills/<id>/skill.json` 为入口，声明版本、动作、脚本、校验规则、工具及可注入的源码映射。运行时按当前生效版本发现技能。可在草稿中检查、测试脚本和注入文件，经过验证与应用后生效。添加原生执行器需要重新编译。

- **网页访问** Agent 可以直接读取公开资料，也可以在独立进程的 WebView 中打开 HTTPS 页面。需要用户在网站登录或验证时，当前消息显示具体步骤。完成后继续该轮任务。用户点击完成只代表操作反馈，授权结果仍需向服务核实。可清除本地站点数据。网页的密码、Cookie 和页面内容不作为工具回执交给模型。
- **Git 管理** 首个远端适配器为 GitHub。连接时可输入细粒度令牌，或使用开启设备授权的 OAuth 应用的公开 Client ID，在浏览器中完成授权。网站登录和仓库 API 授权分别管理。断开连接会清除本机的 GitHub 凭据。远端授权可在 GitHub 账号设置中撤销。

### 从手机发布当前项目

先核对工作目录。发布快照按该目录截取生效文件，以目录内相对路径提交。未应用的 Vivy 草稿不参与发布。要提交完整项目，请在项目根目录发起。

可以说明要新建仓库或给出已有的 `owner/repo`。Git 应用提供服务查询、单次写入、差异预览和快照发布。Agent 根据账号、目标和服务端返回决定使用哪些操作。新建仓库时检查所有者、名称和可见性。没有要求公开时优先私有。请只在登录页授权，勿向会话发送凭据。

如需在远端写入前核对账号、目标和实际内容，请先关闭「完全访问」。快照发布会保留远端独有文件，并按本地版本更新同路径文件。服务接受请求后仍应读取结果。网络中断、空仓库初始化中断或权限不足时，先确认远端现状。参见 [GitHub 仓库接口及权限](https://docs.github.com/en/rest/repos/repos)。

本版本支持基于快照的预览与提交。克隆、拉取、交互式冲突合并与其他 Git 服务尚未提供。Git 快照只取项目文件，排除运行时数据库、会话、模型配置、登录信息、生成的密钥及编译器二进制。内容扫描只能辅助检查，公开发布前仍需审阅源文件。

## 开发构建

开发包面向 ARM64 Android，最低 API 28。当前本机编译器需要 64 位进程和 4096 或 16384 字节页。普通问答、读写源码和草稿不要求本机具有更新签名。可用 `/build status` 查询设备及编译、签名条件。在空闲会话用 `/build check` 对当前源码执行编译和打包检查，结束即删除临时未签名包。`/build export` 导出签名包，`/build` 提交同包名、版本号加一的更新。

向 Vivy 说明要改什么并要求更新到这台手机。手机本地编译和签名，无需登录、配对或联网签发。使用网络模型和下载新依赖仍需要网络。

**仅限个人开发。** 项目中的 `development/public-dev.p12` 是公开可分发的开发签名，随 APK 一起提供。任何拿到它的人都能制作 Android 接受的同签名更新，安装恶意更新可能泄露会话和凭据。只安装自己构建或通过可信渠道核对过摘要的文件。不得将此身份用于正式发行或其他应用。不同签名的同包应用无法直接覆盖。

系统可能要求允许该来源安装应用，用户仍需确认更新。Manifest 中新声明的危险权限需按功能单独申请。拒绝或中断后可在原会话查看状态并重试。升级后重新打开 Vivy，恢复逻辑核对版本、签名、验收标识与源码，在原会话执行保存的检查，不重放外部操作。失败时可从源码历史修复后发布更高版本，历史记录不能替换已安装的原生二进制。

### 手机原生依赖

在没有待处理草稿的 Vivy 会话中操作。安装前请确认库的来源、再分发许可、声明的设备能力和权限。开发包只用于受控测试，请勿把正式签名材料放入开发签名目录。

- `/build export` 将签名 APK 自动保存到 Vivy 工程，不触发安装。在工作空间的 Vivy 源码菜单可另存最近的 APK。
- `/build export add com.journeyapps:zxing-android-embedded:4.3.0` 在候选源码加入扫码库并导出。该库声明相机权限，使用前仍需单独授权。导出不会激活修改。
- `/build add group:artifact:version` 加入固定版本的库并走 Android 更新流程。需要同时修改 Java、Kotlin 或调用代码时，可让 Agent 一起编辑 `application/native-libraries.json`，例如 `{"roots":["com.journeyapps:zxing-android-embedded:4.3.0"]}`。保留仍需要的直接依赖，改动 roots 后移除旧的 sha256 字段。验收开始前会写回锁文件。

独立 Android 工程可在根目录用 `project_edit` 编辑或新建 `application/native-libraries.json`。例如 `{"roots":["com.google.zxing:core:3.4.1"]}` 引用普通 JAR。改用 `{"roots":["com.journeyapps:zxing-android-embedded:4.3.0"]}` 时会传递引入同一 JAR，另合并 AAR 的资源、相机权限和非导出组件。请核查引入的权限和组件。导出不会授权相机。工程的 `project_export` 在手机上执行解析和编译，工程根目录的逻辑检查和离屏渲染复用相同依赖锁，子目录只读取自身文件。通过 `core_info(member=build)` 查看可用工具。

独立工程的无锁声明首次解析成功后按包名与直接依赖集合在应用私有目录保存锁。更改预算或源代码不会让该集合重新信任不同内容。更改直接依赖集合会使用另一份锁。导出不改源码修订。有依赖时可将成功回执的 `dependencyLock` 对象原样写入上述文件，跨设备保留同一组摘要。写入后修订改变，再次导出即可。文件自带的 `sha256` 优先，缺失条目、过期锁或摘要不匹配都会中止。更改依赖时重新核实来源和版本，移除旧 `sha256` 后再解析。独立工程与宿主更新共用以下依赖格式和编译限制。

首次解析使用 HTTPS 访问 Maven Central，androidx、com.android 和 com.google.android 组走 Google Maven。只支持固定版本 Maven POM 中可解析的直接与传递依赖。首次下载信任所选仓库，之后对照源码快照中的 SHA-256 校验每份 POM、JAR 和 AAR。已有锁和缓存时可离线重编。私有缓存按摘要去重，常规清理目标 64 MiB。默认 24 个直接依赖、单件 16 MiB、累计输入和下载各 32 MiB。可在 `application/native-libraries.json` 与 `roots` 同级加 `"budget":{"roots":32,"fileMiB":20,"inputMiB":48,"networkMiB":32}`。四项均为正整数，上限分别为 48、32、64、64。命中缓存计入输入，不计下载。扩大输入预算需要至少 256 MiB 堆，下载保留 128 MiB 存储余量。归档内单条目、解压总量仍受 16 和 96 MiB 限制。APK 只保留锁文件、编译结果和既有工具链。导出回执显示包体大小。

手机端沿用 Kotlin、javac、AAPT2 和 D8，支持普通 JAR、AAR 的 classes.jar、libs、res、非导出组件、`${applicationId}` 占位符、权限和硬件特性。版本冲突、复杂 Manifest、带 assets 或 JNI 的 AAR、BOM、动态版本、自定义插件和部分 Java 资源仍需桌面 Gradle。手机解析器不执行 Gradle 脚本，也不保证与 Gradle 的变体、条件配置、依赖管理和 Manifest 合并结果等价。发布前需另行检查许可证与 NOTICE。

可在同一宿主上分别用上述前两条命令导出 APK，使用 Android SDK Build Tools 中的 apksigner 和 aapt2 运行 `python3 services/verification/mobile_dependencies.py 基线.apk 新增库.apk`。离线回归测试使用 JDK 17 和 org.json 20240303，将 `android/compiler/MavenGraph.java` 和 `services/verification/MavenGraphTest.java` 编译到项目外并运行 `app.vivy.android.MavenGraphTest`。

### 桌面工具链

桌面端从源码复现包需要 JDK 17、Gradle 8.13、Android SDK 36、Build Tools 36.0.0、Node.js 和 Python 3。依赖版本见 `build.gradle`。在独立工作副本构建，外部路径均使用绝对路径。

1. 准备工具链时，将 `VIVY_KIT` 与 `VIVY_OUT` 分别指向两个独立的项目外目录。运行 `gradle -I services/mobile-builder/kit.gradle exportMobileKit` 导出运行库。依赖缓存需包含 `package.py` 中指定的 Kotlin 和 Android 构件。
2. 使用 JDK 17、NDK r27d、bsdtar 和 XZ for Java 1.10。执行 `python3 services/mobile-builder/arm64.py --bin "$NDK_BIN" --jlink "$JDK17/bin/jlink" --cache "$CACHE" --out "$BIN"`，输出到新的外部目录。脚本按 arm64.lock.json 校验 Termux 包，裁剪 JRE 并重新链接 16 KiB 对齐的 libandroid-spawn。保留按摘要命名的缓存即可离线重建。设置 `JRE="$BIN/jre"`、`AAPT2="$BIN/aapt2"` 和 `CC="$NDK_BIN/aarch64-linux-android28-clang"`，执行 `sh services/mobile-builder/launch-build.sh "$JRE" "$BIN"`。使用 `python3 services/mobile-builder/package.py --kit "$BIN/kit.xz" --libraries "$VIVY_KIT" --java "$JRE" --launcher "$BIN/libjrun.so" --aapt "$AAPT2" --xz "$XZ_JAR" --out "$EMBEDDED"` 装配。
3. 取消设置 `VIVY_KIT`，将 `VIVY_COMPILER_INPUTS` 指向以上装配目录。按 [原生工具构建说明](port/README.md) 准备 `VIVY_CODEX_INPUTS`。指定 `VIVY_OUT` 和递增的 `VIVY_CODE`，运行 `gradle verifyArchitecture verifyProduct verifyAgent lintRelease assembleRelease`。开发 APK 位于 `$VIVY_OUT/outputs/apk/release/`。

仓库发布与验收要求见 [贡献与仓库规范](CONTRIBUTING.md)。

### 本地工具

在没有项目或草稿的空闲会话输入 `/exec` 查看已安装的 Skill。以下命令逐条发送，命令和结果保留在聊天中，请勿输入私钥、密码、令牌或其他敏感数据。

```text
/exec git put note hello world
/exec git upper note
/exec git define size input.length
/exec git run size note
/exec git status
```

第一条写入 Git 名下的独立文本，不修改 Git 仓库。第二条返回 HELLO WORLD，第四条返回 11。用 `get note` 读取，`bytes`、`words`、`sort` 处理文本，`info` 查看策略和工具名。文本和脚本各最多 64 个，每条不超过 3072 字节，单个空间文件最多 96 KiB。不要运行来源不明的表达式。系统进程限时 8 秒，JS 求值限时 3 秒。

应用意外退出后，在原会话发送 `/exec git status`，若为 interrupted 可用 `/exec git resume` 尝试重跑最近一次只读任务。对话中的停止按钮可取消执行。`/exec git policy ask` 开启模型逐次确认，仅限当前工程可用且版本匹配的技能。过滤器会把结果返回模型，可能包含整段文本。默认 private，用 `/exec git policy private` 恢复。
