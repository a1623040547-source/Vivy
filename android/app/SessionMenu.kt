package app.vivy.android

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.flow.first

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
    val directory = remember(s) { ChatDirectory(scope) }
    var sheetWidth by remember { mutableIntStateOf(0) }
    val showing by remember(drawer) {
        derivedStateOf {
            drawer.isOpen || drawer.isAnimationRunning || drawer.targetValue == DrawerValue.Open ||
                (sheetWidth > 0 && drawer.currentOffset > -sheetWidth.toFloat())
        }
    }
    // Warm the first page once, then let the sheet reuse it across open/close.
    val locale = LocalConfiguration.current.locales[0]
    val revision = s.host.sessions.observe()
    val space = s.host.space.observe()
    LaunchedEffect(s, showing, revision, space, locale, directory.limit, directory.filter, directory.disclosure) {
        if (showing || !directory.loaded || directory.resetSearch || directory.pinRefresh) directory.refresh(s, locale, revision, space)
    }
    LaunchedEffect(drawer.isOpen) {
        if (drawer.isOpen) {
            focus.clearFocus()
            // An in-app destination can stay open for hours without an Activity stop.
            if (s.current() && !s.trial) s.host.sessions.queueInput()
        }
    }
    // A partially dragged sheet already exposes titles from other conversations.
    if (showing) DisposableEffect(s) {
        s.host.bridge.ui.setOverlay(s, true)
        onDispose { s.host.bridge.ui.setOverlay(s, false) }
    }
    fun dismiss(then: () -> Unit, switching: Boolean = false) {
        focus.clearFocus()
        scope.launch {
            if (switching) s.switchingChat = true
            try {
                drawer.close()
                if (drawer.isClosed && s.current()) then()
            } finally {
                if (switching && s.current()) s.switchingChat = false
            }
        }
    }
    // Slide page destinations over the open drawer. Closing it first briefly
    // exposes the conversation and steals focus from the new destination.
    fun visit(open: () -> Unit) {
        if (!s.current() || s.host.pages.top != null) return
        focus.clearFocus()
        open()
        s.host.pages.top?.onEntered = {
            scope.launch { drawer.snapTo(DrawerValue.Closed) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = (maxWidth * .88f).coerceAtMost(354.dp)
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = !panelOpen,
            scrimColor = Color(0xff10141a).copy(alpha = .24f),
            drawerContent = {
                ModalDrawerSheet(
                    drawerState = drawer,
                    modifier = Modifier.width(width).onSizeChanged { sheetWidth = it.width },
                    drawerShape = RoundedCornerShape(topEnd = 22.dp, bottomEnd = 22.dp),
                    drawerContainerColor = Color(s.spec.paper),
                    drawerContentColor = Color(s.spec.ink),
                    windowInsets = WindowInsets.safeDrawing
                ) {
                    if (showing) ChatList(s, history, directory, { dismiss(it) }, { dismiss(it, true) }, ::visit)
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

@Composable
private fun ChatList(s: ChatScreen, browsing: LazyListState, directory: ChatDirectory, dismiss: (() -> Unit) -> Unit, switchChat: (() -> Unit) -> Unit, visit: (() -> Unit) -> Unit) {
    val ink = Color(s.spec.ink)
    val muted = ink.copy(alpha = .69f)
    val sessions = s.host.sessions
    // The popup remains attached to its row during Material's exit transition.
    // Publish the new order only after the popup content leaves composition.
    var anchor by remember { mutableStateOf<ChatAnchor?>(null) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<ChatRow?>(null) }
    var deleting by remember { mutableStateOf<ChatRow?>(null) }
    var linking by remember { mutableStateOf<ChatRow?>(null) }
    // A search result must never anchor the unfiltered list above its navigation rows.
    val history = if (query.isBlank()) browsing else remember(query) { LazyListState() }
    DisposableEffect(directory) { onDispose { directory.filter="" } }
    LaunchedEffect(query) { directory.filter=query }
    val groups=anchor?.groups ?: directory.groups
    LaunchedEffect(history,groups,directory.more,directory.failed) {
        if(directory.more && !directory.failed) {
            snapshotFlow { history.layoutInfo.visibleItemsInfo.any { it.key.toString() in directory.nearEnd } }
                .first { it }
            directory.limit+=CHAT_PAGE
        }
    }
    fun update(action: () -> Unit) {
        if (!s.current()) return
        try {
            action()
        } catch (_: Exception) {
            s.host.message(s.host.getString(R.string.vi_sidebar_update_error))
        }
    }

    val accessibility = androidx.compose.ui.platform.LocalContext.current
        .getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    val modal = accessibility?.isTouchExplorationEnabled == true ||
        androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Keyboard
    // Touch dismissal belongs to the drawer, not the popup window: an exiting
    // menu still occupies its own bounds but must not eat the next outside tap.
    Column(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(false, androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (anchor?.dismissOpen?.invoke() == true) {
                down.consume()
                do {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
    }.padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(start=3.dp,top=10.dp,bottom=4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SearchBox(query,ink,s.host.getString(R.string.vi_sidebar_search)) {
                    if (query.isBlank() && it.isNotBlank()) browsing.requestScrollToItem(0)
                    query=it
                }
            }
            IconButton(onClick = { dismiss {} }, modifier = Modifier.semantics {
                contentDescription = s.host.getString(R.string.vi_sidebar_close)
            }) { Glyph("sidebar", ink) }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = history, contentPadding = PaddingValues(bottom = 12.dp)) {
            if(query.isBlank()) item(key="destinations") {
                MenuRow("folder", s.host.getString(R.string.vi_workspace_title), ink) {
                    visit { WorkspacePanel(s.host).show() }
                }
                MenuRow("skills", s.host.getString(R.string.vi_sidebar_skills), ink) { visit { openSkillLibrary(s) } }
                MenuRow("layers", s.host.getString(R.string.vi_sidebar_applications), ink) {
                    visit { openSkillLibrary(s, applications = true) }
                }
                if (!s.trial) SidebarShortcuts(s,ink,visit,dismiss)
                HorizontalDivider(Modifier.padding(vertical=8.dp),color=ink.copy(alpha=.08f))
            }
            if (directory.loaded && groups.isEmpty()) item {
                Text(
                    when {
                        directory.failed -> s.host.getString(R.string.vi_sidebar_load_error)
                        query.isNotBlank() -> s.host.getString(R.string.vi_sidebar_no_match)
                        else -> s.host.getString(R.string.vi_sidebar_empty)
                    },
                    Modifier.padding(horizontal = 12.dp, vertical = 18.dp),
                    color = muted, fontSize = 14.sp
                )
            }
            for ((period, chats) in groups) {
                item(key = "section-$period") {
                    Text(period, Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp),
                        color = muted, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                }
                items(chats.size, key = { chats[it].rowKey }) { index ->
                    sessions.observe() // Live status changes do not require replacing immutable headers.
                    val stored = chats[index]
                    val chat = stored.copy(status=sessions.status(stored.id,stored.status))

                    val current = chat.id == s.host.thread
                    ChatItem(chat, current, ink, modal = modal,
                        onToggle = { directory.toggle(chat) },
                        onParent = { switchChat { update { sessions.open(chat.parent) } } },
                        onOpen = { if (current) dismiss {} else switchChat { update { sessions.open(chat.id) } } },
                        referenceState = {
                            if (current) -1 else sessions.referenceState(chat.id)
                        },
                        onReference = { allow ->
                            if (allow) linking = chat else update { sessions.reference(chat.id, false) }
                        },
                        holdMenu = {
                            val held=ChatAnchor(groups, it)
                            anchor=held
                            val release: () -> Unit = { if (anchor === held) anchor=null }
                            release
                        },
                        onPin = { directory.pin(s,chat) },
                        onCopyId = { s.host.copyTraceId("Thread ID", chat.id) },
                        onRename = { editing = chat },
                        onDelete = { deleting = chat })
                }
            }
        }
        HorizontalDivider(color = ink.copy(alpha = .08f))
        Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.SpaceBetween) {
            @Composable fun destination(icon:String,label:String,click:()->Unit){
                val concise=LocalDensity.current.fontScale>1.25f
                Row(Modifier.clip(RoundedCornerShape(14.dp)).clickable(role=Role.Button,onClick=click)
                    .heightIn(min=48.dp).padding(horizontal=8.dp)
                    .semantics(mergeDescendants=true){ if(concise) contentDescription=label },
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    Glyph(icon,ink,Modifier.size(20.dp))
                    if(!concise)Text(label,fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=ink)
                }
            }
            destination("connection",s.host.getString(R.string.vi_sidebar_connection)){ dismiss { s.click("connection") } }
            destination("new",s.host.getString(R.string.vi_chat_new)){ dismiss { update { sessions.fresh() } } }
        }
    }

    linking?.let { chat ->
        AlertDialog(
            onDismissRequest = { linking = null }, containerColor = Color(s.spec.paper),
            title = { Text(s.host.getString(R.string.vi_sidebar_reference_title), fontSize = 20.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChatIdentity(chat, muted)
                    groups.values.asSequence().flatten().firstOrNull { it.id == s.host.thread }?.let { target ->
                        HorizontalDivider()
                        Text(s.host.getString(R.string.vi_sidebar_share_with), color = muted, fontSize = 13.sp)
                        ChatIdentity(target, muted)
                    }
                    Text(s.host.getString(R.string.vi_sidebar_reference_scope))
                }
            },
            dismissButton = { TextButton({ linking = null }) { Text(s.host.getString(R.string.vi_sidebar_cancel)) } },
            confirmButton = {
                TextButton({
                    linking = null
                    update { sessions.reference(chat.id, true) }
                }) { Text(s.host.getString(R.string.vi_sidebar_allow)) }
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
            title = { Text(s.host.getString(R.string.vi_sidebar_rename_title), fontSize = 20.sp) },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { if (it.codePointCount(0, it.length) <= 60) name = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp),
                    label = { Text(s.host.getString(R.string.vi_sidebar_title)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() })
                )
            },
            dismissButton = { TextButton({ editing = null }) { Text(s.host.getString(R.string.vi_sidebar_cancel)) } },
            confirmButton = { TextButton(::save, enabled = valid) { Text(s.host.getString(R.string.vi_sidebar_save)) } }
        )
    }
    deleting?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleting = null }, containerColor = Color(s.spec.paper),
            title = { Text(s.host.getString(R.string.vi_sidebar_delete_title), fontSize = 20.sp) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { ChatIdentity(chat, muted) } },
            dismissButton = { TextButton({ deleting = null }) { Text(s.host.getString(R.string.vi_sidebar_cancel)) } },
            confirmButton = {
                TextButton({
                    deleting = null
                    if (chat.id == s.host.thread) dismiss { update { sessions.delete(chat.id) } }
                    else update { sessions.delete(chat.id) }
                }) {
                    Text(s.host.getString(R.string.vi_sidebar_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        )
    }
}

@Composable
internal fun SearchBox(query: String, ink: Color, label: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val clear = androidx.compose.ui.res.stringResource(R.string.vi_sidebar_clear)
    val muted = ink.copy(alpha = .55f)
    BasicTextField(
        value = query, onValueChange = { if (it.length <= 160) onChange(it) },
        modifier = Modifier.fillMaxWidth().background(Color(0xfff4f5f6), CircleShape)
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
                    contentDescription = clear
                }) { Glyph("close", muted, Modifier.size(18.dp)) }
            }
        }
    )
}

@Composable
private fun MenuRow(icon: String?, text: String, ink: Color, artwork: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (icon != null) Glyph(icon, ink, Modifier.size(22.dp))
        else SkillIcon(artwork, text, Modifier.size(22.dp))
        Text(text, color = ink, fontWeight = FontWeight.Medium, fontSize = 16.sp)
    }
}

