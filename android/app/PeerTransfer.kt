package app.vivy.android

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A foreground transfer between people. The share sheet cannot attest a recipient. */
@Composable internal fun PeerTransfer(host:Main, target:JSONObject, zh:Boolean) {
    fun t(en:String,cn:String)=if(zh) cn else en
    val thread=host.thread
    val path=target.getString("path")
    val screen=host.live ?: return
    val count=host.sessions.count()
    val task=host.task?.optString("taskId").orEmpty()
    val page=host.pages.top ?: return
    val title by produceState<String?>(null,thread,count) {
        value=withContext(host.workspace.asCoroutineDispatcher()) { host.sessions.titleForChat(thread) }
    }
    fun current()=page.isShowing && host.visible() && screen.current() && !screen.trial &&
        thread==host.thread && host.sessions.count()==count && task==host.task?.optString("taskId").orEmpty() &&
        path==WorkspacePath.resolve(host.space.currentProject()).path
    key(screen,thread,path,count,task) {
        var body by remember { mutableStateOf("") }
        val outgoing=remember(body) { body.takeIf { it.length<=400 }?.trim()?.takeIf(PeerDraft::valid)?.let(PeerDraft::create) }
        var incoming by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf("") }
        var nearby by remember { mutableStateOf(false) }
        fun save(note:PeerDraft.Note)=runCatching {
            if(current()) host.sessions.importPeerDraft(thread,path,count,note) else "blocked"
        }.getOrDefault("blocked")
        if(!nearby) Row {
            FilterChip(!incoming,{ incoming=false;status="" },{ Text(t("Share","发送")) })
            Spacer(Modifier.width(8.dp))
            FilterChip(incoming,{ incoming=true;status="" },{ Text(t("Receive","接收")) })
        }
        if(incoming) {
            SkillField(t("Chat","会话"),title?.ifEmpty { t("New chat","新会话") } ?: "…")
            SkillField(t("Project","工程"),target.getString("projectName")+
                target.optString("distinguish").let { if(it.isEmpty()) "" else " · $it" })
        }
        if(nearby) {
            PeerNearby(host,zh,if(incoming)null else requireNotNull(outgoing),::current,::save) {
                status=it
                nearby=false
            }
            return@key
        }
        if(incoming) {
            var duplicate by remember { mutableStateOf(false) }
            OutlinedButton(enabled=title!=null,onClick={nearby=true;status=""}) {
                Text(t("Allow nearby","允许附近传入"))
            }
            var wire by remember { mutableStateOf("") }
            OutlinedTextField(wire,{ if(wire!=it){duplicate=false;wire=it.take(500);status=""} },Modifier.fillMaxWidth(),
                label={ Text(t("Paste the full shared message","粘贴分享的文字")) },maxLines=4)
            val note=PeerDraft.parse(wire)
            if(note!=null) {
                SkillNote(t("Unverified sender. Review this draft before sending.",
                    "来源未经验证。请核对内容后再放入当前会话，只有你发送后才会执行。"))
                Text(note.text())
                Button(onClick={
                    status=when(save(note)) {
                        "saved" -> { host.skills.composeInChat(); "" }
                        "duplicate" -> { duplicate=true; t("This draft was already imported on this device.","这台设备已接收过此草稿。") }
                        else -> t("Use an idle chat with an empty composer. Check the project and try again.",
                            "请确认工程，选择空闲且输入框为空的会话后重试。")
                    }
                },enabled=title!=null && !duplicate) { Text(t("Add to composer","放入输入框")) }
            } else if(wire.isNotEmpty()) SkillNote(t("Paste the full Vivy draft including its ID.","请粘贴含编号的完整 Vivy 草稿。"))
        } else {
            SkillNote(t("Leave out private details. On the other device, choose Receive and allow nearby or paste the shared message.",
                "请勿填写隐私信息。在另一台设备选择“接收”，允许附近传入或粘贴完整消息。"))
            OutlinedTextField(body,{ body=it.take(401);status="" },Modifier.fillMaxWidth(),
                label={Text(t("Task summary · up to 400 characters","任务摘要 · 最多 400 字符"))},singleLine=true)
            if(body.isNotEmpty() && outgoing==null) SkillNote(t("Use one short line of plain text.","请使用一行简短的纯文本。"))
            val note=outgoing
            OutlinedButton(enabled=note!=null && title!=null,onClick={nearby=true;status=""}) {
                Text(t("Find nearby","查找附近设备"))
            }
            OutlinedButton(enabled=note!=null && title!=null,onClick={
                status=runCatching {
                    check(current())
                    val share=Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT,requireNotNull(note).wire())
                    requireNotNull(host.permissionWindow()).startActivity(Intent.createChooser(share,null))
                    t("Delivery unconfirmed.","已打开分享面板，无法确认是否送达。")
                }.getOrElse { t("Could not open sharing. Check the current chat.","无法打开分享，请检查当前会话。") }
            }) { Text(t("Choose app…","选择应用…")) }
        }
        if(status.isNotEmpty()) SkillNote(status)
    }
}
