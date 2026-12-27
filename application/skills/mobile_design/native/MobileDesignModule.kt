package app.vivy.android

import org.json.JSONObject

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*

internal class MobileDesignModule : SkillModule, SkillPages {
    override val id = "mobile_design"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("interaction")

    @Composable override fun Page(host:Main,route:String,zh:Boolean,open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        SkillTitle(t("Open details without losing your place", "展开详情，留住阅读位置"))
        SkillNote(t("Tap the question and watch the heading.", "点开问题，观察标题的位置。"))
        DesignExample()
    }
}
