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
// Environment modules bundled with older workspaces still pass the locale flag.
@Suppress("UNUSED_PARAMETER")
@Composable internal fun PeerTransfer(host:Main, target:JSONObject, zh:Boolean) {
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
        val slot=PeerDraft.slot(thread,path)
        var link by remember { mutableStateOf(host.versions.get(slot,"")) }
        var linked by remember { mutableStateOf(false) }
        fun change(expected:String,next:String):Boolean {
            if(!current() || !host.sessions.changePeerLink(thread,path,expected,next)) return false
            link=next
            return true
        }
        val plain=remember(body) { body.takeIf { it.length<=400 }?.trim()?.takeIf(PeerDraft::valid)?.let(PeerDraft::create) }
        val outgoing=remember(plain,linked,link) {
            if(!linked) plain else plain?.let {
                it.linked(link.removePrefix("reply:"))
            }
        }
        var incoming by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf("") }
        var nearby by remember { mutableStateOf(false) }
        fun save(note:PeerDraft.Note)=runCatching {
            if(current()) host.sessions.importPeerDraft(thread,path,count,note) else "blocked"
        }.getOrDefault("blocked")
        if(!nearby) Row {
            FilterChip(!incoming,{ incoming=false;status="" },{ Text(host.getString(R.string.vi_peer_share)) })
            Spacer(Modifier.width(8.dp))
            FilterChip(incoming,{ incoming=true;status="" },{ Text(host.getString(R.string.vi_peer_receive)) })
        }
        if(incoming) {
            SkillField(host.getString(R.string.vi_peer_chat),title?.ifEmpty { host.getString(R.string.vi_peer_new_chat) } ?: "…")
            SkillField(host.getString(R.string.vi_peer_project),target.getString("projectName")+
                target.optString("distinguish").let { if(it.isEmpty()) "" else " · $it" })
        }
        if(nearby) {
            PeerNearby(host,if(incoming)null else requireNotNull(outgoing),::current,::save,
                release={ note ->
                    when {
                        note.request() -> change("","wait:"+note.id())
                        note.result() -> host.versions.get(slot,"")=="reply:"+note.replyTo()
                        else -> true
                    }
                },
                complete={ note,stage ->
                    if(note.result() && stage==PeerExchange.Stage.SAVED)
                        change("reply:"+note.replyTo(),"")
                    if(note.request() && stage==PeerExchange.Stage.BLOCKED) change("wait:"+note.id(),"")
                }) {
                link=host.versions.get(slot,"")
                linked=false
                status=it
                nearby=false
            }
        } else if(incoming) {
            var duplicate by remember { mutableStateOf(false) }
            OutlinedButton(enabled=title!=null,onClick={nearby=true;status=""}) {
                Text(host.getString(R.string.vi_peer_nearby))
            }
            var wire by remember { mutableStateOf("") }
            OutlinedTextField(wire,{ if(wire!=it){duplicate=false;wire=it.take(500);status=""} },Modifier.fillMaxWidth(),
                label={ Text(host.getString(R.string.vi_peer_paste)) },maxLines=4)
            val note=PeerDraft.parse(wire)?.takeIf { it.replyTo()==null }
            if(note!=null) {
                SkillNote(host.getString(R.string.vi_peer_review))
                Text(note.text())
                Button(onClick={
                    status=when(save(note)) {
                        "saved" -> { host.skills.composeInChat(); "" }
                        "duplicate" -> { duplicate=true; host.getString(R.string.vi_peer_duplicate) }
                        else -> host.getString(R.string.vi_peer_idle)
                    }
                },enabled=title!=null && !duplicate) { Text(host.getString(R.string.vi_peer_add)) }
            } else if(wire.isNotEmpty()) SkillNote(host.getString(R.string.vi_peer_draft_format))
        } else {
            SkillNote(host.getString(R.string.vi_peer_private))
            OutlinedTextField(body,{ body=it.take(401);status="" },Modifier.fillMaxWidth(),
                label={Text(host.getString(R.string.vi_peer_summary))},singleLine=true)
            if(body.isNotEmpty() && outgoing==null) SkillNote(host.getString(R.string.vi_peer_short_text))
            if(!link.startsWith("wait:")) {
                FilterChip(linked,{linked=!linked;status=""},{
                    Text(host.getString(if(link.isEmpty()) R.string.vi_peer_request else R.string.vi_peer_result))
                })
            }
            if(link.isNotEmpty()) {
                SkillNote(host.getString(if(link.startsWith("wait:")) R.string.vi_peer_await else R.string.vi_peer_return,
                    link.substringAfter(':').take(8)))
                TextButton(onClick={if(change(link,"")) {linked=false;status=""}}) {
                    Text(host.getString(R.string.vi_peer_clear))
                }
            }
            val note=outgoing
            OutlinedButton(enabled=note!=null && title!=null,onClick={nearby=true;status=""}) {
                Text(host.getString(R.string.vi_peer_find))
            }
            if(!linked) OutlinedButton(enabled=note!=null && title!=null,onClick={
                status=runCatching {
                    check(current())
                    val share=Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT,requireNotNull(note).wire())
                    requireNotNull(host.permissionWindow()).startActivity(Intent.createChooser(share,null))
                    host.getString(R.string.vi_peer_unconfirmed)
                }.getOrElse { host.getString(R.string.vi_peer_share_error) }
            }) { Text(host.getString(R.string.vi_peer_choose)) }
        }
        if(status.isNotEmpty()) SkillNote(status)
    }
}
