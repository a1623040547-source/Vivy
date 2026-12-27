package app.vivy.android


import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import org.json.JSONObject

internal class CoreModule : SkillModule, SkillPages {
    override val id = "vivy_core"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = emptySet<String>()
    @Composable override fun Home(host: Main, item: InstalledSkill, zh: Boolean, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        SkillTitle(t("Improve apps on your phone", "在手机上改进应用"))
        SkillNote(t("Go from an idea to an installable app. You can even change Vivy itself.",
            "从一个想法到能安装的版本。\n也可以直接改进 Vivy 本身。"))
    }
}
