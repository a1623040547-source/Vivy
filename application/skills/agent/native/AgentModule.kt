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

internal class AgentModule : SkillModule, SkillPages {
    override val id = "agent"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val inlineInGroup = true
    override val routes = setOf("agent")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, hasDraft:Boolean, startChat:()->Unit, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val code = host.skills.installedBuild.toString()
        val current=host.skills.sessionInfo()
        val status=when {
            current.optBoolean("running") -> t("In progress","进行中")
            current.optString("status") in setOf("Provider failed","Cancelled","Failed","Interrupted") -> current.optString("status")
            current.optBoolean("reply") -> t("Answered","已回复")
            else -> current.optString("status").ifBlank { t("Idle","空闲") }
        }
        SkillHeading(t("Current session", "当前会话"), status)
        Row(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(if(host.skills.connectionConfigured) 0xffeef6f1 else 0xfff4f4f3),MaterialTheme.shapes.large)
            .padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            SkillIcon(host.skills.artwork(id,"icon"),"A",Modifier.size(28.dp))
            Text(if(host.skills.connectionConfigured)t("Connection configured","已配置连接") else t("No connection configured","未配置连接"))
        }
        if (current.optInt("http")>0 && status=="Provider failed") Text("HTTP "+current.optInt("http")+" · "+current.optString("code"))
        Text(t("How this session runs","运行环境"),style=MaterialTheme.typography.titleMedium)
        Column {
            SkillField(t("Runtime", "运行时"), "Codex")
            SkillField(t("Build", "版本"), code)
        }
    }
}
