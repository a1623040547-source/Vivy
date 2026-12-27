package app.vivy.android

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import org.json.JSONObject

internal class CreatorModule : SkillModule, SkillPages {
    override val id = "skill_creator"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("workshop")
    @Composable override fun Page(host: Main, route: String, zh: Boolean, hasDraft: Boolean, startChat: () -> Unit, open: (String) -> Unit) {
        fun t(en: String, cn: String) = if (zh) cn else en
        SkillTitle(t("Turn a workflow into a skill.", "把常用的做法，变成下次能调用的技能。"))
        Text(t("Describe what you do by hand and what you want to keep. Your agent can build it into a reusable tool.",
            "说说你每次怎么做，最后想得到什么。让助手把这些步骤做成可复用的工具。"))
        ChatAction(zh,hasDraft,t("Describe my workflow","描述我的做法"),Color(0xff17191c),startChat)
        HorizontalDivider()
        Text(t("Inside Android UI Preview","以界面预览为例"),style=MaterialTheme.typography.titleLarge)
        SkillIllustration(host.skills.artwork(id,"proof"))
        Text(t("Type scale study","字号变化示意"),style=MaterialTheme.typography.labelMedium)
        Text(t("Check how a screen wraps at larger text sizes without rebuilding the entire app.",
            "每次发版前，都想看看大字号会不会挤掉文字。界面预览把这一步做成了可反复调用的工具，不必重编整个应用。"))
    }
}
