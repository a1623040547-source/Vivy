# 从源码构建

开发包面向 ARM64 Android，最低 API 28。当前本机编译器需要 64 位进程和 4096 或 16384 字节页。普通问答、读写源码和草稿不要求本机具有更新签名。可用 `/build status` 查询设备及编译、签名条件。在空闲会话用 `/build check` 对当前源码执行编译和打包检查，编译器私有缓存最多保留一份待签名候选。`/build export` 导出签名包，`/build` 提交同包名、版本号加一的更新。

同一安装实例、目标版本和源码下，签名前按摘要复核并复用候选。输入变化会重新链接资源，只有 Kotlin、Java、生成符号、依赖与编译工具链一致才复用 DEX。独立工程在相同版本再次导出时复核原签名与文件摘要。

可让 Agent 用工作环境的 `disk_usage` 查看分类占用，明确要求释放空间时用 `disk_cleanup` 清理过期作业、失去引用的历史安装包及可重建的编译和市场缓存。当前导出、源码、会话和诊断保留。缓存缺失后按需重建。

向 Vivy 说明要改什么并要求更新到这台手机。手机本地编译和签名，无需登录、配对或联网签发。使用网络模型和下载新依赖仍需要网络。

**仅限个人开发。** 项目中的 `development/public-dev.p12` 是公开可分发的开发签名，随 APK 一起提供。任何拿到它的人都能制作 Android 接受的同签名更新，安装恶意更新可能泄露会话和凭据。只安装自己构建或通过可信渠道核对过摘要的文件。不得将此身份用于正式发行或其他应用。不同签名的同包应用无法直接覆盖。

系统可能要求允许该来源安装应用，Android 12 及以上对通过同包同签检查的自身更新申请免交互，是否需要确认由系统决定。其他应用安装仍要求系统确认。Manifest 中新声明的危险权限需按功能单独申请。拒绝或中断后可在原会话查看状态并重试。升级后由包替换事件安排恢复，必要时重新打开 Vivy。恢复逻辑核对版本、签名、验收标识与源码，在原会话执行保存的检查，不重放外部操作。失败时可从源码历史修复后发布更高版本，历史记录不能替换已安装的原生二进制。

## 手机原生依赖

在没有待处理草稿的 Vivy 会话中操作。安装前请确认库的来源、再分发许可、声明的设备能力和权限。开发包只用于受控测试，请勿把正式签名材料放入开发签名目录。

- `/build export` 将签名 APK 自动保存到 Vivy 工程，不触发安装。在工作空间的 Vivy 源码菜单可另存最近的 APK。
- `/build export add com.journeyapps:zxing-android-embedded:4.3.0` 在候选源码加入扫码库并导出。该库声明相机权限，使用前仍需单独授权。导出不会激活修改。
- `/build add group:artifact:version` 加入固定版本的库并走 Android 更新流程。需要同时修改 Java、Kotlin 或调用代码时，可让 Agent 一起编辑 `application/native-libraries.json`，例如 `{"roots":["com.journeyapps:zxing-android-embedded:4.3.0"]}`。保留仍需要的直接依赖，改动 roots 后移除旧的 sha256 字段。验收开始前会写回锁文件。

独立 Android 工程可在根目录用 `project_edit` 编辑或新建 `application/native-libraries.json`。例如 `{"roots":["com.google.zxing:core:3.4.1"]}` 引用普通 JAR。改用 `{"roots":["com.journeyapps:zxing-android-embedded:4.3.0"]}` 时会传递引入同一 JAR，另合并 AAR 的资源、相机权限和非导出组件。请核查引入的权限和组件。导出不会授权相机。工程的 `project_export` 在手机上执行解析和编译，工程根目录的逻辑检查和离屏渲染复用相同依赖锁，子目录只读取自身文件。通过 `core_info(member=build)` 查看可用工具。

独立工程的无锁声明首次解析成功后按包名与直接依赖集合在应用私有目录保存锁。更改预算或源代码不会让该集合重新信任不同内容。更改直接依赖集合会使用另一份锁。导出不改源码修订。有依赖时可将成功回执的 `dependencyLock` 对象原样写入上述文件，跨设备保留同一组摘要。写入后修订改变，再次导出即可。文件自带的 `sha256` 优先，缺失条目、过期锁或摘要不匹配都会中止。更改依赖时重新核实来源和版本，移除旧 `sha256` 后再解析。独立工程与宿主更新共用以下依赖格式和编译限制。

首次解析使用 HTTPS 访问 Maven Central，androidx、com.android 和 com.google.android 组走 Google Maven。只支持固定版本 Maven POM 中可解析的直接与传递依赖。首次下载信任所选仓库，之后对照源码快照中的 SHA-256 校验每份 POM、JAR 和 AAR。已有锁和缓存时可离线重编。私有缓存按摘要去重，常规清理目标 64 MiB。默认 24 个直接依赖、单件 16 MiB、累计输入和下载各 32 MiB。可在 `application/native-libraries.json` 与 `roots` 同级加 `"budget":{"roots":32,"fileMiB":20,"inputMiB":48,"networkMiB":32}`。四项均为正整数，上限分别为 48、32、64、64。命中缓存计入输入，不计下载。扩大输入预算需要至少 256 MiB 堆，下载保留 128 MiB 存储余量。归档内单条目、解压总量仍受 16 和 96 MiB 限制。APK 只保留锁文件、编译结果和既有工具链。导出回执显示包体大小。

