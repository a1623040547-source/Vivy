package app.vivy.android

import android.text.format.DateUtils
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Calendar

// Main pass runs after content (selection, scrolling) and before the Material drawer.
// Only hand an inward horizontal drag from the leading edge to its anchored drag state.
// Android retains priority for system back. Never request gesture exclusion.
private fun Modifier.drawerEdge(drawer: DrawerState, rtl: Boolean) = pointerInput(drawer, rtl) {
    val edge = 24.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (drawer.isOpen || drawer.isAnimationRunning) return@awaitEachGesture
        val atEdge = (if (rtl) size.width - down.position.x else down.position.x) <= edge
        var reject = !atEdge
        while (true) {
            val event = awaitPointerEvent()
            val next = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!next.pressed) break
            val delta = next.position - down.position
            if (next.isConsumed || event.changes.size > 1 || abs(delta.y) >= viewConfiguration.touchSlop)
                reject = true
            if (abs(delta.x) < viewConfiguration.touchSlop) continue
            val inward = if (rtl) -delta.x else delta.x
            if (!reject && inward > abs(delta.y) * 1.5f) return@awaitEachGesture
            // Draggable may retry after a consumed slop event. Keep the direction
            // locked for this gesture, after descendants had first use of the move.
            reject = true
            next.consume()
        }
    }
}

// Drawer contents belong to the live activity. The trial screen has the same
// header layout, but never reads other chats or registers a gesture handler.
@Composable
internal fun ChatNavigation(
    s: ChatScreen, panelOpen: Boolean,
    content: @Composable (openSidebar: () -> Unit) -> Unit
) {
    if (s.trial) {
        Box(Modifier.safeDrawingPadding()) { content {} }
        return
    }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val history = rememberLazyListState()
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var sheetWidth by remember { mutableIntStateOf(0) }
    val showing by remember(drawer) {
        derivedStateOf {
            drawer.isOpen || drawer.isAnimationRunning || drawer.targetValue == DrawerValue.Open ||
                (sheetWidth > 0 && drawer.currentOffset > -sheetWidth.toFloat())
        }
    }
    LaunchedEffect(drawer.isOpen) {
        if (drawer.isOpen) focus.clearFocus()
    }
    // A partially dragged sheet already exposes titles from other conversations.
    if (showing) DisposableEffect(s) {
        s.host.bridge.ui.setOverlay(s, true)
        onDispose { s.host.bridge.ui.setOverlay(s, false) }
    }
    fun dismiss(then: () -> Unit) {
        focus.clearFocus()
        scope.launch {
            drawer.close()
            if (drawer.isClosed && s.current()) then()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = (maxWidth * .88f).coerceAtMost(354.dp)
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = !panelOpen,
            scrimColor = Color(0xff030916).copy(alpha = .78f),
            drawerContent = {
                ModalDrawerSheet(
                    drawerState = drawer,
                    modifier = Modifier.width(width).onSizeChanged { sheetWidth = it.width },
                    drawerShape = androidx.compose.ui.graphics.RectangleShape,
                    drawerContainerColor = Color(0xff0b172c),
                    drawerContentColor = Color(0xfff3f9ff),
                    windowInsets = WindowInsets(0,0,0,0)
                ) {
                    Box(Modifier.fillMaxSize()) {
                        FluoriteStage(Modifier.matchParentSize())
                        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                            listOf(Color(0xc80c1c34),Color(0x9e0c1c34),Color(0x100c1c34)))))
                        if (showing) Box(Modifier.safeDrawingPadding()) {
                            ChatList(s, history, ::dismiss) { openSkillLibrary(s) }
                        }
                    }
                }
            }
        ) {
            // Only the drawer owns navigation while it covers the toolbar.
            Box(Modifier.drawerEdge(drawer, androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl).safeDrawingPadding().then(if (showing) Modifier.clearAndSetSemantics { } else Modifier)) {
                content {
                    if (s.current() && !panelOpen) {
                        focus.clearFocus()
                        scope.launch { drawer.open() }
                    }
                }
            }
        }
    }
}

internal val fluoriteNavInk = Color(0xff10223c)

internal fun Modifier.porcelainSelection() = clip(FluoriteCut).drawBehind {
    drawRect(Brush.linearGradient(
        0f to Color(0xfff8fbff), .66f to Color(0xffdff2ff),
        .661f to Color(0xffafd6ed), .85f to Color(0xffeefaff),
        start=Offset.Zero, end=Offset(size.width * .94f, size.width * .48f)))
}

