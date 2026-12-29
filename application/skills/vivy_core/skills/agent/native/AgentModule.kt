package app.vivy.android


import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import org.json.JSONObject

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
        SkillTitle(when {
            empty -> t("No tasks yet", "还没有任务")
            current.optBoolean("running") -> t("Current task", "当前任务")
            else -> t("Latest task", "最近任务")
        })
        if (!empty && seq > 0) key(thread, seq) {
            val title by produceState("") { value = host.skills.requestTitle(thread, seq) }
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleLarge,
                maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Column {
            if (!empty) SkillField(t("Status","状态"), status)
            SkillField(t("Connection","模型连接"), if(host.skills.connectionConfigured)t("Configured","已配置") else t("Not configured","未配置"))
        }
        Disclosure(t("Session details","会话信息")) {
            if(current.optInt("http")>0) Text("HTTP "+current.optInt("http")+" · "+current.optString("code"))
            SkillField(t("Runtime", "运行时"), "Codex")
            SkillField(t("Build", "版本"), code)
        }
    }
}
