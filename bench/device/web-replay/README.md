# Web 候选复验

仅在可抛弃、无私人数据的 AVD 上执行。此测试会清空 **Agent 浏览器** 的登录状态和缓存，访问五个公开 HTTPS 网站。先安装候选开发包，指定 ANDROID_SERIAL，按 BUILDING.md 准备工具链。

```sh
bash bench/device/build-replay.sh web-replay "$PWD/../web-replay.apk"
adb install -t -r ../web-replay.apk
adb shell am instrument -w -e isolated true local.qa.vivy.web/.Replay
node bench/device/web-replay/targets.cjs
```

设备探针经非导出服务的真实进程边界，逐站核对 snapshot 与 read。计划五站各两次观察（planned=10），分别报告首次实际调用成功数 firstOK / firstCalls 和完整站点数 completeSites / 5。首次观察等待至多 10 秒。仅在无 HTTP 状态的临时网络错误下允许一次安全导航重试，单列 retries 和 recoveredSites。拒绝访问时停止并标明跳过的 read，不计为实际调用。任一站点不完整保留 FAIL，不能用下一次成功覆盖首次失败。

可选参数 `-e loopback true` 另测拒绝连接、证书错误和重新导航，不计入公网样本。仅在隔离设备确认 127.0.0.1:39888 无监听且 127.0.0.1:38491 为自建不受信任的 TLS 测试服务时使用。

离线脚本用 Playwright 和本机 Chrome 校验同一 DOM 脚本的误操作与误拒绝，单独统计。

另从空白会话请 Agent 打开 example.org，跟随信息链接，检查目标页。核对实际目标站点、正文和聊天结果。查看时不允许页面接收输入，接管后 Agent 暂停，交还时检查新的站点授权。拒绝后不得重复提交。跳转第三方应用需要前台确认，取消不能离开当前网页。将受控模型和自主模型结果分开。
