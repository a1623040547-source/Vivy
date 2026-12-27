package app.vivy.android

import androidx.compose.ui.graphics.Color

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
        SkillTitle(t("Tell your assistant what to change.", "告诉助手，\n你想改哪里。"))
        Text(t("Follow the edits in your chat. Open Activity to see the commands and checks behind each change.",
            "在对话里跟进改动。展开活动，就能看到助手执行的命令和检查。"))
        Column {
            SkillField(t("Current chat","当前会话"), status)
            SkillField(t("Connection","模型连接"), if(host.skills.connectionConfigured)t("Configured","已配置") else t("Not configured","未配置"))
        }
        ChatAction(zh,hasDraft,if(current.optBoolean("reply"))t("Continue chat","继续会话") else t("Describe a change","在对话里说需求"),Color(0xff17191c),startChat)
        Disclosure(t("Session details","会话信息")) {
            if(current.optInt("http")>0) Text("HTTP "+current.optInt("http")+" · "+current.optString("code"))
            SkillField(t("Runtime", "运行时"), "Codex")
            SkillField(t("Build", "版本"), code)
        }
    }
}
