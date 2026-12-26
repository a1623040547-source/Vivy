package app.vivy.android

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import org.json.JSONObject

internal class CreatorModule : SkillModule, SkillPages {
    override val id = "skill_creator"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("workshop", "inventory")

    @Composable override fun Home(host: Main, item: InstalledSkill, zh: Boolean, open: (String) -> Unit) {
        TextButton({ open("workshop") }) { Text(if (zh) "开发指南" else "Development guide") }
        TextButton({ open("inventory") }) { Text(if (zh) "已安装的技能" else "Installed Skills") }
    }

    @Composable override fun Page(host: Main, route: String, zh: Boolean) {
        val installed = host.skills.library.installed()
        Text(if (zh) "技能开发" else "Skill Creator", style = MaterialTheme.typography.titleLarge)
        Text("${installed.size} " + if (zh) "项已安装" else "installed")
        if (route == "inventory") {
            for (entry in installed.sortedBy { it.name }) {
                Text("${entry.name} · v${entry.version}")
                Text(entry.description)
            }
            return
        }
        Text(if (zh) "在普通聊天里说出想反复做的事、可用的输入和希望看到的结果。" else
            "Describe the recurring task, inputs and expected result in a normal chat.")
        Text(if (zh) "例如，每周把我选中的几段文字整理成按日期排列的工作记录，保留原文链接。" else
            "For example, turn selected passages into a dated weekly journal with links to the originals.")
        Text(if (zh) "先选定项目工作区，保留规范、源码、测试和版本记录，再检查已有技能能否复用或组合。需要新能力时，制作可操作的页面与工具，用样例检查结果。涉及应用更新时，由 Android 确认安装。" else
            "Choose the project workspace and keep source, tests and release evidence together. Check what can be reused or combined. Implement the needed pages and tools, then test with examples. Android confirms any app update.")
        Text(if (zh) "安装后，在技能空间检查入口，并用真实输入核对输出。返回概览查看已安装清单或在聊天中选用本技能。" else
            "After installation, open the Skill and verify the result on real input. Go back to see the inventory or use this Skill in chat.")
    }
}
