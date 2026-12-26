# Android 原生工具

运行时使用 OpenAI Codex 官方 app-server 和本地 Git。Android 宿主在应用的 nativeLibraryDir 启动它们，模型连接保留在宿主中。开发模式下的进程共享应用 UID。工作目录和会话分开保存，同一 UID 内没有文件权限隔离。

[构建及来源](RELEASE.md) 说明如何准备两个程序、许可和 Gradle 输入。端侧编译沿用宿主 APK 里的可执行文件。更新 Rust、Git 或 Android 编译器需要重新装配宿主输入。
