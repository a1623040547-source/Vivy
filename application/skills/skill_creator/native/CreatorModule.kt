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
        SkillTitle(t("Turn a routine into a skill.", "常做的事，\n做成一个技能。"))
        Text(t("Describe the input and the result. Plan reusable steps together.", "说清输入和想要的结果，让助手帮你设计可复用的步骤。"))
        val rust=Color(0xff893e15)
        ChatAction(zh,hasDraft,t("Describe my skill","开始描述我的技能"),rust,startChat)
        Column(Modifier.fillMaxWidth().background(Color(0xfffff4e3),MaterialTheme.shapes.large).padding(18.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Text(t("Example  /  Weekly reading digest","示例  ·  每周阅读摘录"),color=rust,style=MaterialTheme.typography.labelLarge)
            Text(t("“Group these passages by day. Keep the sources.”","“按天整理这些段落，保留原文出处。”"),style=MaterialTheme.typography.titleLarge)
            Column(Modifier.fillMaxWidth().background(Color.White,MaterialTheme.shapes.medium).padding(14.dp),
                verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(t("Tue   /   City walk","周二   /   城市散步"),color=rust)
                Text(t("Along the river…","沿着老城的河道走……"))
                Text(t("Thu   /   Field notes","周四   /   林间笔记"),color=rust)
                Text(t("The first light…","今天看到了第一朵花……"))
            }
            Text(t("Passages → Dated journal with sources","零散摘录 → 按日期收好的周记与出处"))
        }
    }
}
