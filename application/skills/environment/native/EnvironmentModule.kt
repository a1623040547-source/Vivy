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

internal class EnvironmentModule : SkillModule, SkillPages {
    override val id = "environment"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("environment")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, hasDraft:Boolean, startChat:()->Unit, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val target=skillTarget(host) ?: return
        val path=runCatching { WorkspacePath.resolve(target.getString("path")) }.getOrNull()
        if(path==null || target.optBoolean("unavailable")) {
            Text(t("Workspace unavailable","工作区不可用"))
            return
        }
        Text(t("Project in this chat","这次改动的项目"))
        SkillTitle(target.optString("projectName"))
        if(target.has("distinguish")) Text(target.getString("distinguish"))
        Text(t("Switch projects using the title in chat.","要改其他项目？点会话顶部的项目名切换。"))
        Column {
            if(!path.host()) SkillField(t("Source","项目来源"), when {
                path.local() -> t("Local app","本机项目")
                else -> t("Shared app","共享项目")
            })
            if(path.root.isNotEmpty()) SkillField(t("Folder","工作目录"),target.optString("name"))
            SkillField(t("Chat access","会话权限"),if(host.skills.fullAccess)t("Full access","完全访问") else t("Limited","受限"))
        }
        Disclosure(t("Directory and revision","查看目录与修订")) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(target.optString("path"))
                    Text(t("Revision","修订"),style=MaterialTheme.typography.labelLarge)
                    Text(target.optString("revision"),style=MaterialTheme.typography.bodySmall)
                }
            }
        }
        androidx.compose.material3.TextButton(onClick=startChat,modifier=Modifier.fillMaxWidth()) {
            Text(if(hasDraft)t("Continue draft","继续草稿") else t("Use in chat","在会话里使用"),
                modifier=Modifier.weight(1f),color=Color(0xff17191c))
            Text("→",color=Color(0xff17191c))
        }
    }
}
