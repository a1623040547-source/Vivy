# 移动边界和授权

实验以 Android app UID 启动随安装包交付的 ARM64 ELF。父进程只提供当前实验目录、PATH=/system/bin、系统 Shell 和回环模型配置。每次会话使用全新目录，销毁进程、等待退出并清除本次临时目录。没有执行来自工作区的 ELF，没有借用 adb shell 的身份执行工具。测试进程和宿主共享 UID，因此不能把目录、环境变量清理或子进程当作 Skill 之间的系统级安全边界。

## 两条路径

* app-server 提供公开的 stdio 协议，Android 端只解码 initialize、thread/start、turn/start、item/tool/call、turn/completed 等所需子集。保留上游接口稳定性和升级路径。优先评估此路径。实验使用 experimentalApi，升级时仍应检查 schema。
* port-lite 是专用 Rust 适配器，直接创建 ThreadManager 和 StartThreadOptions，保留 official core 的事件循环、模型请求、动态工具调度和工具结果回送。它只实现单轮的实验 stdio 子集，没有复刻完整 RPC。该分支去掉 app-server 的扩展、守护进程、外部迁移等依赖。上游内部 API 变更需自行适配。没有实现恢复整个 Codex 线程、账号生命周期、远程控制或语音。
* 这两条路径均不依赖 JNI。Native library 由系统安装提取，加载额外占用空间。JNI 可改为仅打包未压缩且对齐的 cdylib 并直接映射，可能减少重复磁盘占用，但需要重构异步生命周期，Rust 崩溃将影响宿主，且不能用简单替换后缀完成。该方案尚未测量。stdio 更利于超时、进程回收、故障定位和跨版本契约测试。

## 实验约束

1. 只在隔离 AVD，使用一次性合成工作目录。thread/start 指定 environments 空列表，lite 还直接使用 without_environments。Android 没有官方 Linux/macOS/Windows 沙箱后端。禁止将默认 shell、原生文件工具或网络工具直接开放给真实模型。
2. 模型侧只下发 lab_upper 这个实验动态工具。Java 验证工具名、逐次递增 call_id 和调用次数，只把 text 交回测试主机。工具结果经 item/tool/call 回送。Android 连接仅为实验室回环通道。主机逐项校验动作与预期完全相等，再交给同一份 Worker 及固定文件白名单。不能用于承载真实用户数据。
3. live 主机有权调用固定 DeepSeek HTTPS 端点。Android 只能提供经校验的请求序号和结果引用。主机构造消息，不把任意 Android 请求当作外部 API 调用转发。凭据只在主机内存，禁止传入 Android、Worker、产物和日志。dry 模式永不调用 paid fetch。
4. 回环服务、导出的测试 Activity 和调试端口只适用于本隔离实验。正式版须改成非导出入口与系统绑定的身份校验。模型请求由用户选定的 provider 处理，分开记录工具授权及模型计费授权。

## 正式接入前的必要工作

* 由可信 Android 宿主注册工具。每次调用绑定 thread、turn、call ID、用户、Skill 身份、安装摘要、操作、范围和有效期。重复 ID 只查收据。变更绑定后撤销。模型不能自行填充授权字段。
* 读、搜索、提议补丁映射到受约束的 Workspace 接口，规范路径、防止符号链接越界，写入需版本校验。进程、网络、安装、签名及跨 Skill 读取一律默认拒绝。敏感操作使用原生 UI 展示实际参数，经同意后由宿主代理，凭据使用句柄。
* 危险工具需 Android 隔离服务或另行验证的能力隔离。共享 UID 的子进程仍可访问同一应用私有目录。没有可靠隔离前不向通用命令解释器授予工作区或密钥访问。未知 RPC、参数过大、重复请求、超时、取消、失去前台及进程异常均按拒绝或中断处理。
* 做有界帧读取、背压和看门狗，绑定进程组生命周期，落盘最小任务状态和去重收据。写入型动作中断后先查已有结果再决定是否重试。当前只测量单进程回收及 Vivy Worker checkpoint 重建，未证明 Android 后台保活或 Codex 跨进程恢复。
