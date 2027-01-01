package app.vivy.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import android.icu.text.BreakIterator
import org.json.JSONObject

internal fun Modifier.control(s:ChatScreen, id:String): Modifier = composed {
    DisposableEffect(id) { onDispose { s.rendered.remove(id) } }
    this.onGloballyPositioned {
        if (it.size.width > 0 && it.size.height > 0) s.placed(id)
        else s.rendered.remove(id)
    }
        .semantics { testTag = id }
}

@Composable
internal fun Glyph(name:String, color:Color, modifier:Modifier = Modifier) {
    Canvas(modifier.size(24.dp)) {
        val u = size.width / 24f
        val w = 1.8f*u
        fun point(x:Int,y:Int) = Offset(x*u,y*u)
        fun line(x:Int,y:Int,a:Int,b:Int) = drawLine(color,point(x,y),point(a,b),w,StrokeCap.Round)
        fun box(x:Int,y:Int,width:Int,height:Int,fill:Boolean=false) =
            drawRoundRect(color,point(x,y),Size(width*u,height*u),CornerRadius(3*u),
                style=if(fill) androidx.compose.ui.graphics.drawscope.Fill else Stroke(w))
        when(name) {
            "video" -> {
                box(2,6,13,12)
                line(15,10,22,6);line(22,6,22,18);line(22,18,15,14)
            }
            "audio" -> {
                for ((x,h) in listOf(2 to 2,7 to 6,12 to 10,17 to 6,22 to 2))line(x,12-h,x,12+h)
            }
            "schedule" -> {
                drawCircle(color,9*u,point(12,12),style=Stroke(w))
                line(12,7,12,12);line(12,12,16,14)
            }
            "standby" -> {
                drawArc(color,-62f,304f,false,point(3,4),Size(18*u,18*u),style=Stroke(w,cap=StrokeCap.Round))
                line(12,2,12,11)
            }
            "adjust" -> {
                for ((x,y) in listOf(9 to 5,15 to 12,9 to 19)) {
                    line(3,y,x-3,y);line(x,y-2,x,y+2);line(x+3,y,21,y)
                }
            }
            "copy" -> {
                box(8,8,13,13)
                line(4,15,3,15); line(3,15,3,3); line(3,3,15,3); line(15,3,15,4)
            }
            "save" -> {
                line(12,3,12,15); line(7,10,12,15); line(12,15,17,10)
                line(4,16,4,20); line(4,20,20,20); line(20,20,20,16)
            }
            "share" -> {
                line(7,11,16,6);line(7,13,16,18)
                for (p in listOf(point(5,12),point(18,5),point(18,19))) drawCircle(color,3*u,p)
            }
            "edit" -> {line(4,16,16,4);line(16,4,20,8);line(20,8,8,20);line(8,20,3,21);line(3,21,4,16)}
            "prev" -> {line(14,5,7,12);line(7,12,14,19)}
            "access" -> {
                val shield = Path().apply {
                    moveTo(12*u,2*u)
                    lineTo(21*u,6*u)
                    quadraticTo(21*u,18*u,12*u,22*u)
                    quadraticTo(3*u,18*u,3*u,6*u)
                    close()
                }
                drawPath(shield,color,style=Stroke(w,join=StrokeJoin.Round))
                line(8,12,11,15); line(11,15,16,9)
            }
            "skills" -> {
                for (x in listOf(3, 14)) for (y in listOf(3, 14)) {
                    if (x == 14 && y == 3) {
                        line(14,6,21,6); line(17,3,17,10)
                    } else {
                        line(x,y,x+7,y); line(x+7,y,x+7,y+7)
                        line(x+7,y+7,x,y+7); line(x,y+7,x,y)
                    }
                }
            }
            "layers" -> {
                line(2,8,12,3); line(12,3,22,8); line(22,8,12,13); line(12,13,2,8)
                line(2,12,12,17); line(12,17,22,12)
                line(2,16,12,21); line(12,21,22,16)
            }
            "pin" -> {
                line(7,4,17,4);line(9,4,8,11);line(15,4,16,11)
                line(8,11,5,15);line(16,11,19,15);line(5,15,19,15);line(12,15,12,21)
            }
            "sidebar" -> { box(3,3,18,18);line(9,3,9,21) }
            "plan" -> {
                for (y in listOf(7,16)) {
                    line(3,y,5,y+2);line(5,y+2,9,y-2);line(13,y,21,y)
                }
            }
            "queue" -> {
                for (y in listOf(5,12,19)) { line(9,y,21,y);drawCircle(color,1.4f*u,point(4,y)) }
            }
            "steer" -> { line(4,4,4,14);line(4,14,20,14);line(14,8,20,14);line(14,20,20,14) }
            "check" -> { line(4,12,10,18);line(10,18,21,6) }
            "folder" -> {
                val path=Path().apply {
                    moveTo(2*u,18*u);lineTo(2*u,6*u);quadraticTo(2*u,4*u,4*u,4*u)
                    lineTo(9*u,4*u);lineTo(12*u,7*u);lineTo(19*u,7*u)
                    quadraticTo(21*u,7*u,21*u,9*u);lineTo(21*u,11*u)
                    moveTo(4*u,20*u);lineTo(7*u,11*u);lineTo(22*u,11*u)
                    lineTo(19*u,20*u);lineTo(4*u,20*u);quadraticTo(2*u,20*u,2*u,18*u)
                }
                drawPath(path,color,style=Stroke(w,join=StrokeJoin.Round))
            }
            "latest" -> {
                line(12,4,12,16)
                line(6,10,12,16); line(12,16,18,10)
                line(5,20,19,20)
            }
            "arrow" -> { line(6,9,12,15); line(12,15,18,9) }
            "add" -> { line(4,12,20,12); line(12,4,12,20) }
            "search" -> {
                drawCircle(color,7*u,point(10,10),style=Stroke(w))
                line(15,15,21,21)
            }
            "options" -> for (x in listOf(4,12,20)) drawCircle(color,1.55f*u,point(x,12))
            "delete" -> {
                line(3,6,21,6); line(9,3,15,3)
                line(5,6,6,21); line(6,21,18,21); line(18,21,19,6)
                line(10,10,10,17); line(14,10,14,17)
            }
            "camera" -> {
                box(2,6,20,14)
                line(8,6,10,3); line(10,3,14,3); line(14,3,16,6)
                drawCircle(color,4*u,point(12,13),style=Stroke(w))
            }
            "photo" -> {
                box(2,3,20,18)
                drawCircle(color,1.7f*u,point(8,9))
                line(3,18,9,12); line(9,12,13,16)
                line(12,15,17,10); line(17,10,22,15)
            }
            "file" -> {
                val path=Path().apply {
                    moveTo(14*u,2*u); lineTo(6*u,2*u); quadraticTo(4*u,2*u,4*u,4*u)
                    lineTo(4*u,20*u); quadraticTo(4*u,22*u,6*u,22*u)
                    lineTo(18*u,22*u); quadraticTo(20*u,22*u,20*u,20*u)
                    lineTo(20*u,8*u); close()
                }
                drawPath(path,color,style=Stroke(w,join=StrokeJoin.Round))
                line(14,2,14,8); line(14,8,20,8)
                line(8,13,16,13); line(8,17,13,17)
            }
            "new" -> {
                val path=Path().apply {
                    moveTo(13*u,4*u); lineTo(6*u,4*u); quadraticTo(3*u,4*u,3*u,7*u)
                    lineTo(3*u,17*u); quadraticTo(3*u,20*u,6*u,20*u)
                    lineTo(17*u,20*u); quadraticTo(20*u,20*u,20*u,17*u); lineTo(20*u,11*u)
                }
                drawPath(path,color,style=Stroke(w,cap=StrokeCap.Round))
                line(10,12,19,3); line(19,3,21,5); line(21,5,12,14); line(10,12,9,15); line(9,15,12,14)
            }
            "send" -> { line(12,5,12,19); line(5,12,12,5); line(19,12,12,5) }
            "stop" -> box(6,6,12,12,true)
            "close" -> { line(6,6,18,18); line(18,6,6,18) }
            "connection" -> {
                line(8,2,8,8);line(16,2,16,8)
                val path=Path().apply {
                    moveTo(5*u,8*u);lineTo(19*u,8*u);lineTo(19*u,12*u)
                    cubicTo(19*u,20*u,5*u,20*u,5*u,12*u);close()
                }
                drawPath(path,color,style=Stroke(w,join=StrokeJoin.Round));line(12,18,12,22)
            }
            else -> { line(5,12,19,12);line(13,6,19,12);line(13,18,19,12) }
        }
    }
}
internal fun ChatScreen.click(id:String, value:String="") {
    try { action(id,value) } catch(error:Exception) {
        if (trial && !interactivePreview) throw error
        if (interactivePreview) previewRestriction()
        else host.message("This action isn’t available")
    }
}

