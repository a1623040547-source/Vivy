# 同包设备复核
入口定义与通过依据分开。只在合成、无个人记录的独立模拟器使用。相同安装包与设备配置内比较。首次症状保留，失败重跑计入干预。自动回放工具只判定它采集的事实；整屏价值、控制层次与动效需要独立看画面。点击后检查结果及持久化。
|需求|起点和动作|独立依据与反例|
|---|---|---|
|009|预览真实组件，变字号，改源码与资源|新帧与安装参照，同尺度看差异。坏源不得冒充新帧。记录冷、热耗时|
|008|长会话读旧图，上翻、压力、流式中停留再冷开|消息号、可见偏移、图片及失效态；帧截止、内存与采集开销分开|
|007|聊天生成并查图|提供方请求、文件哈希、同会话 ID、取消后的迟到结果。区分模型和协议|
|006|系统选择两目录同名文件与图片，重启、切会话|首请求元数据和字节数、按需回执、缺失/跨范围不可读取|
|005|计划内联提问、切走回来、自由答再执行|前文可见，答复请求与线程匹配，仅一次，取消不提交；回读实际变更|
|004|计划+高强度，多行输入，切回默认|状态远离编辑正文，核对出站及失效后的实际省略|
|003|一个任务分工，失败或停止后重开|子调用时间重叠、各自文件和父验收、重开不重放|
|001|新目录两条连接，轮替一条删除另一条，卸载重选恢复，移走目录|端点只认新值、已删项不复活、不可用不假保存、日志无测试凭据|
|组合|聊天选工作区→修改→编译→安装→原任务|目录与会话绑定、签名与安装身份、新进程验证结果一次；系统确认与 adb 分列|

英文夹具：IndependentQA 模拟器，独立测试连接，已发起一次消息且 High 可选，计划关闭，Git 未连接。python3 surface_collect.py emulator-PORT NEW_DIR 后 python3 surface_probe.py NEW_DIR APK。仅限隔离数据，原图和树留在本地。旧版菜单不同，按同名状态取证。462 在附件、计划+高、网格、Core、Git 五处均触发反例。新版通过仅表示这些已知反例消失。
参考 [Lauren Tan](https://ai.engineer/code/2026/talks/lauren-tan)、[pstack](https://github.com/cursor/plugins/tree/main/pstack/skills/principle-test-behavior-not-implementation)、[Maestro](https://github.com/mobile-dev-inc/maestro)、[Now in Android](https://github.com/android/nowinandroid)、[Android 截图比较](https://developer.android.com/training/testing/ui-tests/screenshot)。按语义动作推动设备，在真实边界读回，平台和配置不同的截图不直接逐像素判错。