手机端沿用 Kotlin、javac、AAPT2 和 D8，支持普通 JAR、AAR 的 classes.jar、libs、res、非导出组件、`${applicationId}` 占位符、权限和硬件特性。版本冲突、复杂 Manifest、带 assets 或 JNI 的 AAR、BOM、动态版本、自定义插件和部分 Java 资源仍需桌面 Gradle。手机解析器不执行 Gradle 脚本，也不保证与 Gradle 的变体、条件配置、依赖管理和 Manifest 合并结果等价。发布前需另行检查许可证与 NOTICE。

可在同一宿主上分别用上述前两条命令导出 APK，使用 Android SDK Build Tools 中的 apksigner 和 aapt2 运行 `python3 services/verification/mobile_dependencies.py 基线.apk 新增库.apk`。离线回归测试使用 JDK 17 和 org.json 20240303，将 `android/compiler/MavenGraph.java` 和 `services/verification/MavenGraphTest.java` 编译到项目外并运行 `app.vivy.android.MavenGraphTest`。

## 桌面工具链

桌面端从源码复现包需要 JDK 17、Gradle 8.13、Android SDK 36、Build Tools 36.0.0、Node.js 和 Python 3。依赖版本见 `build.gradle`。在独立工作副本构建，外部路径均使用绝对路径。所有环境变量请使用 export 导出。首次执行 Gradle 前先设置正整数 VIVY_CODE。

1. 准备工具链时，将 `VIVY_KIT` 与 `VIVY_OUT` 分别指向两个独立的项目外目录。运行 `gradle -I services/mobile-builder/kit.gradle exportMobileKit` 导出运行库。依赖缓存需包含 `package.py` 中指定的 Kotlin 和 Android 构件。
2. 使用 JDK 17、NDK r27d、bsdtar 和 XZ for Java 1.10。执行 `python3 services/mobile-builder/arm64.py --bin "$NDK_BIN" --jlink "$JDK17/bin/jlink" --cache "$CACHE" --out "$BIN"`，输出到新的外部目录。脚本按 arm64.lock.json 校验 Termux 包，裁剪 JRE 并重新链接 16 KiB 对齐的 libandroid-spawn。保留按摘要命名的缓存即可离线重建。设置 `JRE="$BIN/jre"`、`AAPT2="$BIN/aapt2"` 和 `CC="$NDK_BIN/aarch64-linux-android28-clang"`，执行 `sh services/mobile-builder/launch-build.sh "$JRE" "$BIN"`。使用 `python3 services/mobile-builder/package.py --kit "$BIN/kit.xz" --libraries "$VIVY_KIT" --java "$JRE" --launcher "$BIN/libjrun.so" --aapt "$AAPT2" --xz "$XZ_JAR" --out "$EMBEDDED"` 装配。
3. 取消设置 `VIVY_KIT`，将 `VIVY_COMPILER_INPUTS` 指向以上装配目录。按 [原生工具构建说明](port/README.md) 准备 `VIVY_CODEX_INPUTS`。指定 `VIVY_OUT` 和递增的 `VIVY_CODE`，运行 `gradle verifyArchitecture verifyProduct verifyAgent lintRelease assembleRelease`。开发 APK 位于 `$VIVY_OUT/outputs/apk/release/`。

仓库发布与验收要求见 [贡献与仓库规范](CONTRIBUTING.md)。

## 本地工具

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

## 可选的 Git 子模块

公开构建使用普通克隆，不递归初始化子模块。即使工作区已有子模块，默认构建也不包含它们。编译器和 Android SDK 等前置条件不变。

获准读取模块的维护者先执行 `git submodule update --init -- modules/matsumoto`，在原 Gradle 命令上增加 `-PskillModules=matsumoto`，并为两种构建指定不同的 `VIVY_OUT`。多模块名用逗号分隔。须有 Git 和 Python 3。只选宿主提交钉住的 gitlink，版本不符、缺失、同名包或未提交的包修改都中止构建。升级先在子仓测试并提交，再由宿主审核并更新 gitlink。禁止用自动跟踪远端分支替代固定提交。

宿主只读取各模块提交中的 application/skills 包文件。它们作为已有 SkillAssembly 的输入参与编译，项目引用合入源码快照。手机端沿用同一份源码和编译器，无需 GitHub 登录或重新拉取子模块。模块自行维护业务页面和测试。打包前必须审核所有入包文件的权属与隐私。完整 APK 包含可读取的模块源码，只能在获准的分发范围使用，不能作为公开构建上传。统一由宿主发布负责人核对提交、签名、包内源码和独立验收结果。