@Composable
internal fun ConversationUI(s:ChatScreen) {
    val spec=s.spec
    val paper=Color(spec.paper)
    val ink=Color(spec.ink)
    val focus=LocalFocusManager.current
    val panel=spec.panels.firstOrNull { it.id==s.bindings.optString("panel") }
    if (!s.trial || s.interactivePreview) BackHandler(enabled=panel!=null) { s.close() }
    LaunchedEffect(panel) { if (panel!=null) focus.clearFocus() }
    MaterialTheme(colorScheme=lightColorScheme(
        surface=paper, background=paper, onSurface=ink, onBackground=ink, primary=Color(spec.accent),
        surfaceContainer=paper, onSurfaceVariant=ink.copy(alpha=.68f))) {
        Surface(Modifier.fillMaxSize(), color=paper, contentColor=ink) {
            MediaViewerHost(s) {
                ChatNavigation(s, panel!=null) { openSidebar ->
                    Box(Modifier.fillMaxSize()) {
                        ChatBody(s, openSidebar)
                        if(panel!=null) Panel(s,panel)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBody(s: ChatScreen, openSidebar: () -> Unit) {
    val spec = s.spec
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    val hasPending = !s.trial && s.host.attachments.hasPending()
    val extensions = rememberTextExtensions(s, zh)
    var offerLatest by remember(s, s.readingVisit) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 380.dp
        val strips = listOf(spec.top,spec.bottom).count { it.isNotEmpty() }
        val extraRows = (if (hasPending || (!s.trial && s.host.attachments.selecting())) 1 else 0) + (if (spec.composerAbove.isEmpty()) 0 else 1)
        val free = (maxHeight - (if (compact) 150.dp else 228.dp)).coerceAtLeast(0.dp)
        val share = free / (strips + extraRows).coerceAtLeast(1)
        val extraLimit = share.coerceAtMost(78.dp) * extraRows
        val stripLimit = ((free - extraLimit) / strips.coerceAtLeast(1)).coerceAtMost(218.dp)
        Column(Modifier.fillMaxSize()) {
            Toolbar(s, zh, offerLatest, openSidebar)
            if (!s.trial) s.host.pages.CalendarReturn(s.view, Color(spec.ink))
            Strip(s,spec.top,"top",stripLimit)
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
                if (s.messages.length()==0 && s.arriving.isNotEmpty() && s.current()) {
                    Column(Modifier.fillMaxSize().padding(horizontal=spec.gutter.dp,vertical=18.dp),
                        horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.spacedBy(7.dp)) {
                        if(s.origin.isNotEmpty()) ChatDestination(s.host,s.origin,original=true)
                        UserBubble(s.arriving,spec)
                    }
                } else if (s.messages.length()==0 && (s.trial || !s.working)) {
                    Column(Modifier.control(s,"home").verticalScroll(rememberScrollState())
                        .padding(horizontal=spec.gutter.dp,vertical=14.dp),
                        horizontalAlignment=Alignment.CenterHorizontally,
                        verticalArrangement=Arrangement.spacedBy(18.dp)) {
                        for (id in spec.home) if(id=="welcome") {
                            val greeting = if (zh && spec.welcome == "What’s on your mind?") "想聊些什么？"
                                else spec.welcome
                            Text(greeting, Modifier.control(s, id), fontSize=24.sp,
                                letterSpacing=(-.6).sp, lineHeight=34.sp, textAlign=TextAlign.Center,
                                fontWeight=FontWeight.SemiBold)
                        } else Component(s,id)
                    }
                } else if (s.restoreFailed) {
                    Box(Modifier.fillMaxSize(), contentAlignment=Alignment.Center) {
                        Column(horizontalAlignment=Alignment.CenterHorizontally) {
                            TextButton({ s.failedPivot?.let { s.loadPage(it,initial=true) } }) {
                                Text(if(zh) "重试加载上次阅读的位置" else "Retry loading saved position")
                            }
                            TextButton(s::goToLatest) {
                                Text(stringResource(R.string.vi_chat_latest))
                            }
                        }
                    }
                } else if (s.historyReady) key(s.readingVisit) { Thread(s, extensions) { offerLatest = it } }
                // Cover the outgoing transcript while the drawer slides away. Keep
                // its reading anchor mounted in case the gesture is cancelled.
                if (s.switchingChat || !s.historyReady) {
                    Box(Modifier.fillMaxSize().background(Color(spec.paper)),contentAlignment=Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp),color=Color(spec.ink),strokeWidth=2.dp)
                    }
                }
            }
            Strip(s,spec.bottom,"bottom",stripLimit)
            EditingStrip(s, zh)
            if (extensions.result(0) != null) Box(Modifier.padding(horizontal = 12.dp)) {
                TextExtensionResult(extensions, 0, s.draft)
            }
            if (!s.trial && !s.working) s.host.buildTip.Status(Color(spec.ink))
            if(!s.trial) QueuedMessages(s,(this@BoxWithConstraints.maxHeight*.38f).coerceAtLeast(52.dp))
            Composer(s,compact,extraLimit,hasPending,extensions,zh)
        }
    }
}

@Composable
private fun Toolbar(s: ChatScreen, zh: Boolean, offerLatest: Boolean, openSidebar: () -> Unit) {
    val ink = Color(s.spec.ink)
    val focus = LocalFocusManager.current
    val panel = remember(s) { if (s.trial) null else WorkspacePanel(s.host) }
    var choosing by remember(s) { mutableStateOf(false) }
    val (name, directory) = panel?.currentTitle(s.spec.title,s.arrivingName) ?: (s.spec.title to "")
    val title = if (directory.isEmpty()) name else "$name · $directory"
    val sidebarLabel = stringResource(R.string.vi_chat_sidebar)
    val workspaceLabel = stringResource(R.string.vi_chat_workspace, title)
    val newLabel = stringResource(R.string.vi_chat_new)
    Row(Modifier.fillMaxWidth().heightIn(min=58.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        for (slot in s.spec.header) when (slot) {
            "sidebar" -> IconButton(
                onClick = { if (s.interactivePreview) s.previewRestriction() else openSidebar() },
                modifier = Modifier.control(s, "@sidebar").semantics {
                    contentDescription = sidebarLabel
                }
            ) { Glyph("sidebar", ink) }
            "title" -> Box(Modifier.weight(1f)) {
                if (choosing) panel?.Choose { choosing = false }
                Row(Modifier.control(s,"workspace").clip(RoundedCornerShape(12.dp))
                    .semantics { contentDescription = workspaceLabel }
                    .clickable(role=Role.Button) {
                        focus.clearFocus()
                        if (s.interactivePreview) s.previewRestriction() else choosing = true
                    }.heightIn(min=48.dp).padding(horizontal=8.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f,fill=false)) {
                        Text(name, Modifier.control(s,"title"),fontSize=18.sp,lineHeight=24.sp,
                            fontWeight=FontWeight.SemiBold,letterSpacing=(-.4).sp,
                            maxLines=1,overflow=TextOverflow.Ellipsis)
                        if (directory.isNotEmpty()) Text(directory, color=ink.copy(alpha=.7f),
                            fontSize=13.sp,lineHeight=17.sp,maxLines=1,overflow=TextOverflow.StartEllipsis)
                    }
                    Spacer(Modifier.width(3.dp))
                    Glyph("arrow", ink.copy(alpha=.55f), Modifier.size(17.dp))
                }
            }
            "new" -> {
                if (offerLatest && !s.switchingChat && s.historyReady && !s.restoreFailed) {
                    val latest = stringResource(R.string.vi_chat_latest)
                    IconButton(s::goToLatest, Modifier.semantics {
                        contentDescription=latest
                        testTag="goToLatest"
                    }) { Glyph("latest", ink) }
                }
                if (s.switchingChat) {
                    // Keep the toolbar geometry without exposing the outgoing thread's mode.
                    Box(Modifier.size(48.dp), contentAlignment=Alignment.Center) {
                        Glyph("adjust",ink,Modifier.size(21.dp))
                    }
                } else if (!s.trial) SessionOptions(s,zh,ink)
                IconButton(
                onClick = {
                    focus.clearFocus()
                    s.click("new")
                },
                modifier = Modifier.control(s, "new").semantics {
                    contentDescription = newLabel
                }
            ) { Glyph("new", ink, Modifier.size(23.dp)) }
            }
        }
    }
}

@Composable
internal fun ActionMenu(visible:Boolean,close:()->Unit,paper:Color,width:Int,
                        content:@Composable ColumnScope.()->Unit) {
    val available = (LocalConfiguration.current.screenWidthDp - 18).coerceAtLeast(1)
    AnchoredMenu(visible, close, Modifier.width(minOf(width,available).dp), paper, content = content)
}

@Composable
private fun AttachmentMenu(s: ChatScreen, extensions: TextExtensions, visible:Boolean,
                           close: () -> Unit, takePhoto: () -> Unit, choose: (Boolean) -> Unit) {
    val ink = Color(s.spec.ink)
    val drafts=extensions.drafts.isNotEmpty() && s.draft.isNotBlank()
    ActionMenu(visible,close,Color(s.spec.paper),if(drafts) 286 else 200) {
        DropdownMenuItem(
            text={ Text(stringResource(R.string.vi_chat_camera)) },
            leadingIcon={ Glyph("camera",ink,Modifier.size(21.dp)) },
            onClick=takePhoto)
        for(photo in listOf(true,false)) {
            DropdownMenuItem(
                text={ Text(stringResource(if(photo) R.string.vi_chat_photos else R.string.vi_chat_files)) },
                leadingIcon={ Glyph(if(photo)"photo" else "file",ink,Modifier.size(21.dp)) },
                onClick={ choose(photo) })
        }
        if(drafts) {
            HorizontalDivider(Modifier.padding(horizontal=16.dp))
            DraftTextActions(extensions,close)
        }
    }
}

@Composable private fun OptionSwitch(icon:String,title:String,detail:String,ink:Color,
                                     checked:Boolean,enabled:Boolean=true,change:(Boolean)->Unit) {
    val tone=if(enabled)ink else ink.copy(alpha=.53f)
    Row(Modifier.fillMaxWidth().toggleable(checked,enabled=enabled,role=Role.Switch,onValueChange=change)
        .heightIn(min=56.dp).padding(horizontal=18.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f).padding(end=10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row(verticalAlignment=Alignment.CenterVertically) {
                Glyph(icon,tone,Modifier.size(20.dp))
                Text(title,Modifier.padding(start=10.dp),fontWeight=FontWeight.SemiBold,color=tone)
            }
            Text(detail,Modifier.padding(start=30.dp),fontSize=13.sp,lineHeight=18.sp,color=ink.copy(alpha=.72f))
        }
        val track by animateColorAsState(if(checked)tone else Color(0xff737980),tween(130),label="switch track")
        val offset by androidx.compose.animation.core.animateDpAsState(if(checked)15.dp else 0.dp,tween(130),label="switch thumb")
        Box(Modifier.size(39.dp,24.dp).background(track,CircleShape).padding(3.dp)){
            Box(Modifier.offset(x=offset).size(18.dp).background(Color.White,CircleShape))
        }
    }
}

// A menu owns only its metadata transport. Closing it must never abort a turn.
// A blocking socket (or another caller holding the catalogue lock) can outlive
// interruption, so bound the UI wait separately and disconnect off the UI thread.
private suspend fun readEfforts(provider:Gateway):Result<ChatWire.EffortOptions>? =
    kotlinx.coroutines.withTimeoutOrNull(6500L) {
        kotlinx.coroutines.suspendCancellableCoroutine<Result<ChatWire.EffortOptions>> { reply ->
            val io=kotlinx.coroutines.Dispatchers.IO
            reply.invokeOnCancellation {
                provider.cancelled=true
                io.dispatch(kotlin.coroutines.EmptyCoroutineContext,Runnable { provider.connection?.disconnect() })
            }
            io.dispatch(kotlin.coroutines.EmptyCoroutineContext,Runnable {
                if(reply.isActive)reply.resumeWith(Result.success(runCatching { provider.effortOptions(false) }))
            })
        }
    }

@Composable private fun SessionOptions(s:ChatScreen,zh:Boolean,ink:Color) {
    val sessions=s.host.sessions
    val plan=sessions.planning()
    val chosen=sessions.effort()
    val owner=s.host.thread
    val profile=s.host.gateway.profileKey()
    var checked by remember(s,owner,profile,chosen){mutableStateOf<Boolean?>(if(chosen.isEmpty())true else null)}
    LaunchedEffect(s,owner,profile,chosen) {
        if(chosen.isEmpty() || !s.current())return@LaunchedEffect
        val provider=s.host.gateway.transport()
        val options=readEfforts(provider)?.getOrNull()
        if(!s.current() || owner!=s.host.thread || profile!=s.host.gateway.profileKey())return@LaunchedEffect
        if(options!=null && chosen !in options.levels)sessions.clearStaleEffort(owner,profile,chosen)
        checked=options!=null
    }
    val level=when(checked){
        true->effortLabel(chosen,zh)
        false->if(zh)"未核实" else "Unverified"
        null->if(zh)"核对中" else "Checking…"
    }
    val name=stringResource(R.string.vi_chat_options)
    val planning=stringResource(R.string.vi_chat_plan_mode)
    val reasoning=if(zh)"推理强度" else "Reasoning effort"
    val state=if(plan)(if(zh)"开启" else "on") else (if(zh)"关闭" else "off")
    var visible by remember(s){mutableStateOf(false)}
    var picking by remember(s){mutableStateOf(false)}
    val short=LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale>1.15f
    val label=listOfNotNull(if(plan)(if(zh)"计划" else "Plan")else null,
        if(chosen.isNotEmpty() && !(short&&plan))level else null).joinToString(" · ")
    Box {
        Row(Modifier.clip(RoundedCornerShape(14.dp)).semantics(mergeDescendants=true){
            contentDescription="$name, $planning $state, $reasoning $level"
        }.clickable(role=Role.Button){picking=false;visible=true}.sizeIn(minWidth=48.dp,minHeight=48.dp,maxWidth=if(short)88.dp else 128.dp)
            .padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
            Glyph("adjust",ink,Modifier.size(21.dp))
            if(label.isNotBlank())Text(label,Modifier.padding(start=4.dp),fontSize=14.sp,fontWeight=FontWeight.SemiBold,
                color=ink,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        ActionMenu(visible,{if(picking)picking=false else visible=false},Color(s.spec.paper),318) {
            var retry by remember(owner,profile){mutableIntStateOf(0)}
            var levels by remember(owner,profile,retry){mutableStateOf(emptyList<String>())}
            var fallback by remember(owner,profile,retry){mutableStateOf(false)}
            var effortStatus by remember(owner,profile,retry){mutableStateOf(if(zh)"正在读取…" else "Checking…")}
            var unavailable by remember(owner,profile,retry){mutableStateOf(false)}
            LaunchedEffect(owner,profile,retry,visible) {
                if(!visible)return@LaunchedEffect
                val selected=sessions.effort()
                val result=readEfforts(s.host.gateway.transport())
                if(!s.current() || owner!=s.host.thread || profile!=s.host.gateway.profileKey())return@LaunchedEffect
                val options=result?.getOrNull()
                if(options==null){
                    val failure=result?.exceptionOrNull()
                    unavailable=true
                    if(selected.isNotEmpty())checked=false
                    effortStatus=when{
                        failure is ModelFailure && failure.http in listOf(401,403) ->
                            if(zh)"目录访问被拒绝" else "Catalogue access denied"
                        result==null || failure is java.net.SocketTimeoutException ->
                            if(zh)"读取超时" else "Request timed out"
                        else->if(zh)"无法读取档位" else "Couldn’t load levels"
                    }
                    return@LaunchedEffect
                }
                checked=true
                unavailable=false
                fallback=options.fallback
                effortStatus=when{
                    !s.host.gateway.ready()->if(zh)"未配置连接" else "No connection"
                    fallback->if(zh)"在连接中配置" else "Set in connections"
                    else->if(zh)"未提供可选档位" else "No levels reported"
                }
                levels=options.levels.toList()
                if(s.current() && selected !in levels)sessions.clearStaleEffort(owner,profile,selected)
            }
            AnimatedContent(picking,transitionSpec={
                val dir=if(targetState)1 else -1
                (slideInHorizontally(tween(150)){ dir*it/5 }+fadeIn(tween(140))).togetherWith(
                    slideOutHorizontally(tween(150)){ -dir*it/5 }+fadeOut(tween(100)))
            },label="chat options") { detail ->
                Column(Modifier.fillMaxWidth()) {
                    if(detail){
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            IconButton({picking=false},Modifier.semantics { contentDescription=if(zh)"返回" else "Back" }) {
                                Glyph("prev",ink,Modifier.size(19.dp))
                            }
                            Text(reasoning,style=MaterialTheme.typography.titleMedium)
                        }
                        if(fallback)Text(if(zh)"来自此连接的手动配置" else "Configured for this connection",
                            Modifier.padding(horizontal=20.dp,vertical=4.dp),style=MaterialTheme.typography.bodySmall)
                        for(option in listOf("")+levels) {
                            Row(Modifier.fillMaxWidth().selectable(chosen==option,enabled=!s.working,role=Role.RadioButton,
                                onClick={if(s.current())sessions.selectEffort(profile,option);visible=false})
                                .heightIn(min=48.dp).padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically){
                                Text(effortLabel(option,zh),Modifier.weight(1f))
                                if(option==chosen)Glyph("check",ink,Modifier.size(20.dp))
                            }
                        }
                    }else{
                        Text(if(zh)"本会话" else "This chat",Modifier.padding(horizontal=18.dp),
                            color=ink.copy(alpha=.72f),style=MaterialTheme.typography.labelLarge)
                        OptionSwitch("plan",planning,if(zh)"先规划，暂不执行修改" else "Plan without making changes",
                            ink,plan,!s.working){if(s.current()){sessions.setPlanning(it);if(!it)s.revisingPlan=false}}
                        val selectable=levels.isNotEmpty() && !s.working
                        val configure=fallback && levels.isEmpty() && !s.working
                        val canOpen=selectable || configure || unavailable
                        Row(Modifier.fillMaxWidth().clickable(enabled=canOpen,role=Role.Button){
                            when {
                                unavailable->retry++
                                configure->{visible=false;if(s.current())s.host.connections.show(null)}
                                else->picking=true
                            }
                        }.heightIn(min=56.dp).padding(horizontal=18.dp,vertical=8.dp),
                            verticalAlignment=Alignment.CenterVertically){
                            Glyph("adjust",ink,Modifier.size(20.dp))
                            Column(Modifier.weight(1f).padding(start=10.dp,end=8.dp),
                                verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(reasoning,fontWeight=FontWeight.SemiBold)
                                val summary=if(levels.isNotEmpty())effortLabel(chosen,zh) else effortStatus
                                Text(summary,color=ink.copy(alpha=.72f),fontSize=13.sp,lineHeight=18.sp)
                            }
                            if(unavailable)Text(if(zh)"重试" else "Retry",fontWeight=FontWeight.Medium)
                            else if(canOpen)Glyph("prev",ink,Modifier.size(18.dp).rotate(180f))
                        }
                        if(unavailable && chosen.isNotEmpty() && !s.working){
                            Row(Modifier.fillMaxWidth().clickable(role=Role.Button){
                                if(s.current())sessions.selectEffort(profile,"")
                                visible=false
                            }.heightIn(min=48.dp).padding(start=48.dp,end=18.dp),verticalAlignment=Alignment.CenterVertically){
                                Text(if(zh)"恢复默认强度" else "Use default effort")
                            }
                        }
                        if(s.working) Text(if(zh)"本轮结束后可调整" else "Adjust after this turn",
                            Modifier.padding(horizontal=18.dp),style=MaterialTheme.typography.bodySmall)
                        HorizontalDivider(Modifier.padding(horizontal=16.dp,vertical=8.dp))
                        Text(if(zh)"所有会话" else "All chats",Modifier.padding(horizontal=18.dp),
                            color=ink.copy(alpha=.72f),style=MaterialTheme.typography.labelLarge)
                        val access=s.host.access
                        var full by remember(access){mutableStateOf(access.full())}
                        OptionSwitch("access",if(zh)"完全访问" else "Full Access",
                            if(full)(if(zh)"可自动执行命令、写入远端及操作已登录的网站" else "Run commands, write remotely and use signed-in sites")
                            else (if(zh)"运行命令或写入远端前询问" else "Ask before commands and remote writes"),
                            ink,full){if(s.current()){access.setFull(it);full=access.full()}}
                        HorizontalDivider(Modifier.padding(horizontal=16.dp,vertical=8.dp))
                        Text(if(zh)"本机" else "This device",Modifier.padding(horizontal=18.dp),
                            color=ink.copy(alpha=.72f),style=MaterialTheme.typography.labelLarge)
                        @Composable fun control(icon:String,title:String,note:String="",run:()->Unit) {
                            Row(Modifier.fillMaxWidth().clickable(role=Role.Button){
                                visible=false
                                if(s.current())run()
                            }.heightIn(min=48.dp).padding(horizontal=18.dp,vertical=8.dp),
                                horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                    Row(verticalAlignment=Alignment.CenterVertically) {
                                        Glyph(icon,ink,Modifier.size(20.dp))
                                        Text(title,Modifier.padding(start=10.dp),fontWeight=FontWeight.SemiBold)
                                    }
                                    if(note.isNotBlank())Text(note,Modifier.padding(start=30.dp),color=ink.copy(alpha=.72f),fontSize=13.sp,lineHeight=18.sp)
                                }
                            }
                        }
                        control("schedule",s.host.getString(R.string.vi_schedule_title),
                            if(zh)"仅显示本会话的任务" else "Filtered to this chat"){openSchedules(s.host)}
                        control("standby",if(zh)"调暗屏幕" else "Dim screen",
                            if(zh)"长按返回会话" else "Press and hold to return"){s.host.standby.enter()}
                    }
                }
            }
        }
    }
}

internal fun effortLabel(level:String,zh:Boolean):String {
    if (!zh) return level.ifEmpty{"Default"}.replaceFirstChar{it.uppercase()}
    return when(level) {
        "" -> "默认"
        "none" -> "关闭"
        "minimal" -> "最低"
        "low" -> "低"
        "medium" -> "中"
        "high" -> "高"
        "xhigh" -> "更高"
        "max" -> "最大"
        "ultra" -> "极高"
        "persistent" -> "持续"
        else -> level
    }
}

@Composable
private fun HistoryEdge(s:ChatScreen,pivot:Int,zh:Boolean) {
    Box(Modifier.fillMaxWidth().heightIn(min=1.dp),contentAlignment=Alignment.Center) {
        if (s.failedPivot==pivot) TextButton({ s.loadPage(pivot) }) {
            Text(if(zh) "消息加载失败，重试" else "Couldn’t load messages. Retry")
        } else if (s.paging && s.pagePivot==pivot) {
            CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
        }
    }
}

// Retain one sequence for actions and history, but only lay out visible portions
// of a long answer. Never split a fenced code block across different renderers.
private data class MessagePart(val seq:Int, val role:String, val original:String,
    val body:String, val index:Int, val last:Boolean,
    val key:String = "$seq/message/$index")

@Composable
private fun Thread(s:ChatScreen, extensions:TextExtensions, onReadingPast:(Boolean)->Unit) {
    val owner=remember(s){s.host.thread}
    val items=s.messages
    val total=remember(items) { if (s.trial) items.length() else s.host.sessions.count() }
    val anchor=remember(s){s.initialReading(owner)}
    val first=total-items.length()+1
    val page=s.history
    val atLive=page==null || page.end>=first-1
    val start=page?.start ?: first
    val end=if(atLive) total else page!!.end
    val more=start>1
    val parts=remember(page,items,total) {
        buildList {
            for(seq in start..end) {
                val row=if(seq<first) page!!.rows[seq-start] else items.getJSONObject(seq-first)
                val role=row.optString("role")
                val original=row.optString("text")
                val blocks=if (role=="assistant") AnswerBlocks().split(original) else listOf(original)
                blocks.forEachIndexed { i,body ->
                    add(MessagePart(seq,role,original,body,i,i==blocks.lastIndex))
                }
            }
        }
    }
    val zh=LocalConfiguration.current.locales[0].language=="zh"
    val spec=s.spec
    val handoff = if (s.trial) null else s.host.skills.step(s.host.thread)
    val bound by remember(s,total) { derivedStateOf {
        !s.trial && s.activity(total)?.optString("status")=="Running"
    } }
    val unbound=s.working && !s.trial && !bound
    val streaming = s.streamingSeq
    // The row keys used to resolve the first layout are the very same ones LazyColumn
    // measures. Content and activity retain their order through the live/final handoff.
    val rows = remember(parts, s.publicRows.toMap(), streaming, unbound, atLive, total, s.working) {
        buildList {
            fun row(seq:Int, role:String, key:String, body:String="") {
                add(MessagePart(seq,role,body,body,0,true,"$seq/$key"))
            }
            for (part in parts) {
                // Collapse completed plans before lazy layout. Keep the same message key and actions.
                if(!s.trial && part.role=="assistant" &&
                    (s.publicRows[part.seq].orEmpty().any { it.key.endsWith("/plan-document") } ||
                     (part.seq==total && PlanHandoff.document(s.host.task,owner,total)))) {
                    if(part.index==0) add(part.copy(role="plan",body=part.original,last=true))
                    continue
                }
                add(part)
                if (part.role != "user" || s.trial) continue
                val seq = part.seq
                for (entry in s.publicRows[seq].orEmpty()) row(seq,when {
                    MessageContent.extension(entry.key) -> "extension"
                    entry.key.endsWith("/render") -> "render"
                    "/ask:" in entry.key -> "question"
                    "/steer:" in entry.key -> "steer"
                    else -> "public"
                },"public/"+entry.key,entry.body)
                row(seq,"activity","activity")
            }
            if (atLive && unbound) row(total,"unbound","pending")
            // streaming identifies the originating user turn. On Resume it may be
            // far behind the tail. The reply always commits in the next free slot.
            if (atLive && streaming > 0 && s.working)
                add(MessagePart(total+1,"live","","",0,true))
        }
    }
    // A streamed part or transient activity may have disappeared. Recover
    // its message rather than silently dropping a valid reading position.
    val savedIndex=remember(s) {
        if(anchor==null) -1 else {
            val key=anchor.key()
            val exact=rows.indexOfFirst { it.key==key }
            val sequence=key.substringBefore('/').toIntOrNull()
            if(exact>=0) exact else rows.indexOfFirst { it.seq==sequence }
        }
    }
    val state = remember(s) {
        if (savedIndex >= 0) {
            val offset=if(rows[savedIndex].key==anchor!!.key())anchor.offset() else 0
            LazyListState(savedIndex + (if (more) 1 else 0), offset)
        } else LazyListState(rows.size + (if (more) 1 else 0))
    }
    val dragging by state.interactionSource.collectIsDraggedAsState()
    var follow by remember(s) { mutableStateOf(savedIndex<0) }
    fun pinEnd() {
        if (follow && !state.isScrollInProgress && !dragging && state.canScrollForward)
            state.requestScrollToItem(state.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1)
    }
    LaunchedEffect(state) {
        if (s.trial) return@LaunchedEffect
        snapshotFlow {
            if (state.isScrollInProgress || s.paging) null else state.layoutInfo.visibleItemsInfo
                .firstOrNull { it.key != "earlier" && it.key != "end" }?.let { it.key.toString() to -it.offset }
        }.collect { position ->
            if (position != null && s.current() && !follow)
                s.host.sessions.rememberReading(owner,position.first,position.second)
        }
    }
    LaunchedEffect(state,dragging,atLive) {
        if (dragging) follow=false
        else if (!follow) {
            withFrameNanos { }
            snapshotFlow { state.isScrollInProgress }.first { !it }
            if (atLive && !state.canScrollForward) {
                follow=true
                if (!s.trial) s.host.sessions.rememberReading(owner,null,0)
            }
        }
    }
    // Keep the trailing boundary visible, including tall final paragraphs. Only
    // remeasure on actual overflow. No scheduled post-launch scroll or saved index.
    LaunchedEffect(follow, state) {
        if (follow) snapshotFlow { state.layoutInfo }.collect { pinEnd() }
    }
    LaunchedEffect(state,start,end,follow,s.paging,s.failedPivot) {
        if (follow || s.paging || s.failedPivot!=null || s.trial) return@LaunchedEffect
        snapshotFlow {
            val visible=state.layoutInfo.visibleItemsInfo
            val ids=visible.mapNotNull { it.key.toString().substringBefore('/').toIntOrNull() }
            when {
                ids.isEmpty() -> null
                more && ids.first()<=start+5 -> start
                !atLive && ids.last()>=end-5 -> end
                else -> null
            }
        }.collect { pivot -> if (pivot!=null && !s.paging && s.failedPivot==null) s.loadPage(pivot) }
    }
    LazyColumn(Modifier.fillMaxSize().control(s,"messages").drawWithContent {
        drawContent()
        if(state.canScrollBackward) {
            val edge=12.dp.toPx()
            drawRect(Brush.verticalGradient(listOf(Color(spec.paper),Color(spec.paper).copy(alpha=0f)),endY=edge),
                size=Size(size.width,edge))
        }
    },state,
        contentPadding=PaddingValues(start=spec.gutter.dp,end=spec.gutter.dp,top=18.dp,
            bottom=(18-spec.spacing).coerceAtLeast(0).dp),
        verticalArrangement=Arrangement.spacedBy(spec.spacing.dp)) {
        if (more) item(key="earlier") {
            HistoryEdge(s,start,zh)
        }
        items(rows, key={it.key}, contentType={ if(it.role=="live") "assistant" else it.role }) { part ->
          when (part.role) {
            "extension" -> {
                val content=MessageContent.decode(part.key.substringAfter("/public/"),part.body)
                val provider=content?.let { s.host.skills.module(it.source) as? MessageProvider }
                if(content==null || provider==null || content.version!=1 || content.type !in provider.types)
                    Text(if(zh)"内容暂不可用" else "Content unavailable",color=Color(spec.ink).copy(alpha=.65f))
                else provider.Render(content,MessageRenderContext(s,part.seq,zh))
            }
            "plan" -> Column(Modifier.fillMaxWidth()) {
                ReadingEntry(s,owner,part.seq,zh,plan=part.original)
                if(part.seq==total && s.current()) PlanActions(s,part.seq,zh)
            }
            "render" -> key(part.body) { RenderEvidence(s,part.body,zh) }
            "steer" -> SteeringReceipt(part.body,Color(spec.ink))
            "question" -> InlineQuestion(s,part.key.substringAfter("/public/"),part.body)
            "public" -> Text(part.body,color=Color(spec.ink),fontSize=16.sp,lineHeight=24.sp,
                modifier=Modifier.fillMaxWidth().semantics { testTag="publicCommentary" })
            "live" -> LiveText(s, streaming)
            "unbound" -> ActivityTimeline(s,zh,null,follow && !dragging)
            "activity" -> s.activity(part.seq)?.let {
                ActivityTimeline(s,zh,it,part.seq==total && follow && !dragging,
                    steered=s.publicRows[part.seq].orEmpty().any { row -> "/steer:" in row.key }) { opened ->
                    follow=!opened && !state.canScrollForward
                }
                if (it.optString("status") == "Transferred") {
                    val log = it.optJSONArray("activity")
                    val end = log?.optJSONObject(log.length()-1)
                    if (end != null && end.has("destination"))
                        ChatDestination(s.host,end.getString("destination"))
                }
                if(handoff!=null && handoff.taskId==it.optString("taskId"))SkillPanel(s,handoff,zh)
            }
            else -> {
            val seq=part.seq
            val mine=part.role=="user"
            val notice=part.role=="notice"
            val text=if (mine || s.trial || part.body!==part.original) part.body
                else InstallReceipts.display(s.activity(seq-1),part.original)
            val card=if (!mine && part.last) revisionFor(s,seq,part.original) else null
            val showText = card == null || text.length > 40 || text != card.optString("title")
            Column(Modifier.fillMaxWidth(),
                horizontalAlignment=if(mine) Alignment.End else Alignment.Start,
                verticalArrangement=Arrangement.spacedBy(7.dp)) {
                if (seq==1 && part.index==0 && s.origin.isNotEmpty() && s.current()) ChatDestination(s.host,s.origin,original=true)
                if (mine && !s.trial && s.current()) MessageAttachments(s, seq)
                if (notice && showText) Text(text, fontSize=13.sp, lineHeight=19.sp,
                    color=Color(spec.ink).copy(alpha=.72f), modifier=Modifier.semantics { testTag="systemStatus" })
                else if (showText && text.isNotBlank()) MessageTextActions(extensions, seq, if (part.body===part.original) text else part.original) {
                    if (!mine) AssistantMessage(text, spec)
                    else UserBubble(text,spec)
                }
                if (mine && part.last) MessageAttachments(s,seq,generated=true)
                if (card != null) PreviewCard(s, card, zh)
                if (!s.trial && part.last && part.role=="assistant" && seq==total && s.current())
                    PlanActions(s,seq,zh)
            }
          }
          }
        }
        item(key="end") {
            if (atLive) Spacer(Modifier.height(1.dp))
            else HistoryEdge(s,end,zh)
        }

    }
    LaunchedEffect(state, follow, atLive) {
        if (!s.trial) snapshotFlow { !follow && (!atLive || state.canScrollForward) }
            .collect { onReadingPast(it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanActions(s:ChatScreen, seq:Int, zh:Boolean) {
    val host=s.host
    val job=host.task.optString("taskId")
    if(s.working || !PlanHandoff.available(host.task,host.thread,job,seq))return
    val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus=LocalFocusManager.current
    FlowRow(Modifier.fillMaxWidth().padding(top=6.dp),verticalArrangement=Arrangement.spacedBy(6.dp),
        horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        if(s.revisingPlan) {
            TextButton(onClick={
                s.revisingPlan=false
                focus.clearFocus()
            }) { Text(if(zh)"取消修改" else "Cancel revision") }
        } else {
            Button(onClick={
                if(s.current())host.tasks.executePlan(job,seq)
            }, modifier=Modifier.heightIn(min=48.dp).semantics { testTag="executePlan" },
                contentPadding=PaddingValues(horizontal=16.dp,vertical=10.dp)) {
                Text(if(zh)"开始执行" else "Start execution")
            }
            TextButton(onClick={
                if(s.current() && !host.tasks.busyForMessage() && seq==host.sessions.count()
                    && PlanHandoff.available(host.task,host.thread,job,seq)) {
                    host.sessions.setPlanning(true)
                    s.revisingPlan=true
                    s.composerFocus.requestFocus()
                    keyboard?.show()
                }
            },modifier=Modifier.heightIn(min=48.dp).semantics { testTag="revisePlan" }) {
                Glyph("edit",Color(s.spec.ink),Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(if(zh)"继续修改" else "Revise plan")
            }
        }
    }
}

@Composable
private fun Composer(
    s:ChatScreen, compact:Boolean, extraLimit:Dp, hasPending:Boolean,
    extensions:TextExtensions, zh:Boolean
) {
    val addLabel=stringResource(R.string.vi_chat_add_attachments)
    var add by remember(s){ mutableStateOf(false) }
    val shape=RoundedCornerShape((s.spec.radius+6).dp)
    val ink=Color(s.spec.ink)
    val selecting = !s.trial && s.host.attachments.selecting()
    val compiling = !s.trial && s.host.buildTip.compiling
    val stopping = s.working || compiling
    val ready = stopping || (!selecting && (s.draft.isNotBlank() || hasPending))
    val focus=LocalFocusManager.current
    fun visible(id:String):Boolean {
        val condition=s.spec.custom.getValue(id).visibleWhen
        return condition.isEmpty() || s.bindings.optBoolean(condition)
    }
    val start=s.spec.composerStart.filter(::visible)
    val end=s.spec.composerEnd.filter(::visible)
    val above=s.spec.composerAbove.filter(::visible)
    Column(Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,top=7.dp,bottom=14.dp)
        .control(s,"@composer")
        .softEdge((s.spec.radius+6).dp)
        .background(Color(s.spec.paper),shape).border(1.dp,Color(0xffd9dde2),shape)
        .clip(shape).animateContentSize(tween(160), alignment = Alignment.BottomCenter)
        .padding(horizontal=4.dp,vertical=4.dp)) {
        if (extraLimit > 0.dp) {
            Column(Modifier.fillMaxWidth().heightIn(max=extraLimit).verticalScroll(rememberScrollState())) {
                if (!s.trial) {
                    AttachmentPreview(s)
                }
                if (above.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
                    ComposerSlot(s,above,"composerAbove",maxWidth,72.dp)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Reserve the send button, typing space and gaps before dividing
            // the remaining width between independently scrollable side slots.
            val sides = listOf(start,end).count { it.isNotEmpty() }.coerceAtLeast(1)
            val sideWidth = ((maxWidth - 48.dp - 48.dp - 68.dp) / sides - 6.dp).coerceIn(0.dp,96.dp)
            val sideHeight = if (compact) 44.dp else 56.dp
            val left=51.dp + if(start.isEmpty()) 0.dp else sideWidth+6.dp
            val followUp=!s.trial && (s.working || (compiling && s.host.running)) && !selecting && (hasPending || s.draft.isNotBlank())
            val voice = !s.trial && !s.interactivePreview && hasDictation(s.host) &&
                maxWidth-left-(if(followUp)132.dp else 48.dp)-(if(end.isEmpty())0.dp else sideWidth+6.dp)>=116.dp
            val right=(if(voice)48.dp else 0.dp)+(if(followUp)132.dp else 48.dp) + if(end.isEmpty()) 0.dp else sideWidth+6.dp
            val narrow=with(androidx.compose.ui.platform.LocalDensity.current) {
                (maxWidth-left-right-8.dp).roundToPx().coerceAtLeast(1)
            }
            val measure=androidx.compose.ui.text.rememberTextMeasurer()
            val style = TextStyle(color=ink,fontSize=s.spec.body.sp,lineHeight=24.sp)
            // Always test the single-row width. Measuring the expanded field would oscillate.
            val wide = (!compact || followUp) && s.draft.isNotEmpty() && measure.measure(
                s.draft,style,maxLines=2,constraints=androidx.compose.ui.unit.Constraints(maxWidth=narrow)
            ).lineCount > 1
            val chat = s.host.thread
            val controls = if (!voice) null else draftVoice(s.host, s to chat, s.draft, 4000, ink, !selecting,
                { s.current() && s.host.thread == chat && !s.host.attachments.selecting() }) {
                s.input("requirement", it)
            }
            VoiceSurface(controls, Modifier.fillMaxWidth()) {
              Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.BottomStart) {
                val pendingReply = !s.trial && s.working && s.publicRows.values.any { entries ->
                    entries.any { "/ask:" in it.key && s.host.requests.question(it.key)!=null }
                }
                val hint = when {
                    s.revisingPlan -> if(zh)"想怎样修改计划？" else "What should change?"
                    pendingReply -> if(zh)"另写消息，加入队列" else "Queue a separate message"
                    zh && s.spec.placeholder=="Message Vivy" -> "发消息给 Vivy"
                    else -> s.spec.placeholder
                }
                val inputModifier = Modifier.fillMaxWidth()
                    .padding(start=if(wide) 12.dp else left, end=if(wide) 4.dp else right,
                        bottom=if(wide) maxOf(48.dp,if(start.isNotEmpty() || end.isNotEmpty()) sideHeight else 0.dp) else 0.dp)
                    .focusRequester(s.composerFocus).control(s,"requirement")
                    .padding(end=8.dp,top=12.dp,bottom=12.dp).semantics { contentDescription=hint }
                val lines = if (compact) 2 else 5
                val decorate: @Composable (@Composable () -> Unit) -> Unit = { input ->
                    if (s.draft.isEmpty()) Text(hint,color=ink.copy(alpha=.65f),
                        fontSize=s.spec.body.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    input()
                }
                var field by remember(s) { mutableStateOf(TextFieldValue(s.draft, TextRange(s.draft.length))) }
                val value = if (field.text == s.draft) field else TextFieldValue(s.draft, TextRange(s.draft.length))
                SideEffect { if (field != value) field = value }
                DraftSelectionActions(extensions, value) {
                    BasicTextField(value, { next ->
                        if (next.text.length <= 4000) {
                            field = next
                            if (next.text != s.draft) s.input("requirement",next.text)
                        } else if (!s.trial) s.host.message(if (zh) "消息最多 4000 个字符，原文已保留。" else "Limit: 4,000 characters. Draft preserved.")
                    }, inputModifier, textStyle = style, cursorBrush = SolidColor(ink),
                        maxLines = lines, decorationBox = decorate)
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Bottom) {
                    Box {
                        IconButton(onClick = {
                            if (s.interactivePreview) s.previewRestriction()
                            else if (!s.trial && s.current()) add = true
                        },modifier = Modifier.size(48.dp).control(s, "@attach").semantics {
                            contentDescription=addLabel
                        }) { Glyph("add", ink,Modifier.size(20.dp)) }
                        if (!s.trial) AttachmentMenu(s,extensions,add,{add=false},takePhoto={
                            add=false
                            focus.clearFocus()
                            if(s.current()) s.host.attachments.takePhoto()
                        }) { image ->
                            add=false
                            focus.clearFocus()
                            if(s.current()) {
                                if(image)s.host.attachments.pick("attach") else s.host.attachments.pickFile()
                            }
                        }
                    }
                    Spacer(Modifier.width(3.dp))
                    if (start.isNotEmpty()) {
                        ComposerSlot(s,start,"composerStart",sideWidth,sideHeight)
                        Spacer(Modifier.width(6.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    if (end.isNotEmpty()) {
                        ComposerSlot(s,end,"composerEnd",sideWidth,sideHeight)
                        Spacer(Modifier.width(6.dp))
                    }
                    controls?.mic?.invoke()
                    if(followUp) RunningSend(s,hasPending)
                    Box(Modifier.size(48.dp).control(s,"run").clip(CircleShape)
                        .semantics { contentDescription=if (stopping) (if (zh) "停止" else "Stop") else if (zh) "发送" else s.label("run") }
                        .clickable(enabled=ready,role=Role.Button) {
                            if (compiling) s.host.buildTip.stop()
                            else if (!s.trial && !s.working && s.host.tasks.busyForMessage()) {
                                s.host.message(if (zh) "请先完成当前操作，草稿已保留。" else "Finish the current operation first. Draft preserved.")
                            } else {
                                focus.clearFocus()
                                s.click("run")
                            }
                        },
                        contentAlignment=Alignment.Center) {
                        val background by animateColorAsState(if (ready) Color(s.spec.accent) else ink.copy(alpha=.07f), tween(120), label = "send readiness")
                        Box(Modifier.size(38.dp).background(background,CircleShape), contentAlignment=Alignment.Center) {
                            Crossfade(stopping, animationSpec = tween(120), label = "composer action") { busy ->
                                Glyph(if(busy) "stop" else "send", if(ready) Color.White else ink.copy(alpha=.56f))
                            }
                        }
                    }
                }
              }
            }
        }
    }
}

@Composable
private fun ComposerSlot(s:ChatScreen,ids:List<String>,placement:String,width:Dp,height:Dp) {
    Row(Modifier.widthIn(max=width).heightIn(max=height).control(s,"@$placement")
        .horizontalScroll(rememberScrollState()).verticalScroll(rememberScrollState()),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for (id in ids) key(id) {
            Box(Modifier.widthIn(max=width)) { Component(s,id) }
        }
    }
}

@Composable
private fun Strip(s:ChatScreen,ids:List<String>,placement:String,heightLimit:Dp) {
    if(ids.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max=heightLimit).control(s,"@$placement")) {
        val available = (maxWidth - s.spec.gutter.dp * 2).coerceAtLeast(48.dp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .verticalScroll(rememberScrollState())
            .padding(horizontal=s.spec.gutter.dp,vertical=4.dp),
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            for (id in ids) Box(Modifier.widthIn(max=available)) { Component(s,id) }
        }
    }
}

@Composable
private fun BoxScope.Panel(s:ChatScreen,panel:ScreenSpec.Panel) {
    val side = panel.edge=="start" || panel.edge=="end"
    val align = when(panel.edge) {
        "start" -> Alignment.CenterStart
        "end" -> Alignment.CenterEnd
        "bottom" -> Alignment.BottomCenter
        else -> Alignment.Center
    }
    val shape = when(panel.edge) {
        "start" -> RoundedCornerShape(topEnd=22.dp,bottomEnd=22.dp)
        "end" -> RoundedCornerShape(topStart=22.dp,bottomStart=22.dp)
        "bottom" -> RoundedCornerShape(topStart=22.dp,topEnd=22.dp)
        else -> RoundedCornerShape(22.dp)
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.23f)).clickable { s.close() })
    val size = if(side) Modifier.fillMaxHeight().fillMaxWidth(.86f)
        else Modifier.fillMaxHeight(.75f).fillMaxWidth(if(panel.edge=="center") .9f else 1f)
    Surface(Modifier.align(align).then(size).control(s,panel.id),
        color=Color(s.spec.paper),shape=shape) {
        Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)) {
            IconButton({s.close()},Modifier.align(Alignment.End).control(s,"close")
                .semantics { contentDescription="Close" }) { Glyph("close",Color(s.spec.ink)) }
            Column(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth(),
                verticalArrangement=Arrangement.spacedBy(10.dp)) {
                for(id in panel.children) Component(s,id)
            }
        }
    }
}

// Only the visible preview owns a clock. The final answer is committed independently.
@Composable
private fun LiveText(s: ChatScreen, seq: Int) {
    var shown by remember(s, seq) { mutableStateOf("") }
    val instant = (androidx.compose.ui.platform.LocalContext.current.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager).isTouchExplorationEnabled
    LaunchedEffect(s, seq, instant) {
        val boundaries = BreakIterator.getCharacterInstance()
        val reduced = coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor == 0f
        while (true) {
            val text = snapshotFlow { s.streamingText }.first { it != shown }
            if (instant || reduced || !text.startsWith(shown)) {
                shown = text
                continue
            }
            val start = shown.length
            val rest = text.substring(start)
            boundaries.setText(rest)
            // Increase stride under backlog. Never split a joined emoji or combining sequence.
            var next = 0
            var ticks = 0
            while (next < rest.length) {
                val remaining = rest.length - next
                val stride = (remaining + 9 - ticks) / (10 - ticks)
                next = boundaries.following(next + stride - 1)
                if (next == BreakIterator.DONE) next = rest.length
                shown = text.substring(0, start + next)
                ticks++
                delay(24)
                if (s.streamingText != text) break
            }
        }
    }
    Box(Modifier.fillMaxWidth().semantics { testTag="streamingText" }) {
        // Match committed lazy rows while the user is reading above the live edge.
        // Reusing the same split points keeps earlier paragraph baselines fixed.
        Column(verticalArrangement=Arrangement.spacedBy(s.spec.spacing.dp)) {
            val blocks = remember(s, seq) { AnswerBlocks() }
            for (piece in remember(blocks, shown) { blocks.split(shown) }) {
                if(piece.isNotBlank()) AssistantMessage(piece, s.spec)
            }
        }
    }
}

@Composable private fun UserBubble(text:String,spec:ScreenSpec) {
    Text(text,
        Modifier.widthIn(max=310.dp).background(Color(spec.bubble),RoundedCornerShape(spec.radius.dp))
            .padding(horizontal=16.dp,vertical=10.dp),
        fontSize=spec.body.sp,lineHeight=(spec.body+8).sp,
        letterSpacing=(-.12).sp, color=Color(spec.ink))
}

// Observe the detached owner's live window. Never mount its SQLite keys or
// create a second worker just to read progress from the foreground Activity.
internal fun showRecovery(host:Main, owner:Main, thread:String) {
    val zh=host.resources.configuration.locales[0].language=="zh"
    host.pages.open(host.sessions.titleForChat(thread),scroll=false) { page ->
        host.sessions.observe()
        owner.sessions.observe()
        val live=owner.live
        if(!host.ownsRecovery(owner,thread) || owner.isDestroyed) {
            LaunchedEffect(page) {
                if(page.isShowing) {
                    page.dismiss()
                    host.sessions.open(thread)
                }
            }
        } else if(live==null || owner.thread!=thread) {
            Text(stringResource(R.string.vi_chat_resuming))
        } else {
            val messages=live.messages
            val count=messages.length()
            val job=owner.task.optString("taskId")
            val running=live.working || owner.running
            val stream=live.streamingText
            LazyColumn(Modifier.fillMaxWidth().weight(1f),reverseLayout=true,
                verticalArrangement=Arrangement.spacedBy(16.dp)) {
                if(running) item {
                    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        val turn=live.activity(TurnStore.seq(owner.task))
                        if(turn==null || turn.optString("status")=="Running")
                            ActivityTimeline(live,zh,turn,false)
                        if(stream.isNotBlank()) AssistantMessage(stream,live.spec)
                    }
                }
                items(count) { index ->
                    val message=messages.getJSONObject(count-index-1)
                    val body=message.optString("text")
                    if(message.optString("role")=="user") {
                        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.CenterEnd) { UserBubble(body,live.spec) }
                    } else if(body.isNotBlank()) AssistantMessage(body,live.spec)
                }
            }
            if(running && job.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    val queued=owner.tasks.queue.entries().size
                    Text(if(queued>0) stringResource(R.string.vi_chat_queued, queued)
                         else stringResource(R.string.vi_chat_running),Modifier.weight(1f),
                         color=MaterialTheme.colorScheme.onSurfaceVariant)
                    FilledTonalButton(onClick={
                        if(host.ownsRecovery(owner,thread) && !owner.isDestroyed && owner.thread==thread &&
                            owner.live===live && owner.running && owner.task.optString("taskId")==job)
                            owner.tasks.cancel()
                    }) { Text(stringResource(R.string.vi_chat_stop_task)) }
                }
            }
        }
    }
}
