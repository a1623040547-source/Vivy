package app.vivy.android

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.*
import app.vivy.android.PeerExchange.Stage
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** The scope lives only while the foreground Environment page owns this form. */
@Composable internal fun PeerNearby(host:Main,outgoing:PeerDraft.Note?,
    current:()->Boolean, save:(PeerDraft.Note)->String,
    release:(PeerDraft.Note)->Boolean, complete:(PeerDraft.Note,Stage)->Unit, done:(String)->Unit) {
    val receive=outgoing==null
    val owner=remember {host.permissionWindow()}
    val page=remember {host.pages.top}
    val wifi=remember {PeerWifi(host.applicationContext)}
    var state by remember {mutableStateOf(Stage.STARTING)}
    var detail by remember {mutableStateOf("")}
    var active by remember { mutableStateOf(true) }
    val answer=remember { Channel<Boolean>(1) }
    var job by remember {mutableStateOf<Job?>(null)}
    fun authorized()=active && owner!=null && owner===host.permissionWindow() &&
        owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && current()
    fun stop(){
        active=false
        job?.cancel()
        wifi.close()
        detail=""
        state=if(state==Stage.RELEASED) Stage.UNKNOWN else Stage.CLOSED
    }
    DisposableEffect(owner){
        val observer=LifecycleEventObserver { _, event -> if(event==Lifecycle.Event.ON_PAUSE && active) stop() }
        owner?.lifecycle?.addObserver(observer)
        onDispose {owner?.lifecycle?.removeObserver(observer);if(active)stop()}
    }
    LaunchedEffect(page?.active) { if(page?.active!=true && active)stop() }
    LaunchedEffect(Unit) { delay(120000);if(active)stop() }
    LaunchedEffect(Unit) {
        job=coroutineContext[Job]
        suspend fun show(next:Stage,text:String)=withContext(Dispatchers.Main.immediate) {
            check(authorized())
            if(next==Stage.RELEASED) check(release(requireNotNull(outgoing)))
            state=next
            detail=text
        }
        try {
            check(authorized())
            val result=withContext(Dispatchers.IO) {
                val raw=if(receive) wifi.receive{show(Stage.LISTENING,it)} else wifi.send {
                    show(Stage.FOUND,it)
                    answer.receive()
                }
                show(Stage.STARTING,"")
                val link=PeerIdentity.connect(raw,!receive)
                PeerExchange.run(link,outgoing,::show,{answer.receive()}) { draft ->
                    withContext(Dispatchers.Main.immediate) {
                        if(authorized()) save(draft) else "blocked"
                    }
                }
            }
            active=false
            if(outgoing!=null) complete(outgoing,result)
            state=result
            detail=""
            if(receive && result==Stage.SAVED && current())host.skills.composeInChat()
        } catch(e:Exception) {
            if(active) {
                active=false
                detail=""
                state=if(state==Stage.RELEASED) Stage.UNKNOWN else Stage.CLOSED
            }
        } finally {wifi.close()}
    }
    fun decide(value:Boolean) {
        if(active && state in setOf(Stage.COMPARE,Stage.PREVIEW,Stage.FOUND) && answer.trySend(value).isSuccess){
            state=Stage.WAITING
            detail=""
        }
    }
    val preview=if(state==Stage.PREVIEW) PeerDraft.parse(detail) else null
    SkillNote(when(state) {
        Stage.STARTING -> host.getString(R.string.vi_peer_connecting)
        Stage.LISTENING -> host.getString(R.string.vi_peer_sender)
        Stage.FOUND -> host.getString(R.string.vi_peer_recipient)
        Stage.COMPARE -> host.getString(R.string.vi_peer_compare)
        Stage.WAITING -> host.getString(R.string.vi_peer_waiting)
        Stage.PREVIEW -> when {
            preview?.request()==true -> host.getString(R.string.vi_peer_review_request,preview.id().take(8))
            preview?.result()==true -> host.getString(R.string.vi_peer_review_result,preview.replyTo().take(8))
            else -> host.getString(R.string.vi_peer_review_draft)
        }
        Stage.RELEASED -> host.getString(R.string.vi_peer_authorized)
        Stage.SAVED -> host.getString(R.string.vi_peer_saved)
        Stage.DUPLICATE -> host.getString(R.string.vi_peer_imported)
        Stage.BLOCKED -> host.getString(R.string.vi_peer_rejected)
        Stage.CLOSED -> host.getString(R.string.vi_peer_closed_retry)
        Stage.UNKNOWN -> host.getString(R.string.vi_peer_uncertain)
    })
    if(detail.isNotEmpty() && state!=Stage.FOUND) Text(preview?.text() ?: detail,style=MaterialTheme.typography.titleMedium)
    when(state) {
        Stage.FOUND -> {
            Button({decide(true)}) {Text(detail)}
            TextButton({decide(false)}) {Text(host.getString(R.string.vi_peer_another))}
        }
        Stage.COMPARE -> Button({decide(true)}) {Text(host.getString(R.string.vi_peer_match))}
        Stage.PREVIEW -> Button({decide(true)}) {Text(host.getString(R.string.vi_peer_add))}
        else -> Unit
    }
    if(!active) TextButton({done("")}) {Text(host.getString(R.string.vi_peer_back))}
    else if(state!=Stage.RELEASED) {
        TextButton({
            val revoke=!receive
            stop()
            done(if(revoke)host.getString(R.string.vi_peer_revoked)
                 else host.getString(R.string.vi_peer_closed))
        }) {Text(if(receive)host.getString(R.string.vi_workspace_cancel) else host.getString(R.string.vi_peer_revoke))}
    }
}