private fun ChatRow.identityLine() =
    listOf(excerpt.ifBlank { project }, clock, distinction).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
private fun ChatIdentity(chat: ChatRow, muted: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(chat.title, maxLines = 3, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
        val details = chat.identityLine()
        if (details.isNotBlank()) Text(details, color = muted, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

private class ChatAnchor(val groups: Map<String,List<ChatRow>>, val dismissOpen: () -> Boolean)

@Composable
private fun ChatItem(
    chat: ChatRow, current: Boolean, ink: Color,
    onToggle: () -> Unit, onParent: () -> Unit,
    modal: Boolean, referenceState: () -> Int, onReference: (Boolean) -> Unit, holdMenu: (() -> Boolean) -> (() -> Unit),
    onCopyId: () -> Unit, onOpen: () -> Unit, onPin: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val ancestor=if(chat.depth>3)chat.parentTitle else ""
    val status = listOf(chat.subtitle(context),ancestor,chat.distinction,chat.excerpt).filter { it.isNotEmpty() }.joinToString(" · ")
    var options by remember(chat.id) { mutableStateOf(false) }
    val indent = (chat.depth.coerceAtMost(3)*10).dp
    Row(Modifier.fillMaxWidth().padding(start=indent).clip(RoundedCornerShape(15.dp))
        .background(if (current) Color(0xffeceff2) else Color.Transparent)
        .drawBehind {
            if(current){
                val x=if(layoutDirection==androidx.compose.ui.unit.LayoutDirection.Rtl)size.width-5.dp.toPx() else 5.dp.toPx()
                drawLine(ink,Offset(x,center.y-8.dp.toPx()),Offset(x,center.y+8.dp.toPx()),2.dp.toPx(),StrokeCap.Round)
            }
        }
        .semantics {
            selected = current
            contentDescription = chat.title
            if (status.isNotBlank()) stateDescription = status
        }
        .clickable(role = Role.Button, onClick = onOpen)
        .padding(start = if(chat.expandable || chat.depth>0) 0.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if(chat.expandable) IconButton(onToggle,Modifier.semantics {
            contentDescription = context.getString(
                if (chat.expanded) R.string.vi_sidebar_collapse else R.string.vi_sidebar_expand, chat.title)
        }) { Glyph("arrow",ink.copy(alpha=.72f),Modifier.size(16.dp).disclosureRotation(chat.expanded)) }
        else if(chat.depth>0) IconButton(onParent,Modifier.semantics {
            contentDescription=context.getString(R.string.vi_sidebar_parent, chat.parentTitle)
        }) { Glyph("prev",ink.copy(alpha=.6f),Modifier.size(16.dp)) }
        Column(Modifier.weight(1f).padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(chat.title, modifier = Modifier.weight(1f).alignByBaseline(), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontSize = 16.sp,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal)
                if (chat.clock.isNotEmpty()) Text(chat.clock, modifier = Modifier.alignByBaseline(),
                    color = ink.copy(alpha = .68f), fontSize = 12.sp, maxLines = 1, softWrap = false)
            }
            if (status.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (chat.status == "Running") Box(Modifier.size(6.dp).background(Color(0xff245db3), CircleShape))
                Text(status, color = ink.copy(alpha = .68f), fontSize = 13.sp, lineHeight = 18.sp,
                    maxLines = 1, overflow = if (chat.distinction.isBlank()) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis)
            }
        }
        Box {
            IconButton({ options = true }, Modifier.semantics {
                contentDescription = context.getString(R.string.vi_sidebar_options, chat.title)
            }) { Glyph("options", ink.copy(alpha = .69f), Modifier.size(19.dp)) }
            if (options && !modal) androidx.activity.compose.BackHandler { options = false }
            AnchoredMenu(options, { options = false }, focusable = modal) {
                DisposableEffect(chat.id) {
                    val release=holdMenu {
                        val open=options
                        if (open) options=false
                        open
                    }
                    onDispose { release() }
                }
                val pinned=remember(chat.id) { chat.pinned }
                Column(Modifier.widthIn(max=244.dp).padding(horizontal=16.dp,vertical=8.dp)){
                    Text(chat.title,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                    Text(chat.identityLine(),maxLines=2,overflow=TextOverflow.Ellipsis,
                        color=ink.copy(alpha=.72f),fontSize=13.sp,lineHeight=18.sp)
                }
                HorizontalDivider()
                if(chat.expandable && chat.parent.isNotEmpty())DropdownMenuItem(
                    text={Text(context.getString(R.string.vi_sidebar_parent_menu, chat.parentTitle),maxLines=2,overflow=TextOverflow.Ellipsis)},
                    onClick={if(options){options=false;onParent()}})
                DropdownMenuItem(text={ Text(if(pinned) (context.getString(R.string.vi_sidebar_unpin)) else (context.getString(R.string.vi_sidebar_pin))) },
                    leadingIcon={ Glyph("pin",ink,Modifier.size(20.dp)) },onClick={if(options){options=false;onPin()}})
                val reference = referenceState()
                if (reference >= 0) DropdownMenuItem(
                    text = {
                        Text(if (reference == 1) {
                            context.getString(R.string.vi_sidebar_unlink)
                        } else context.getString(R.string.vi_sidebar_link))
                    },
                    leadingIcon = { Glyph("layers", ink, Modifier.size(20.dp)) },
                    onClick = { options = false; onReference(reference == 0) })
                DropdownMenuItem(
                    text = { Text(context.getString(R.string.vi_sidebar_rename)) },
                    leadingIcon = { Glyph("new", ink, Modifier.size(20.dp)) },
                    onClick = { options = false; onRename() })
                DropdownMenuItem(
                    text = { Text(context.getString(R.string.vi_sidebar_copy_id)) },
                    leadingIcon = { Glyph("copy", ink, Modifier.size(20.dp)) },
                    onClick = { options = false; onCopyId() })
                DropdownMenuItem(
                    text = { Text(context.getString(R.string.vi_sidebar_delete), color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Glyph("delete", MaterialTheme.colorScheme.error, Modifier.size(20.dp)) },
                    onClick = { options = false; onDelete() })
            }
        }
    }
}

internal fun Main.copyTraceId(label: String, id: String?) {
    if (id.isNullOrBlank()) {
        message(this.getString(R.string.vi_sidebar_id_missing, label))
        return
    }
    val clipboard = getSystemService(android.content.ClipboardManager::class.java)
    val copied = clipboard != null && runCatching {
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, id))
    }.isSuccess
    if (!copied) message(this.getString(R.string.vi_sidebar_copy_failed, label))
    else if (android.os.Build.VERSION.SDK_INT < 33) message(this.getString(R.string.vi_sidebar_copied, label))
}
