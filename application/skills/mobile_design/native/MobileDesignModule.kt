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
        SkillTitle(t("Does the text jump when you expand it?", "展开详情，\n文字会跳吗？"))
        val blue=androidx.compose.ui.graphics.Color(0xff18549e)
        DesignExample()
        Text(t("Ask for a UI review","让助手帮你检查界面"),style=MaterialTheme.typography.titleMedium)
        Text(t("Describe the step where you lost your place.","告诉助手，哪一步让你丢了阅读位置。"))
        ChatAction(zh,hasDraft,t("Describe the issue","在对话里描述问题"),blue,startChat)
    }

}
