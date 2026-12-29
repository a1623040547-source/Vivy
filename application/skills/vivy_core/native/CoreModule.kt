package app.vivy.android

import androidx.compose.runtime.Composable
import org.json.JSONObject

internal class CoreModule : SkillModule, SkillPages {
    override val id = "vivy_core"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = emptySet<String>()
    override fun memberGroup(id:String, zh:Boolean) = when (id) {
        "agent", "connection", "environment" -> if (zh) "任务与工程" else "Task and project"
        "mobile_design", "interaction_design", "ui_preview", "build" -> if (zh) "设计与交付" else "Design and delivery"
        "observability" -> if (zh) "诊断" else "Diagnostics"
        else -> null
    }

    @Composable override fun Home(host: Main, item: InstalledSkill, zh: Boolean, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        SkillTitle(t("Improve apps on your phone", "在手机上改进应用"))
        SkillNote(t("Go from an idea to an installable app. You can even change Vivy itself.",
            "从一个想法到能安装的版本。\n也可以直接改进 Vivy 本身。"))
    }
}
