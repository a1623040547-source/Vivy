package app.vivy.android


import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class EnvironmentModule : SkillModule, SkillPages {
    override val id = "environment"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("environment")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val target=skillTarget(host) ?: return
        val path=runCatching { WorkspacePath.resolve(target.getString("path")) }.getOrNull()
        if(path==null || target.optBoolean("unavailable")) {
            SkillTitle(t("Workspace unavailable","工作区不可用"))
            SkillNote(t("Choose a project at the top of the chat.", "请在会话顶部选择工程。"))
            TextButton({ host.skills.composeInChat() }) { Text(t("Return to chat","返回会话")) }
            return
        }
        SkillNote(t("Project in this chat","当前会话的工作项目"))
        Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            SkillIcon(host.skills.artwork(id,"icon"),"Folder",Modifier.size(28.dp))
            SkillTitle(target.optString("projectName"))
        }
        if(target.has("distinguish")) SkillNote(target.getString("distinguish"))
        SkillNote(when {
            path.host() -> t("Edits in this chat target Vivy’s own source code.", "在这个会话中提出的修改会应用到 Vivy 自身源码。")
            path.local() -> t("Edits in this chat target this app’s local source code.", "这个会话默认修改此应用的本机源码。")
            else -> t("Edits in this chat target this shared project’s source code.", "这个会话默认修改此共享工程的源码。")
        })
        Column {
            if(!path.host()) SkillField(t("Source","项目来源"), when {
                path.local() -> t("Local app","本机项目")
                else -> t("Shared app","共享项目")
            })
            if(path.root.isNotEmpty()) SkillField(t("Folder","工作目录"),target.optString("name"))
            SkillField(t("Chat access","会话权限"),if(host.skills.fullAccess)t("Full access","完全访问") else t("Limited","受限"))
        }
        val devices=t("Devices","设备")
        Column {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().clickable(role=Role.Button) {
                host.pages.open(devices,privateInput=true) {
                    val selected=skillTarget(host)
                    if(selected!=null){
                        if(selected.optBoolean("unavailable") || selected.optString("id")!=target.optString("id"))
                            SkillNote(t("Reopen the current project.","请重新打开当前工程。"))
                        else PeerTransfer(host,selected,zh)
                    }
                }
            }.heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(devices,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                Glyph("arrow",MaterialTheme.colorScheme.onSurfaceVariant,Modifier.size(18.dp).rotate(-90f))
            }
        }
        DevicePermissions(host,zh)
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
        OutlinedButton({ host.skills.composeInChat() },Modifier.fillMaxWidth().heightIn(min=48.dp)) {
            Text(t("Return to chat","返回会话"))
        }
    }
}

@Composable private fun DevicePermissions(host: Main, zh: Boolean) {
    fun t(en: String, cn: String) = if (zh) cn else en
    val view = androidx.compose.ui.platform.LocalView.current
    var generation by remember { mutableIntStateOf(0) }
    DisposableEffect(view) {
        val observer = view.viewTreeObserver
        val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { if (it) generation++ }
        observer.addOnWindowFocusChangeListener(listener)
        onDispose { if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener) }
    }
    val access by produceState<Pair<String,String>?>(null,host,generation) {
        value = host.skills.deviceAccess()
    }
    val unknown = if (access == null) t("Checking…","检查中…") else t("Unavailable","暂不可用")
    val denied = t("Not granted","未授权")
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        HorizontalDivider()
        Text(t("Android permissions","Android 权限"),Modifier.padding(top=12.dp),
            style=MaterialTheme.typography.titleMedium)
        SkillNote(t("Chat access doesn’t grant phone permissions.","会话访问范围不改变手机的授权。"))
        SkillField(t("Location","位置"),when(access?.first) {
            "permission" -> denied
            "location_disabled" -> t("Location off","定位已关闭")
            "fine" -> t("Precise allowed","允许精确位置")
            "approximate" -> t("Approximate allowed","允许大致位置")
            "no_eligible_provider" -> t("No provider","无可用来源")
            else -> unknown
        })
        SkillField(t("Task notifications","任务通知"),when(access?.second) {
            "available" -> t("Allowed","已允许")
            "permission_required" -> denied
            "unavailable" -> t("Off","已关闭")
            else -> unknown
        })
    }
}
