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
        Text(t("From routine to tool","从重复操作到工具"),style=MaterialTheme.typography.titleLarge)
        SkillIllustration(host.skills.artwork(id,"proof"))
        Text(t("Type scale study","字号变化示意"),style=MaterialTheme.typography.labelMedium)
        Text(t("Checking line breaks used to mean rebuilding the app and changing phone settings. Now Android UI Preview lets you choose the text size and render just the screen.",
            "每次改版都要重新安装、调大字号看换行。把这一步做成界面预览后，选好字号就能单独渲染这一页。"))
    }
}
