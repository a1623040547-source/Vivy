# Kernel 工作目录

会话切换时检查 thread、taskId、版本和工作目录归属。涉及异步回执时覆盖取消、切换和进程恢复，避免在新会话提交旧请求的结果。
协议变更同时检查 bench/ProviderTest.java 与实际 Gateway 请求。日志只记录公开元数据。
