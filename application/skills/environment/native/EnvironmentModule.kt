package app.vivy.android


import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class EnvironmentModule : MessageProvider, SkillPages {
    override val types=setOf("revision")
    @Composable override fun linked(context:MessageRenderContext,text:String):MessageContent? {
        val card=revisionFor(context.screen,context.seq,text) ?: return null
        return MessageContent(id,"revision",card.getString("id"),"",card.toString())
    }
    override fun replacesText(message:MessageContent,text:String)=text.length<=40 && text==JSONObject(message.reference).optString("title")
    @Composable override fun Render(message:MessageContent,context:MessageRenderContext) {
        PreviewCard(context.screen,JSONObject(message.reference),context.zh)
    }
    override val id = "environment"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("environment")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val target=skillTarget(host) ?: return
        val path=runCatching { WorkspacePath.resolve(target.getString("path")) }.getOrNull()
        if(path==null || target.optBoolean("unavailable")) {
            Text(t("Workspace unavailable","工作区不可用"))
            return
        }
        SkillNote(t("Project in this chat","当前会话的工作项目"))
        Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            SkillIcon(host.skills.artwork(id,"icon"),"Folder",Modifier.size(28.dp))
            SkillTitle(target.optString("projectName"))
        }
        if(target.has("distinguish")) SkillNote(target.getString("distinguish"))
        Column {
            if(!path.host()) SkillField(t("Source","项目来源"), when {
                path.local() -> t("Local app","本机项目")
                else -> t("Shared app","共享项目")
            })
            if(path.root.isNotEmpty()) SkillField(t("Folder","工作目录"),target.optString("name"))
            SkillField(t("Chat access","会话权限"),if(host.skills.fullAccess)t("Full access","完全访问") else t("Limited","受限"))
        }
        Disclosure(t("Directory and revision","目录与修订")) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(target.optString("path"))
                    Text(t("Revision","修订"),style=MaterialTheme.typography.labelLarge)
                    Text(target.optString("revision"),style=MaterialTheme.typography.bodySmall)
                }
            }
        }
        SkillNote(t("To switch projects, tap the project name at the top of the chat.","切换项目时，点会话顶部的项目名。"))
    }
}
