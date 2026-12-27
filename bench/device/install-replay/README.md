# 同一 APK 的两次安装确认

仅用于隔离模拟器、合成会话与公开开发签名的真实候选。这个独立仪测 APK 在目标进程里调用 Android 广播机制，验证应用对迟到回执的处理。系统安装确认仍由 Android 提供。它不会修改产品、替用户确认或改写安装记录。

1. 指定独占的只读模拟器 ANDROID_SERIAL。先核对候选签名及装机 SHA-256，记录原 REQUEST_INSTALL_PACKAGES 状态。运行下列命令，输出位置应在源码外，两个 APK 的签名必须一致。

```sh
bash bench/device/build-replay.sh install-replay /tmp/receipt-qa.apk
adb -s "$ANDROID_SERIAL" install -r /tmp/receipt-qa.apk
adb -s "$ANDROID_SERIAL" shell cmd appops get app.vivy.android.dev REQUEST_INSTALL_PACKAGES
```

2. 从工作空间新建未安装过的隔离应用，如 local.qa.receipt515。在来源会话调用 project_export 一次，留存 verified 和 SHA-256。显式请求 project_install，必要时仅为该模拟器中的 Vivy 允许此来源，进入系统安装器后点取消。确认回执 cancelled、installed=false，pm path 查无包。
3. 运行下列命令重开宿主。仪测启动后，在原会话另发一条明确安装同一 APK 的消息。不要修改工程、重导出或提前点安装。

```sh
adb -s "$ANDROID_SERIAL" shell am instrument -w -e id local.qa.receipt515 qa.vivy.receipts/.Replay
```

4. 看到 pending verified 后，在另一终端查下列结果。保留录屏和证据。用广播历史的调用方、时刻、ordered=true、DELIVERED 两条记录核实实际投递到 Updates。确认系统对话仍在，B 未收到终态，包仍未安装。仅收到有序广播结束通知不能证明接收器收到消息。

```sh
adb -s "$ANDROID_SERIAL" shell dumpsys activity broadcasts app.vivy.android.dev
adb -s "$ANDROID_SERIAL" shell pm path local.qa.receipt515
```

5. 点系统安装。仅此时 B 才应变为 installed。比较落盘 base.apk 的 sha256sum、导出和两轮工具回执。仪测应显示相同会话与产物、不同任务和安装会话，A 的迟到成功及取消均不改变 B，最后终态属于 B。要求有 terminal 且 INSTRUMENTATION_CODE 为 0，并且无 FAIL 或 shortMsg。超时或缺少实际投递证据均不通过。
6. 仪测退出后恢复原来源权限并核实，卸载独立测试包或关停可丢弃的只读模拟器。提前撤销来源权限会由系统终止目标进程。

只重放 A 的两种迟到结果。它们没有来自系统的真实重复通知。若用受控模型分派工具，单列这一限制，不能推断自然任务的模型表现。
