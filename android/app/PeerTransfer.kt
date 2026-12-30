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
    val thread=remember { host.thread }
    val path=target.getString("path")
    val screen=host.live ?: return
    host.sessions.observe()
    val count=remember { host.sessions.count() }
    val task=remember { host.task?.optString("taskId").orEmpty() }
    val page=remember { host.pages.top } ?: return
    val project=target.optString("id")
    val observed=host.space.observe()
    val revision=remember { observed }
    val seq=remember { host.task?.let { TurnStore.seq(it) } ?: 0 }
    val prepared=remember {
        host.sessions.peerSummary?.takeIf { host.access.full() && host.agentScope==null &&
            host.recoveryThread==null && it.matches(thread,host.task,seq,target,revision,host.access.epoch()) &&
            host.versions.get(PeerDraft.slot(thread,path),"").isEmpty() }
    }
    fun summaryCurrent()=prepared==null || (host.access.full() && host.agentScope==null &&
        host.recoveryThread==null && prepared.matches(host.thread,host.task,seq,target,observed,host.access.epoch()) &&
        (!WorkspacePath.resolve(path).host() || target.optString("revision")==host.versions.id.toString()))
    fun sameSource()=summaryCurrent() && screen.current() && !screen.trial &&
        thread==host.thread && host.sessions.count()==count && task==host.task?.optString("taskId").orEmpty() &&
        revision==host.space.observe() && path==WorkspacePath.resolve(host.space.currentProject()).path &&
        seq==(host.task?.let { TurnStore.seq(it) } ?: 0)
    fun current()=page.isShowing && page.active && host.visible() && sameSource()
    key(screen,thread,path,project,revision) {
        val slot=PeerDraft.slot(thread,path)
        var link by remember { mutableStateOf(host.versions.get(slot,"")) }
        var linked by remember { mutableStateOf(link.startsWith("reply:")) }
        val source=remember {
            if(link.isEmpty() && thread==host.thread && !screen.trial && host.recoveryThread==null &&
                seq in 1..count) PeerSummary.source(host.task,thread,project) else ""
        }
        val context by produceState<Pair<String,String>?>(null) {
            value=withContext(host.workspace.asCoroutineDispatcher()) {
                runCatching {
                    host.sessions.titleForChat(thread) to PeerDraft.preview(host.sessions.peerText(thread,seq,source))
                }.getOrDefault("" to "")
            }
        }
        val ready=context
        val title=ready?.first.orEmpty()
        val fromAgent=prepared!=null && !ready?.second.isNullOrEmpty()
        val seed=if(fromAgent) requireNotNull(prepared).text else ready?.second.orEmpty()
        LaunchedEffect(ready) {
            if(ready!=null && prepared!=null && host.sessions.peerSummary===prepared)
                host.sessions.peerSummary=null
        }
        var body by remember(seed) { mutableStateOf(seed) }
        fun change(expected:String,next:String):Boolean {
            if(!current() || !host.sessions.changePeerLink(thread,path,expected,next)) return false
            link=next
            return true
        }
        val text=remember(body){PeerDraft.preview(body)}
        val plain=remember(text){text.takeIf(PeerDraft::valid)?.let(PeerDraft::create)}
        val outgoing=remember(plain,linked,link) {
            if(!linked) plain else plain?.let {
                if(link.startsWith("wait:")) null else it.linked(link.removePrefix("reply:"))
            }
        }
        var incoming by remember { mutableStateOf(link.startsWith("wait:")) }
        var status by remember { mutableStateOf("") }
        var nearby by remember { mutableStateOf(false) }
        var sending by remember { mutableStateOf<PeerDraft.Note?>(null) }
        fun save(note:PeerDraft.Note)=runCatching {
            if(current()) host.sessions.importPeerDraft(thread,path,count,note) else "blocked"
        }.getOrDefault("blocked")
        if(ready==null){
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if(!sameSource()) {
            SkillNote(host.getString(R.string.vi_peer_changed))
            if(prepared==null && thread==host.thread && screen.current() && !screen.trial && observed==revision && body.isNotEmpty())
                androidx.compose.foundation.text.selection.SelectionContainer { Text(body) }
        } else {
            if(!nearby) Row {
                FilterChip(!incoming,{ incoming=false;status="" },{ Text(host.getString(R.string.vi_peer_share)) })
                Spacer(Modifier.width(8.dp))
                FilterChip(incoming,{ incoming=true;status="" },{ Text(host.getString(R.string.vi_peer_receive)) })
            }
            if(!nearby || incoming) {
                SkillField(host.getString(R.string.vi_peer_chat),title.ifEmpty { host.getString(R.string.vi_peer_new_chat) })
                SkillField(host.getString(R.string.vi_peer_project),target.getString("projectName")+
                    target.optString("distinguish").let { if(it.isEmpty()) "" else " · $it" })
            }
            if(nearby) {
                PeerNearby(host,if(incoming)null else requireNotNull(sending),::current,::save,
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
                    linked=link.startsWith("reply:")
                    sending=null
                    status=it
                    nearby=false
                }
            } else if(incoming) {
                var duplicate by remember { mutableStateOf(false) }
                if(link.startsWith("wait:")) SkillNote(host.getString(R.string.vi_peer_await,link.substringAfter(':').take(8)))
                Button(onClick={if(current()){nearby=true;status=""}}) {
                    Text(host.getString(R.string.vi_peer_nearby))
                }
                Disclosure(host.getString(R.string.vi_peer_manual)) {
                    var wire by remember { mutableStateOf("") }
                    OutlinedTextField(wire,{ if(wire!=it){duplicate=false;wire=it;status=""} },Modifier.fillMaxWidth(),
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
                        },enabled=!duplicate) { Text(host.getString(R.string.vi_peer_add)) }
                    } else if(wire.isNotEmpty()) SkillNote(host.getString(R.string.vi_peer_draft_format))
                }
            } else {
                OutlinedTextField(body,{ body=it;status="" },Modifier.fillMaxWidth(),
                    label={Text(host.getString(when {
                        fromAgent -> R.string.vi_peer_prepared
                        seed.isEmpty() -> R.string.vi_peer_summary
                        else -> R.string.vi_peer_current
                    }))},
                    minLines=2,maxLines=7,isError=body.isNotBlank() && outgoing==null,
                    supportingText={ Text(if(body.isNotEmpty() && outgoing==null && text.length<=400)
                        host.getString(R.string.vi_peer_short_text) else "${text.length} / 400") })
                SkillNote(host.getString(R.string.vi_peer_private))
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
                Button(enabled=note!=null,onClick={if(current()){sending=note;nearby=true;status=""}}) {
                    Text(host.getString(R.string.vi_peer_find))
                }
                if(!linked) TextButton(enabled=note!=null,onClick={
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
}
