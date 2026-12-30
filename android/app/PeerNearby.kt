package app.vivy.android

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.*
import app.vivy.android.PeerExchange.Stage
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** The scope lives only while the foreground Environment page owns this form. */
@Composable internal fun PeerNearby(host:Main,zh:Boolean,outgoing:PeerDraft.Note?,
    current:()->Boolean, save:(PeerDraft.Note)->String, done:(String)->Unit) {
    fun t(en:String,cn:String)=if(zh) cn else en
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
    SkillNote(when(state) {
        Stage.STARTING -> t("Connecting over Wi-Fi…","正在通过无线局域网连接…")
        Stage.LISTENING -> t("On the sending device choose this name within two minutes.","请在两分钟内从发送端选择此名称。")
        Stage.FOUND -> t("Choose the name shown on the receiving device.","请选择接收设备显示的名称。")
        Stage.COMPARE -> t("Check every group on both screens. Allow only if they match. The recipient can see the text once you both agree.",
            "请逐组比对两边屏幕。完全相同才允许。双方确认后，对方即可看到文字。")
        Stage.WAITING -> t("Waiting for the other device…","等待另一台设备…")
        Stage.PREVIEW -> t("Review the draft. Adding it will not send it.","请核对草稿。放入输入框不会自动发送。")
        Stage.RELEASED -> t("Save authorized. Waiting for confirmation…","已允许保存，正在等待确认…")
        Stage.SAVED -> t("The recipient reports saving the draft. It cannot be recalled.","接收端已报告保存，无法追回。")
        Stage.DUPLICATE -> t("This draft was already imported.","这份草稿已接收过。")
        Stage.BLOCKED -> t("Not added. Use an idle chat with an empty composer.","未添加。请使用空闲且输入框为空的会话。")
        Stage.CLOSED -> t("Connection closed. To retry, keep both devices on the same Wi-Fi with this page open.","连接已关闭。重试时请保持两台设备在同一无线局域网并打开此页。")
        Stage.UNKNOWN -> t("Save unconfirmed. A saved copy cannot be recalled.","保存结果未知，已保存的副本无法追回。")
    })
    if(detail.isNotEmpty() && state!=Stage.FOUND) Text(detail,style=MaterialTheme.typography.titleMedium)
    when(state) {
        Stage.FOUND -> {
            Button({decide(true)}) {Text(detail)}
            TextButton({decide(false)}) {Text(t("Look for another","查找其他设备"))}
        }
        Stage.COMPARE -> Button({decide(true)}) {Text(t("Match and allow","一致并允许"))}
        Stage.PREVIEW -> Button({decide(true)}) {Text(t("Add to composer","放入输入框"))}
        else -> Unit
    }
    if(!active) TextButton({done("")}) {Text(t("Back","返回"))}
    else if(state!=Stage.RELEASED) {
        TextButton({
            val revoke=!receive
            stop()
            done(if(revoke)t("Access closed. Previously viewed text cannot be recalled.","已关闭授权，已查看的文字无法追回。")
                 else t("Connection closed.","连接已关闭。"))
        }) {Text(if(receive)t("Cancel","取消") else t("Revoke","撤销授权"))}
    }
}
