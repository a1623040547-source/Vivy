package app.vivy.android


import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import org.json.JSONObject
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role

internal class AgentModule : SkillModule, SkillPages {
    override val id = "agent"
    override val actions = setOf("standby")
    override fun execute(guide: SkillGuide, request: JSONObject) {
        if(request.optString("action")!="standby")return guide.fail("unavailable")
        val host=guide.host
        fun visibleChat()=guide.current() && host.hasWindow() && host.visible() &&
            !host.pages.active && host.frame.hasWindowFocus()
        if(!visibleChat())return guide.fail("permission")
        // Even automatic tool access must not dim a window without a tap in the current chat.
        guide.ask(guide.t("Enter standby?", "进入驻机模式？"),
            guide.t("Dims Vivy without locking the phone. Press and hold to return.",
                "仅调暗 Vivy，不锁定手机。长按屏幕即可返回。"),
            guide.t("Enter standby","进入驻机")){choice->
            if(choice!=":action")return@ask guide.fail("declined")
            if(!visibleChat())return@ask guide.fail("permission")
            host.standby.enter()
            guide.finish(JSONObject().put("ok",true).put("dimmed",true))
        }
    }
    override val routes = setOf("agent")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val code = host.skills.installedBuild.toString()
        val current=host.skills.sessionInfo()
        val status=when {
            current.optBoolean("running") -> t("In progress","进行中")
            current.optString("status")=="Provider failed" -> t("Request failed","请求失败")
            current.optString("status")=="Cancelled" -> t("Stopped","已停止")
            current.optString("status")=="Failed" -> t("Task failed","任务失败")
            current.optString("status")=="Interrupted" -> t("Interrupted","已中断")
            current.optBoolean("reply") -> t("Answered","已回复")
            else -> current.optString("status").ifBlank { t("Idle","空闲") }
        }
        val thread = host.thread
        val seq = current.optInt("requestSeq")
        val empty = current.optBoolean("empty") && !current.optBoolean("running")
        val configured = host.skills.connectionConfigured
        if (empty) {
            SkillTitle(t("Tasks start in chat", "从聊天开始任务"))
            SkillNote(t("Describe what you want to change. For example:", "说说想改变什么，例如："))
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    Surface(modifier = Modifier.align(Alignment.End).padding(start=24.dp),
                        shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surface) {
                        Text(t("Make the text easier to read.", "让文字更容易阅读。"), Modifier.padding(12.dp))
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        SkillIcon(host.skills.artwork(id,"icon"),"Agent",Modifier.size(24.dp))
                        Text(t("The agent can adjust the layout and check how it fits on a narrow screen.",
                            "Agent 可以调整排版，再检查窄屏上的显示效果。"),style=MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        } else {
            val title by produceState("", thread, seq) {
                if (seq > 0) value = host.skills.requestTitle(thread, seq)
            }
            SkillNote(if (current.optBoolean("running")) t("In this chat", "当前会话") else t("Latest task", "最近任务"))
            if (title.isBlank()) SkillTitle(status)
            else {
                Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                SkillNote(status)
            }
            if (current.optString("status") == "Provider failed" && current.optString("failure").isNotBlank())
                Text(current.getString("failure"),color=MaterialTheme.colorScheme.error)
        }
        Button({ host.skills.composeInChat() }, Modifier.fillMaxWidth().heightIn(min=48.dp)) {
            Text(t("Return to chat","返回会话"))
        }
        Column {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().clickable(role=Role.Button) { host.skills.showConnection() }
                .heightIn(min=56.dp).padding(vertical=10.dp), verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                SkillIcon(host.skills.artwork("connection","icon"),"Connection",Modifier.size(24.dp))
                Column(Modifier.weight(1f)) {
                    Text(t("Connection","模型连接"), style=MaterialTheme.typography.titleMedium)
                    Text(if (configured) t("Configured","已配置") else t("Set up a model","设置模型"),
                        style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("›",style=MaterialTheme.typography.headlineSmall)
            }
            HorizontalDivider()
        }
        SkillNote("Codex   ·   "+t("Build ","构建 ")+code)
    }
}