@Composable
internal fun FluoriteSectionLabel(label: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, color=Color(0xffa6c9e4), fontSize=13.sp, lineHeight=20.sp,
            fontWeight=FontWeight.Medium, letterSpacing=.7.sp)
        Spacer(Modifier.weight(1f).height(1.dp).background(Brush.horizontalGradient(
            listOf(Color(0x554f91bc), Color.Transparent))))
    }
}

private data class ChatRow(
    val id: String,
    val title: String,
    val updated: Long,
    val status: String,
    val directory: String, val pinned:Boolean, val excerpt:String, val count:Int, val project:String=""
) {
    constructor(item: JSONObject) : this(
        item.getString("id"), item.getString("title"),
        item.getLong("updated"), item.optString("status"), item.optString("directory"),item.optBoolean("pinned"),
        item.optString("excerpt").replace(Regex("""\s+"""), " ").trim(), item.optInt("count")
    )

    fun subtitle(zh: Boolean) = when (status) {
        "Running" -> if (zh) "进行中" else "Working"
        "Ready" -> if (zh) "可继续" else "Ready to continue"
        "Interrupted", "Paused" -> if (zh) "已暂停" else "Paused"
        "Waiting" -> if (zh) "等待回复" else "Awaiting reply"
        "Review required" -> if (zh) "等待审核" else "Needs review"
        "Awaiting evidence" -> if (zh) "等待实测" else "Needs a live check"
        else -> ""
    }
}

