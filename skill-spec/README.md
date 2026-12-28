# Vivy Skill 规范索引

[人侧空间与 Agent 发现](../ARCHITECTURE.md#skill-的两个使用面) → [工程引用](../ARCHITECTURE.md#工程范围与工具) → [清单、导入和验证](../ARCHITECTURE.md#验证与应用空间) → [调用与恢复](../ARCHITECTURE.md#调用与恢复) → [SVG 与 PNG 图标](../ARCHITECTURE.md#目录与图标)

[Git 示例](../application/skills/git/skill.json) · [原生接口](../android/skills/SkillModule.kt) · [Creator 校验](../android/skills/SkillImport.java) · [图标](../ARCHITECTURE.md#目录与图标)

**供工具读取**　从可信仓库的原始文件根目录获取 [skill-spec/index.json](index.json)，按版本读取[清单](634.1.json)。相对路径以所在 JSON 为准。记录版本及清单 SHA-256，复用时先比对固定摘要，再按原始字节核对各资源。版本 634.1 对应 Build 634，清单版本与 Skill 自身版本独立。历史资源按清单的 sourceCommit 读取。摘要只能核对内容，信任来自预先确认的仓库和版本。

会话中的 Skill Creator 通过 discover 读取宿主 importContract，用 inspect_skill 在同一提交上检查候选，根据 dataOnly 选择 install_data 原子更新可拔插数据，或由 stage_skill 写入源码草稿。两者都校验提交和摘要。访问失败、规范不兼容或摘要不符时停止。不要回退到旧发行文件。

Creator 导入按[现有流程](../ARCHITECTURE.md#验证与应用空间)审核源码。用[本机测试](../bench/skill_discovery.py)核对索引和外部发行补丁，不运行扩展代码。
