package app.vivy.android

import androidx.compose.ui.graphics.Color
import org.json.JSONObject

import androidx.compose.runtime.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

internal class MobileDesignModule : SkillModule, SkillPages {
    override val id = "mobile_design"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("interaction")

    @Composable override fun Page(host:Main,route:String,zh:Boolean,hasDraft:Boolean,startChat:()->Unit,open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        SkillTitle(t("Keep your place as details open.", "展开详情，留住阅读位置。"))
        Text(t("Tap the question below. The answer opens beneath it while the heading stays in place.", "点一下问题。答案在下方展开，标题留在原位。"))
        DesignExample()
        Text(t("Ask for a UI review","让助手帮你检查界面"),style=MaterialTheme.typography.titleMedium)
        Text(t("Describe the step where you lost your place.","告诉助手，哪一步让你丢了阅读位置。"))
        ChatAction(zh,hasDraft,t("Describe the issue","在对话里描述问题"),Color(0xff17191c),startChat)
    }

}