@Composable
private fun ChatList(s: ChatScreen, history: LazyListState, dismiss: (() -> Unit) -> Unit, skills: () -> Unit) {
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    val ink = Color(0xfff4f9ff)
    val muted = ink.copy(alpha = .69f)
    val sessions = s.host.sessions
    val scope=rememberCoroutineScope()
    val revision = sessions.observe()
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<ChatRow?>(null) }
    var deleting by remember { mutableStateOf<ChatRow?>(null) }
    var linking by remember { mutableStateOf<ChatRow?>(null) }
    // Database work follows pending workspace writes. Only the UI thread
    // reads the current call registry when overlaying live task status.
    val dispatcher = remember(s) { s.host.workspace.asCoroutineDispatcher() }
    var rows by remember(s) { mutableStateOf<List<ChatRow>?>(emptyList()) }
    var loaded by remember(s) { mutableStateOf(false) }
    LaunchedEffect(s, revision, refresh, s.host.space.observe(), zh) {
        val stored = withContext(dispatcher) {
            runCatching {
                val all = sessions.storedRows()
                val storedChats=List(all.length()) { ChatRow(all.getJSONObject(it)) }
                // Resolve display names once per storage scope, never one lookup per row.
                val names=mutableMapOf(WorkspacePath.HOST to s.spec.title)
                for(local in listOf(true,false)){
                    val prefix=if(local)"/local/" else "/shared/"
                    if(storedChats.none{it.directory.startsWith(prefix)})continue
                    val projects=runCatching {
                        if(local)s.host.space.localProjects() else s.host.space.rows(null,false)
                    }.getOrNull().orEmpty()
                    projects.filter{it.item.startsWith("app/")}.forEach{
                        names[prefix+it.item.removePrefix("app/")]=it.title
                    }
                }
                val duplicateNames=names.values.groupingBy{it}.eachCount()
                val multi=storedChats.map { it.directory.ifBlank { WorkspacePath.HOST } }.distinct().size>1
                val chats=storedChats.map { chat ->
                    val path=WorkspacePath.resolve(chat.directory)
                    val name=names[path.mount] ?: if(zh)"工程不可用" else "Unavailable project"
                    val context=when{
                        path.root.isNotEmpty() -> path.leaf()
                        (duplicateNames[name] ?: 0)>1 -> path.project.substringAfterLast('.')
                        else -> ""
                    }
                    chat.copy(project=listOf(name,context).filter{it.isNotEmpty()}.joinToString(" · "))
                }
                val collisions = chats.groupBy { it.title.take(18) }.filterValues { it.size > 1 }
                val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                val hints = collisions.mapValues { (_, group) ->
                    val prefix = group.map { it.excerpt }.reduce { a, b -> a.commonPrefixWith(b) }
                    prefix to group.map { it.directory.ifBlank { "/vivy" } }.distinct().size
                }
                chats.map { chat ->
                    val hint = hints[chat.title.take(18)] ?: return@map chat.copy(excerpt = if(multi)chat.project else "")
                    val (prefix, folders) = hint
                    val difference = chat.excerpt.removePrefix(prefix).trim()
                    val snippet = when {
                        folders > 1 -> ""
                        difference.isNotEmpty() -> (if (prefix.isNotEmpty()) "…" else "") + difference
                        chat.count == 0 -> if (zh) "草稿" else "Draft"
                        zh -> "${chat.count} 条消息"
                        chat.count == 1 -> "1 message"
                        else -> "${chat.count} messages"
                    }
                    chat.copy(excerpt = listOf(chat.project,snippet,time.format(java.util.Date(chat.updated))).filter{it.isNotBlank()}.joinToString(" · "))
                }
            }.getOrNull()
        }
        rows = stored?.map { it.copy(status = sessions.status(it.id, it.status)) }
        loaded = true
    }
    val matches = remember(rows, query) {
        val needle = query.trim()
        if (needle.isEmpty()) rows.orEmpty()
        else rows.orEmpty().filter { it.title.contains(needle, ignoreCase = true) || it.directory.contains(needle, ignoreCase = true) || it.project.contains(needle,ignoreCase=true) }
    }
    LaunchedEffect(query) { if(history.firstVisibleItemIndex>0 || history.firstVisibleItemScrollOffset>0)history.scrollToItem(0) }
    val groups = remember(matches, zh) {
        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val today = midnight.timeInMillis
        midnight.add(Calendar.DAY_OF_YEAR, -1)
        val yesterday = midnight.timeInMillis
        midnight.add(Calendar.DAY_OF_YEAR, -6)
        val lastWeek = midnight.timeInMillis
        matches.groupBy {
            when {
                it.pinned -> if (zh) "置顶" else "Pinned"
                it.updated >= today -> if (zh) "今天" else "Today"
                it.updated >= yesterday -> if (zh) "昨天" else "Yesterday"
                it.updated >= lastWeek -> if (zh) "过去 7 天" else "Previous 7 days"
                else -> DateUtils.formatDateTime(s.host, it.updated,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_NO_MONTH_DAY)
            }
        }
    }
    fun update(action: () -> Unit) {
        if (!s.current()) return
        try {
            action()
            refresh++
        } catch (_: Exception) {
            s.host.message(if (zh) "无法更新会话，请重试。" else "Couldn't update chats. Please try again.")
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(start=3.dp,top=10.dp,bottom=4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SearchBox(zh,query,ink,if(zh)"搜索会话或路径" else "Search chats or paths"){query=it}
            }
            IconButton(onClick = { dismiss {} }, modifier = Modifier.semantics {
                contentDescription = if (zh) "关闭侧边栏" else "Close sidebar"
            }) { Glyph("sidebar", ink) }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = history, contentPadding = PaddingValues(bottom = 12.dp)) {
            if (!loaded) item(key="loading") { LinearProgressIndicator(Modifier.fillMaxWidth(), color=Color(0xff8de8ff)) }
            if(query.isBlank()) item(key="destinations") {
                MenuRow("folder", if (zh) "工作空间" else "Workspace", ink) {
                    dismiss { WorkspacePanel(s.host).show() }
                }
                MenuRow("skills", if (zh) "技能空间" else "Skills", ink) { dismiss(skills) }
                MenuRow("applications", if (zh) "应用" else "Applications", ink) {
                    dismiss { openSkillLibrary(s, applications = true) }
                }
                HorizontalDivider(Modifier.padding(vertical=8.dp),color=ink.copy(alpha=.08f))
            }
            if (loaded && matches.isEmpty()) item {
                Text(
                    when {
                        rows == null -> if (zh) "无法读取会话" else "Couldn't load chats"
                        query.isNotBlank() -> if (zh) "没有匹配的会话" else "No matching chats"
                        else -> if (zh) "还没有会话记录" else "No chats yet"
                    },
                    Modifier.padding(horizontal = 12.dp, vertical = 18.dp),
                    color = muted, fontSize = 14.sp
                )
            }
            for ((period, chats) in groups) {
                item(key = "section-$period") {
                    FluoriteSectionLabel(period, Modifier.padding(start=5.dp, top=18.dp, bottom=8.dp))
                }
                items(chats.size, key = { chats[it].id }) { index ->
                    val chat = chats[index]
                    val current = chat.id == s.host.thread
                    ChatItem(chat, current, ink, zh,
                        onOpen = { dismiss { update { sessions.open(chat.id) } } },
                        referenceState = {
                            if (current) -1 else sessions.referenceState(chat.id)
                        },
                        onReference = { allow ->
                            if (allow) linking = chat else update { sessions.reference(chat.id, false) }
                        },
                        onPin = {
                            scope.launch {
                                val saved=withContext(dispatcher) { runCatching { sessions.pin(chat.id,!chat.pinned) }.isSuccess }
                                if(saved) refresh++ else s.host.message(if(zh)"未能保存置顶状态" else "Could not update pin")
                            }
                        },
                        onRename = { editing = chat },
                        onDelete = { deleting = chat })
                }
            }
        }
        HorizontalDivider(color = ink.copy(alpha = .08f))
        Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.SpaceBetween) {
            @Composable fun destination(icon:String,label:String,click:()->Unit){
                val concise=LocalDensity.current.fontScale>1.25f ||
                    LocalConfiguration.current.screenWidthDp < (if(zh) 300 else 346) * LocalDensity.current.fontScale
                val primary = icon == "new"
                val tint = if(primary) fluoriteNavInk else ink
                Row((if(primary) Modifier.porcelainSelection() else Modifier.clip(FluoriteCut))
                    .clickable(role=Role.Button,onClick=click)
                    .sizeIn(minWidth=48.dp,minHeight=48.dp).padding(horizontal=if(primary) 13.dp else 7.dp)
                    .semantics(mergeDescendants=true){ if(concise) contentDescription=label },
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    Glyph(icon,tint,Modifier.size(20.dp))
                    if(!concise)Text(label,fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=tint)
                }
            }
            destination("connection",if(zh)"模型连接" else "Connection"){ dismiss { s.click("connection") } }
            destination("new",if(zh)"新对话" else "New chat"){ dismiss { update { sessions.fresh() } } }
        }
    }

    linking?.let { chat ->
        AlertDialog(
            onDismissRequest = { linking = null }, containerColor = Color(s.spec.paper),
            title = { Text(if (zh) "引用到当前会话？" else "Reference in this chat?", fontSize = 20.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(chat.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(if (zh) "当前会话的模型可以查阅这份会话的标题和现有文字。附件和后续消息保持私密。可在此菜单取消引用，已发给模型的内容无法撤回。"
                         else "The model in this chat can look up the title and existing messages. Attachments and future messages stay private. Unlink here to stop further access. Material already sent to the model cannot be recalled.")
                }
            },
            dismissButton = { TextButton({ linking = null }) { Text(if (zh) "取消" else "Cancel") } },
            confirmButton = {
                TextButton({
                    linking = null
                    update { sessions.reference(chat.id, true) }
                }) { Text(if (zh) "允许引用" else "Allow access") }
            }
        )
    }
    editing?.let { chat ->
        var name by remember(chat.id) { mutableStateOf(chat.title) }
        val trimmed = name.trim()
        val valid = trimmed.isNotEmpty() && trimmed.codePointCount(0, trimmed.length) <= 60
        fun save() {
            if (!valid) return
            update { sessions.rename(chat.id, trimmed) }
            editing = null
        }
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = Color(s.spec.paper),
            title = { Text(if (zh) "重命名会话" else "Rename chat", fontSize = 20.sp) },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { if (it.codePointCount(0, it.length) <= 60) name = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = FluoriteCut,
                    label = { Text(if (zh) "会话名称" else "Chat title") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() })
                )
            },
            dismissButton = { TextButton({ editing = null }) { Text(if (zh) "取消" else "Cancel") } },
            confirmButton = { TextButton(::save, enabled = valid) { Text(if (zh) "保存" else "Save") } }
        )
    }
    deleting?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleting = null }, containerColor = Color(s.spec.paper),
            title = { Text(if (zh) "删除会话？" else "Delete chat?", fontSize = 20.sp) },
            text = { Text(chat.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            dismissButton = { TextButton({ deleting = null }) { Text(if (zh) "取消" else "Cancel") } },
            confirmButton = {
                TextButton({
                    deleting = null
                    if (chat.id == s.host.thread) dismiss { update { sessions.delete(chat.id) } }
                    else update { sessions.delete(chat.id) }
                }) {
                    Text(if (zh) "删除" else "Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        )
    }
}

@Composable
internal fun SearchBox(zh: Boolean, query: String, ink: Color, label: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val muted = ink.copy(alpha = .74f)
    BasicTextField(
        value = query, onValueChange = { if (it.length <= 160) onChange(it) },
        modifier = Modifier.fillMaxWidth().background(ink.copy(alpha=.075f)).drawBehind {
            drawLine(ink.copy(alpha=.28f),Offset(0f,size.height),Offset(size.width,size.height),1.dp.toPx())
        }
            .semantics { contentDescription = label },
        singleLine = true, cursorBrush = SolidColor(ink), textStyle = TextStyle(color = ink, fontSize = 16.sp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        decorationBox = { input ->
            Row(Modifier.heightIn(min = 48.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph("search", muted, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(label, color = muted, fontSize = 14.sp, maxLines = 1,overflow=TextOverflow.Ellipsis)
                    input()
                }
                if (query.isNotEmpty()) IconButton({ onChange("") }, Modifier.semantics {
                    contentDescription = if (zh) "清空搜索" else "Clear search"
                }) { Glyph("close", muted, Modifier.size(18.dp)) }
            }
        }
    )
}

@Composable
private fun MenuRow(icon: String, text: String, ink: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(FluoriteCut)
        .clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Glyph(icon, ink, Modifier.size(22.dp))
        Text(text, color = ink, fontWeight = FontWeight.Medium, fontSize = 16.sp)
    }
}

@Composable
private fun ChatItem(
    chat: ChatRow, current: Boolean, ink: Color, zh: Boolean,
    referenceState: () -> Int, onReference: (Boolean) -> Unit,
    onOpen: () -> Unit, onPin: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit
) {
    val status = listOf(chat.subtitle(zh),chat.excerpt).filter { it.isNotEmpty() }.joinToString(" · ")
    var options by remember(chat.id) { mutableStateOf(false) }
    val foreground = if (current) fluoriteNavInk else ink
    Row((if(current) Modifier.porcelainSelection() else Modifier.clip(FluoriteCut))
        .heightIn(min=60.dp)
        .semantics {
            selected = current
            contentDescription = chat.title
            if (status.isNotBlank()) stateDescription = status
        }
        .clickable(role = Role.Button, onClick = onOpen)
        .padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(chat.title, color=foreground, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal)
            if (status.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (chat.status == "Running") Box(Modifier.size(6.dp).background(if(current) Color(0xff13618a) else Color(0xff8de8ff), CircleShape))
                Text(status, color = foreground.copy(alpha = .78f), fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Box {
            IconButton({ options = true }, Modifier.semantics {
                contentDescription = if (zh) "更多选项，${chat.title}" else "More options for ${chat.title}"
            }) { Glyph("options", foreground.copy(alpha = .85f), Modifier.size(19.dp)) }
            AnchoredMenu(options, { options = false }) {
                Column(Modifier.widthIn(max=244.dp).padding(horizontal=16.dp,vertical=8.dp)){
                    Text(chat.title,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                    Text(chat.excerpt.ifBlank{chat.project},maxLines=2,overflow=TextOverflow.Ellipsis,
                        color=ink.copy(alpha=.72f),fontSize=13.sp,lineHeight=18.sp)
                }
                HorizontalDivider()
                DropdownMenuItem(text={ Text(if(chat.pinned) (if(zh)"取消置顶" else "Unpin") else (if(zh)"置顶" else "Pin")) },
                    leadingIcon={ Glyph("pin",ink,Modifier.size(20.dp)) },onClick={options=false;onPin()})
                val reference = referenceState()
                if (reference >= 0) DropdownMenuItem(
                    text = {
                        Text(if (reference == 1) {
                            if (zh) "取消引用" else "Remove reference"
                        } else if (zh) "引用到当前会话" else "Reference in this chat")
                    },
                    leadingIcon = { Glyph("layers", ink, Modifier.size(20.dp)) },
                    onClick = { options = false; onReference(reference == 0) })
                DropdownMenuItem(
                    text = { Text(if (zh) "重命名" else "Rename") },
                    leadingIcon = { Glyph("new", ink, Modifier.size(20.dp)) },
                    onClick = { options = false; onRename() })
                DropdownMenuItem(
                    text = { Text(if (zh) "删除" else "Delete", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Glyph("delete", MaterialTheme.colorScheme.error, Modifier.size(20.dp)) },
                    onClick = { options = false; onDelete() })
            }
        }
    }
}
