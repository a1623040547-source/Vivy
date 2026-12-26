package app.vivy.android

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
import org.json.JSONObject

internal class EnvironmentModule : SkillModule, SkillPages {
    override val id = "environment"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val inlineInGroup = true
    override val routes = setOf("environment")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, hasDraft:Boolean, startChat:()->Unit, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val code = host.skills.installedBuild.toString()
        val target = host.skills.target()
        SkillHeading(t("Working directory", "工作目录"), target?.optString("path") ?: t("Unavailable", "不可用"))
        Row(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xffeef4f9),MaterialTheme.shapes.large)
            .padding(16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            SkillIcon(host.skills.artwork(id,"icon"),"E",Modifier.size(30.dp))
            for((key,label) in listOf("name" to t("Source","来源"), "revision" to t("Revision","修订"))) {
                Column(Modifier.weight(1f)) {
                    Text(label,style=MaterialTheme.typography.labelMedium)
                    Text(target?.optString(key).orEmpty().ifBlank { "—" },style=MaterialTheme.typography.titleMedium)
                }
            }
        }
        Text(t("Session access","会话访问权限"),style=MaterialTheme.typography.titleMedium)
        Column {
            SkillField(t("Access", "访问范围"), if (host.skills.fullAccess) t("Full", "完全访问") else t("Limited", "受限"))
            SkillField(t("Build", "版本"), code)
        }
    }
}
