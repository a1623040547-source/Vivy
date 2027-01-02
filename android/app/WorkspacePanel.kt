package app.vivy.android

import android.text.format.DateUtils
import androidx.compose.animation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

internal class WorkspacePanel(private val host: Main) {
    private val space = host.space
    private val thread = host.thread
    private val zh get() = host.resources.configuration.locales[0].language == "zh"
    private fun runAction(action: () -> Unit) {
        if (host.isFinishing || host.isDestroyed || host.thread != thread) return
        try {
            action()
        } catch (_: Exception) {
            host.message(host.getString(R.string.vi_workspace_retry_folder))
        }
    }

    @Composable
    private fun WatchChat(screen: AppPage) {
        val chats = host.sessions.observe()
        LaunchedEffect(chats) { if (host.thread != thread) screen.dismiss() }
    }

    @Composable
    private fun Line(label: String, hint: String = "", icon: String = "layers",
                     navigate: Boolean = false, showFullTitle: Boolean = false, action: () -> Unit) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = action).heightIn(min = 60.dp).padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                if (icon == "folder") FolderIcon()
                else Glyph(icon, MaterialTheme.colorScheme.onSurface, Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium,
                    maxLines = if (showFullTitle) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                if (hint.isNotEmpty()) Text(hint, fontSize = 13.sp, lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (navigate) Chevron()
        }
    }

    @Composable
    private fun Chevron() {
        Glyph("arrow", MaterialTheme.colorScheme.onSurface.copy(alpha = .45f),
            Modifier.size(17.dp).rotate(-90f))
    }

    @Composable
    private fun Section(label: String) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp).semantics { heading() })
    }

    @Composable
    private fun Note(text: String) {
        Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    @Composable
    private fun FolderIcon() {
        val color = MaterialTheme.colorScheme.onSurface
        Canvas(Modifier.size(20.dp)) {
            val u = size.width / 24f
            val folder = Path().apply {
                moveTo(2 * u, 6 * u)
                quadraticTo(2 * u, 4 * u, 4 * u, 4 * u)
                lineTo(9 * u, 4 * u)
                lineTo(12 * u, 7 * u)
                lineTo(20 * u, 7 * u)
                quadraticTo(22 * u, 7 * u, 22 * u, 9 * u)
                lineTo(22 * u, 18 * u)
                quadraticTo(22 * u, 20 * u, 20 * u, 20 * u)
                lineTo(4 * u, 20 * u)
                quadraticTo(2 * u, 20 * u, 2 * u, 18 * u)
                close()
            }
            drawPath(folder, color, style = Stroke(1.8f * u, join = StrokeJoin.Round))
        }
    }

    private fun stamp(entry: SpaceHistory.Entry): String =
        DateUtils.formatDateTime(host, entry.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME) +
            if (entry.sent) "" else " · " + host.getString(R.string.vi_workspace_local)

    private data class Choice(val title:String, val path:String, val scope:String, val chat:String)
    private val dispatcher = host.workspace.asCoroutineDispatcher()

    @Composable
    fun currentTitle(fallback: String, initial:String=""): Pair<String,String> {
        val tick = space.observe()
        val path = remember(tick) { WorkspacePath.resolve(space.currentProject()) }
        if (path.host() && path.root.isEmpty()) return fallback to ""
        var label by remember(path) {
            // The installed manifest is already in memory. Resolve just this name before
            // the first frame without scanning the library or opening storage on the UI thread.
            val key=path.root+"skill.json"
            val local=if(path.host() && SkillAssembly.appId(key)!=null) runCatching {
                val manifest=JSONObject(host.versions.live.getString(key))
                if (zh) manifest.optString("nameZh").ifBlank { manifest.getString("name") } else manifest.getString("name")
            }.getOrNull() else null
            mutableStateOf(if(local!=null) local to "Vivy" else
                initial.ifBlank { if(path.host()) path.leaf() else host.getString(R.string.vi_workspace_project) } to "")
        }
        LaunchedEffect(path,tick) {
            val resolved = withContext(dispatcher) {
                runCatching {
                    val target = space.target()
                    if (target.optBoolean("deleted")) return@runCatching host.getString(R.string.vi_workspace_deleted) to path.leaf()
                    if (target.optBoolean("unavailable")) return@runCatching null
                    if (path.host()) {
                        val member = host.skills.library.installed().firstOrNull { it.workspace == path.path }
                        return@runCatching (member?.name ?: path.leaf()) to "Vivy"
                    }
                    val name = target.getString("name")
                    if (path.root.isNotEmpty() || (space.localProjects()+space.rows(null,false))
                        .count { it.item.startsWith("app/") && it.title == name } > 1) name to listOf(path.project,path.root.trimEnd('/').substringAfterLast('/')).filter { it.isNotEmpty() }.joinToString(" · ")
                    else name to ""
                }.getOrNull()
            }
            label = resolved ?: (host.getString(R.string.vi_workspace_unavailable) to path.leaf())
        }
        return label
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun Choose(dismiss: () -> Unit) {
        val tick = space.observe()
        val current = WorkspacePath.resolve(space.currentProject()).path
        var detached by remember(tick) { mutableStateOf(false) }
        val sessions = host.sessions
        var choices by remember(tick) { mutableStateOf<List<Choice>?>(null) }
        LaunchedEffect(tick) {
            val data = withContext(dispatcher) {
                val rows = buildList {
                    fun addPath(label:String,path:String,scope:String) {
                        add(Choice(label,path,scope,sessions.latest(path,scope)))
                    }
                    addPath("Vivy",WorkspacePath.HOST,WorkspacePath.HOST)
                    for (e in space.localProjects()) if(e.item.startsWith("app/"))
                        addPath(e.title,"/local/"+e.item.substring(4),WorkspacePath.DEVICE)
                    val scope = space.sharedScope()
                    if(scope.isNotEmpty()) for(e in space.rows(null,false)) if(e.item.startsWith("app/"))
                        addPath(e.title,"/shared/"+e.item.substring(4),scope)
                }.distinctBy { it.path }
                rows
            }
            detached=withContext(dispatcher) { runCatching { space.target().optBoolean("unavailable") }.getOrDefault(true) }
            choices=data
        }
        val active = currentTitle("Vivy")
        AnchoredMenu(true, dismiss, Modifier.width(304.dp).heightIn(max=456.dp)) {
            Column(Modifier.padding(horizontal=16.dp)){
                Text(host.getString(R.string.vi_workspace_switch),fontSize=14.sp,modifier=Modifier.padding(vertical=8.dp),
                    color=MaterialTheme.colorScheme.onSurfaceVariant,fontWeight=FontWeight.SemiBold)
                Line(active.first,listOf(host.getString(R.string.vi_workspace_current_chat),active.second).filter{it.isNotBlank()}.joinToString(" · "),"folder") { dismiss() }
                if (choices==null) LinearProgressIndicator(Modifier.fillMaxWidth())
                for (item in choices.orEmpty().filter { detached || it.path != current }) {
                    val action = if(item.chat.isEmpty()) host.getString(R.string.vi_workspace_new_chat) else host.getString(R.string.vi_workspace_latest)
                    val duplicate=choices.orEmpty().count{it.title==item.title}>1
                    val context=when{
                        duplicate -> item.path.substringAfterLast('/')
                        item.path.startsWith("/shared/") -> host.getString(R.string.vi_workspace_shared)
                        else -> ""
                    }
                    Line(item.title,listOf(action,context).filter{it.isNotBlank()}.joinToString(" · "),"folder") {
                        runAction {
                            if (item.path.startsWith("/shared/") && item.scope != space.sharedScope())
                                error("Workspace disconnected")
                            if (sessions.available()) {
                                dismiss()
                                if (item.chat.isEmpty()) sessions.fresh(item.path) else sessions.follow(item.chat)
                            }
                        }
                    }
                }
                HorizontalDivider()
                Line(host.getString(R.string.vi_workspace_manage),navigate=true) { dismiss(); show() }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    fun show() {
        if (host.thread != thread) return
        if (space.connected() && !space.syncing) space.sync(false)
        host.pages.open(host.getString(R.string.vi_workspace_title), scroll=false, action = {
            IconButton({ create(true) },Modifier.semantics { contentDescription=host.getString(R.string.vi_workspace_create_android) }) {
                Glyph("add",MaterialTheme.colorScheme.onSurface)
            }
        }) { screen ->
            WatchChat(screen)
            val tick = space.observe()
            var projectsLoaded by remember { mutableStateOf(false) }
            var projects by remember { mutableStateOf<List<SpaceHistory.Entry>>(emptyList()) }
            var active by remember { mutableStateOf("") }
            var expanded by remember { mutableStateOf("") }
            var menu by remember { mutableStateOf<SpaceHistory.Entry?>(null) }
            var vivy by remember { mutableStateOf(false) }
            var chats by remember(expanded) { mutableStateOf<List<SharedSpace.ProjectChat>?>(null) }
            LaunchedEffect(expanded,tick) {
                chats=null
                if(expanded.isNotEmpty()) chats=withContext(Dispatchers.IO){ space.projectChats(expanded) }
            }
            var projectCount by remember { mutableIntStateOf(0) }
            val scope = rememberCoroutineScope()
            LaunchedEffect(tick) {
                val data = withContext(Dispatchers.IO) {
                    val mount = runCatching { space.target().takeUnless { it.optBoolean("unavailable") }
                        ?.let { WorkspacePath.resolve(it.getString("path")).mount } }.getOrNull().orEmpty()
                    mount to space.localProjects().sortedByDescending { mount=="/local/"+it.item.substringAfter('/') }
                }
                active=data.first
                projects=data.second
                projectsLoaded=true
            }
            val rows=remember(projects,active) {
                projects.map<SpaceHistory.Entry,SpaceHistory.Entry?> { it }.toMutableList().apply {
                    add(if(isEmpty() || !active.startsWith("/local/")) 0 else 1,null)
                }
            }
            val names=remember(projects){projects.groupingBy { it.title }.eachCount()}
            val duplicates=remember(chats){chats.orEmpty().groupingBy { it.title().trim().take(18) }.eachCount()}
            val date=remember { java.text.SimpleDateFormat("MM-dd HH:mm:ss",java.util.Locale.getDefault()) }
            LazyColumn(Modifier.fillMaxSize()) {
                item("heading"){
                    Section(host.getString(R.string.vi_workspace_device))
                    if (active.isEmpty() && space.currentProject().isNotEmpty())
                        Note(host.getString(R.string.vi_workspace_missing_chat_folder))
                    else if (projectsLoaded && projects.isEmpty())
                        Note(host.getString(R.string.vi_workspace_first_project))
                }
                val split=rows.indexOfFirst { (it?.let { e -> "/local/"+e.item.substringAfter('/') } ?: WorkspacePath.HOST)==expanded }
                fun androidx.compose.foundation.lazy.LazyListScope.projectsRange(from:Int,to:Int){
                  items(to-from,key={i->rows[i+from]?.item ?: WorkspacePath.HOST}){i->
                    val entry=rows[i+from]
                    val mount=if(entry==null) WorkspacePath.HOST else "/local/"+entry.item.substringAfter('/')
                    val title=entry?.title ?: host.getString(R.string.vi_workspace_source)
                    val duplicate=entry!=null && (names[title] ?: 0)>1
                    val hint=listOfNotNull(if(active==mount)host.getString(R.string.vi_workspace_current) else null,
                        if(duplicate)mount.substringAfterLast('/') else null).joinToString(" · ")
                    Column(Modifier.animateItem()) {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                Line(title,hint,"folder",showFullTitle=expanded==mount) { expanded=if(expanded==mount)"" else mount }
                            }
                            Box {
                            IconButton({
                                if (entry==null) vivy=true else scope.launch {
                                    projectCount=withContext(Dispatchers.IO){space.projectChats(mount).size}
                                    menu=entry
                                }
                            },Modifier.semantics{contentDescription=host.getString(R.string.vi_workspace_project_options, title)}) {
                                Glyph("options",MaterialTheme.colorScheme.onSurface)
                            }
                            if (entry==null) AnchoredMenu(vivy,{vivy=false}) {
                                val build=Delivery.latestHost(host)
                                if(build>0) DropdownMenuItem(text={Text(host.getString(R.string.vi_workspace_save_build, build))},
                                    leadingIcon={Glyph("file",MaterialTheme.colorScheme.onSurface)},onClick={
                                        vivy=false
                                        runAction { Delivery.saveHostAs(host) }
                                    })
                                DropdownMenuItem(text={Text(host.getString(R.string.vi_workspace_records))},leadingIcon={Glyph("file",MaterialTheme.colorScheme.onSurface)},onClick={
                                    vivy=false
                                    scope.launch {
                                        val records=withContext(Dispatchers.IO) { runCatching {space.localAcceptance()} }
                                        runAction { acceptanceRecords(records.getOrThrow()) }
                                    }
                                })
                            } else if(menu?.item==entry.item) LocalActions(entry,projectCount,{menu=null}) { screen.dismiss() }
                            }
                        }
                        CollapseBody(expanded==mount) {
                            Column(Modifier.padding(start=18.dp)) {
                                Line(host.getString(R.string.vi_workspace_new_chat),icon="add") { runAction { host.sessions.fresh(mount) } }
                                Line(host.getString(R.string.vi_workspace_subfolder),icon="folder",navigate=true) { folders(mount) }
                                if(chats?.isEmpty()==true) Note(host.getString(R.string.vi_workspace_empty_chats))
                            }
                        }
                    }
                  }
                }
                if(split<0)projectsRange(0,rows.size) else {
                    projectsRange(0,split+1)
                    items(chats.orEmpty(),key={"chat:"+it.id()}) { chat->
                        val label=chat.title().trim()
                        val stamp=if((duplicates[label.take(18)] ?: 0)>1 || label.length>32)
                            date.format(java.util.Date(chat.updated())) else ""
                        val hint=listOf(stamp,chat.folder().substringAfterLast('/')).filter { it.isNotBlank() }.joinToString(" · ")
                        Box(Modifier.animateItem().padding(start=18.dp)){
                            Line(label.ifBlank { host.getString(R.string.vi_workspace_untitled) },hint,icon="file") {
                                runAction {host.sessions.follow(chat.id())}
                            }
                        }
                    }
                    projectsRange(split+1,rows.size)
                }
                item("shared"){
                    Column {
                        HorizontalDivider()
                        Line(host.getString(R.string.vi_workspace_shared_title),if(space.connected()) space.name else
                            host.getString(R.string.vi_workspace_share_help),"layers",navigate=true){shared{screen.dismiss()}}
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun LocalActions(entry:SpaceHistory.Entry, count:Int, close:()->Unit, exit:()->Unit) {
        var action by remember {mutableStateOf("")}
        var value by remember {mutableStateOf(entry.title)}
        var error by remember {mutableStateOf("")}
        var saving by remember {mutableStateOf(false)}
        val pkg=entry.item.substringAfter('/')
        val scope=rememberCoroutineScope()
        fun save() {
            val next=if(action=="delete") null else value.trim()
            if(saving || next!=null && next.isEmpty())return
            saving=true
            scope.launch {
                val result=withContext(dispatcher) { runCatching {space.editLocal(entry,next,count)} }
                saving=false
                if(result.isSuccess)close()
                else error=if(result.exceptionOrNull() is IllegalStateException)
                    host.getString(R.string.vi_workspace_busy)
                else host.getString(R.string.vi_workspace_changed)
            }
        }
        if(action.isEmpty()) {
            AnchoredMenu(true,close) {
                Column(Modifier.width(254.dp).padding(horizontal=16.dp)) {
                    Line(host.getString(R.string.vi_workspace_rename),icon="edit"){action="rename"}
                    Line(host.getString(R.string.vi_workspace_build),icon="send"){runAction{
                        if(host.running||host.busy||host.hasCandidate())host.message(host.getString(R.string.vi_workspace_finish_first))
                        else {space.buildLocal(entry);close();exit()}
                    }}
                    val pkg=entry.item.substringAfter('/')
                    if(host.projectBuild.available(WorkspacePath.DEVICE,pkg,entry.rev))
                        Line(host.getString(R.string.vi_workspace_save_apk),icon="file"){runAction{
                            host.projectBuild.saveAs(WorkspacePath.DEVICE,pkg,entry.rev)
                            close()
                        }}
                    Line(host.getString(R.string.vi_workspace_export_zip),icon="file"){runAction{space.exportLocal(entry);close()}}
                    HorizontalDivider()
                    TextButton({action="delete"},Modifier.fillMaxWidth().heightIn(min=56.dp)) {
                        Text(host.getString(R.string.vi_workspace_delete_local),Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.error)
                    }
                }
            }
        } else {
            val deleting=action=="delete"
            AlertDialog(onDismissRequest={if(!saving)close()},containerColor=MaterialTheme.colorScheme.surface,
                title={Text(if(deleting)host.getString(R.string.vi_workspace_delete_confirm) else host.getString(R.string.vi_workspace_rename))},
                text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    if(deleting){
                        Text(entry.title,fontWeight=FontWeight.SemiBold)
                        Text("/local/$pkg")
                        Text(host.getString(R.string.vi_workspace_delete_warning))
                        OutlinedButton({runAction{space.exportLocal(entry);close()}},Modifier.fillMaxWidth(),enabled=!saving){
                            Text(host.getString(R.string.vi_workspace_export_first))
                        }
                    } else {
                        OutlinedTextField(value,{if(it.length<=48)value=it},singleLine=true,enabled=!saving,
                            label={Text(host.getString(R.string.vi_workspace_project_name))},keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),
                            keyboardActions=KeyboardActions(onDone={save()}))
                        Text(host.getString(R.string.vi_workspace_rename_note))
                    }
                    if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
                }},
                dismissButton={TextButton(close,enabled=!saving){Text(host.getString(R.string.vi_workspace_cancel))}},
                confirmButton={TextButton(::save,enabled=!saving&&(deleting||value.isNotBlank())){
                    if(deleting)Text(host.getString(R.string.vi_workspace_delete),color=MaterialTheme.colorScheme.error)
                    else Text(host.getString(R.string.vi_workspace_save))
                }})
        }
    }

    @Composable
    private fun ProjectRow(entry: SpaceHistory.Entry, exit: () -> Unit) {
        val path = "/shared/" + entry.item.substringAfter('/')
        val hint = entry.item.substringAfter('/') + if (entry.sent) "" else " · " + host.getString(R.string.vi_workspace_local)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Line(entry.title, hint, "folder") { folders(path) }
            }
            val label = host.getString(R.string.vi_workspace_details) + " · " + entry.title
            IconButton({ details(entry, false, exit) }, Modifier.semantics { contentDescription = label }) {
                Glyph("options", MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(20.dp))
            }
        }
    }

    private fun folders(initial: String) {
        val root = runCatching { WorkspacePath.resolve(initial).mount }.getOrElse {
            host.message(host.getString(R.string.vi_workspace_missing_folder))
            return
        }
        host.pages.open(host.getString(R.string.vi_workspace_choose), scroll = false) { screen ->
            WatchChat(screen)
            val tick = space.observe()
            var path by remember { mutableStateOf(initial) }
            fun foldersAt(path: String) = runCatching { space.folders(path) }.getOrNull()
            val children = remember(path, tick) { foldersAt(path) }
            fun up() {
                if (path == root) screen.dismiss() else path = path.substringBeforeLast('/')
            }
            SideEffect { screen.onBack = if (path == root) null else ::up }
            val positions = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            AnimatedContent(path, modifier = Modifier.fillMaxWidth().weight(1f), transitionSpec = {
                val direction = if (targetState.length > initialState.length) 1 else -1
                (slideInHorizontally { direction * it } togetherWith
                    slideOutHorizontally { -direction * it }).using(null)
            }, label = "folder") { folderPath ->
                val rows = remember(folderPath, tick) { if (folderPath == path) children else foldersAt(folderPath) }
                positions.SaveableStateProvider(folderPath) {
                LazyColumn(Modifier.fillMaxSize()) {
                    item {
                        Text(folderPath, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        if (folderPath != root) Line(host.getString(R.string.vi_workspace_parent), icon = "send") { up() }
                    }
                    when {
                        rows == null -> item {
                            Note(host.getString(R.string.vi_workspace_disconnected))
                        }
                        rows.isEmpty() -> item { Note(host.getString(R.string.vi_workspace_no_subfolders)) }
                        else -> items(rows, key = { it }) { folder ->
                            Line(folder, icon = "folder", navigate = true) { if (path == folderPath) path = "$folderPath/$folder" }
                        }
                    }
                }
                }
            }
            Button(onClick = { runAction { host.sessions.fresh(path) } }, enabled = children != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(host.getString(R.string.vi_workspace_start_here))
            }
        }
    }

    private fun shared(exit: () -> Unit) {
        host.pages.open(host.getString(R.string.vi_workspace_shared_title), paged=true) { screen ->
            val tick = space.observe()
            WatchChat(screen)
            var heads by remember { mutableStateOf<List<SpaceHistory.Entry>>(emptyList()) }
            LaunchedEffect(tick) { heads=withContext(Dispatchers.IO){space.rows(null,false)} }
            if (!space.connected()) {
                Column(Modifier.padding(horizontal = PageGutter), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Note(host.getString(R.string.vi_workspace_sharing_warning))
                    if (space.status.isNotEmpty()) Note(space.status)
                    Button({ runAction { space.pick(true) } }, Modifier.fillMaxWidth(), enabled = !space.syncing) {
                        Text(host.getString(R.string.vi_workspace_choose_shared))
                    }
                }
            } else {
                Row(Modifier.padding(horizontal = PageGutter), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(space.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Note(if (space.syncing) host.getString(R.string.vi_workspace_syncing) else space.status)
                    }
                    TextButton({ runAction { space.sync(true) } }, enabled = !space.syncing) { Text(host.getString(R.string.vi_workspace_sync)) }
                    TextButton({
                        confirm(host.getString(R.string.vi_workspace_disconnect_title),
                            host.getString(R.string.vi_workspace_disconnect_note)) { space.disconnect() }
                    }, enabled = !space.syncing) { Text(host.getString(R.string.vi_workspace_disconnect)) }
                }
                PageTabs(listOf(host.getString(R.string.vi_workspace_projects),host.getString(R.string.vi_workspace_chats),host.getString(R.string.vi_workspace_files)),scrollContent=false) { page ->
                    val prefix = listOf("app/", "chat/", "file/")[page]
                    val rows = remember(heads,prefix){heads.filter { it.item.startsWith(prefix) || page == 0 && it.item == "vivy" }}
                    val counts=remember(rows){rows.groupingBy { it.item }.eachCount()}
                    LazyColumn(Modifier.fillMaxSize()){
                    item("actions"){Column {
                    when (page) {
                        0 -> {
                            Line(host.getString(R.string.vi_workspace_create_android), icon = "add", navigate = true) { create(false) }
                            Line(host.getString(R.string.vi_workspace_save_source),host.getString(R.string.vi_workspace_current_only),"layers") {
                                confirm(host.getString(R.string.vi_workspace_save_source_title),host.getString(R.string.vi_workspace_source_warning)) { space.shareApp() }
                            }
                        }
                        1 -> {
                            Line(host.getString(R.string.vi_workspace_share_chat),host.getString(R.string.vi_workspace_text_snapshot),"add") {
                                if (host.sessions.count() == 0) host.message(host.getString(R.string.vi_workspace_empty_chat))
                                else confirm(host.getString(R.string.vi_workspace_share_chat_title),
                                    host.getString(R.string.vi_workspace_chat_warning)) { space.shareChat() }
                            }
                        }
                        2 -> Line(host.getString(R.string.vi_workspace_add_file), host.getString(R.string.vi_workspace_limit), "add") {
                            if (space.syncing) host.message(host.getString(R.string.vi_workspace_busy_files))
                            else runAction { space.pick(false) }
                        }
                    }
                    if (rows.isNotEmpty()) HorizontalDivider()
                    }}
                    items(rows,key={it.rev}) { entry ->
                        val app = entry.item.startsWith("app/")
                        val conflict = app && (counts[entry.item] ?: 0) > 1
                        val hint = when {
                            conflict -> host.getString(R.string.vi_workspace_conflict) + " · " + entry.rev.take(7)
                            else -> stamp(entry)
                        }
                        if (app && !conflict) ProjectRow(entry) { screen.dismiss(); exit() }
                        else Line(entry.title, hint, if (app) "layers" else if (page == 1) "new" else "file") {
                            when (page) {
                                0 -> details(entry, conflict) { screen.dismiss(); exit() }
                                1 -> runAction { if (space.chat(entry)) exit() }
                                2 -> runAction { space.export(entry) }
                            }
                        }
                    }
                    }
                }
            }
        }
    }

    private fun confirm(title: String, message: String, action: () -> Unit) {
        DialogStyle.builder(host).setTitle(title).setMessage(message)
            .setNegativeButton(host.getString(R.string.vi_workspace_cancel), null)
            .setPositiveButton(host.getString(R.string.vi_workspace_continue)) { _, _ -> runAction(action) }.show()
    }

    private fun acceptanceRecords(local: List<JSONObject>) {
        host.pages.open(host.getString(R.string.vi_workspace_records),scroll=false) { screen ->
            WatchChat(screen)
            val tick = space.observe()
            var shared by remember { mutableStateOf<List<SpaceHistory.Entry>>(emptyList()) }
            LaunchedEffect(tick){shared=withContext(Dispatchers.IO){
                space.rows(null, false).filter { it.item.startsWith(SpaceAcceptance.PREFIX) }.distinctBy { it.item }
            }}
            LazyColumn(Modifier.fillMaxSize()){
                item { Section(host.getString(R.string.vi_acceptance_scope)) }
                if (local.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(top=24.dp,bottom=28.dp),
                        verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        Glyph("file",MaterialTheme.colorScheme.onSurfaceVariant,Modifier.size(28.dp))
                        Text(host.getString(R.string.vi_acceptance_empty),
                            style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.SemiBold)
                        Text(host.getString(R.string.vi_acceptance_created),
                            style=MaterialTheme.typography.bodyLarge, color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(local) { row ->
                    val at=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT).format(java.util.Date(row.optLong("recordedAt")))
                    Line(buildLabel(row)+" · "+at,
                        listOf(stageLabel(row),row.optString("conversation")).filter{it.isNotBlank()}.joinToString(" · "), "file", navigate = true) {
                        acceptanceDetails(row, true)
                    }
                }
            if (shared.isNotEmpty()) item {
                HorizontalDivider()
                Note(host.getString(R.string.vi_workspace_snapshot_note))
            }
            items(shared,key={it.rev}) { entry ->
                Line(entry.title, stamp(entry), "file", navigate = true) { runAction { acceptanceDetails(space.sharedAcceptance(entry), false) } }
            }
            }
        }
    }

    private fun buildLabel(row: JSONObject): String {
        val name = AppIdentity.LABEL
        return "$name · Build " + row.optInt("build")
    }

    private fun stageLabel(row: JSONObject): String = when (row.optString("stage")) {
        "built" -> host.getString(R.string.vi_workspace_checks)
        "verified" -> host.getString(R.string.vi_workspace_passed)
        "failedChecks" -> host.getString(R.string.vi_workspace_failed)
        else -> host.getString(R.string.vi_workspace_evidence)
    }

    private fun acceptanceDetails(row: JSONObject, local: Boolean) {
        host.pages.open(buildLabel(row), action={ screen ->
            if(local && row.optString("workspace").isNotEmpty()) {
                space.observe()
                IconButton({
                confirm(host.getString(R.string.vi_workspace_share_record_title),
                    host.getString(R.string.vi_workspace_record_warning)) {
                    space.shareAcceptance(row)
                    screen.dismiss()
                }
                },Modifier.semantics{contentDescription=host.getString(R.string.vi_workspace_share_snapshot)},enabled=!space.syncing){
                    Glyph("share",MaterialTheme.colorScheme.onSurface)
                }
            }
        }) { screen ->
            WatchChat(screen)
            if (!local) Note(host.getString(R.string.vi_workspace_shared_copy))
            Note(stageLabel(row))
            Text(row.optString("conversation"),style=MaterialTheme.typography.titleMedium)
            val items = row.getJSONArray("items")
            repeat(items.length()) { i ->
                val item = items.getJSONObject(i)
                val status = when (item.optString("status")) {
                    "covered" -> host.getString(R.string.vi_workspace_covered)
                    "failed" -> host.getString(R.string.vi_workspace_check_failed)
                    "pending" -> host.getString(R.string.vi_workspace_pending)
                    "unverified" -> host.getString(R.string.vi_workspace_unverified)
                    else -> host.getString(R.string.vi_workspace_unknown)
                }
                Column {
                    Text("${i + 1}. " + item.optString("text"))
                    Note(status)

                }
            }
            Disclosure(host.getString(R.string.vi_workspace_technical)) {
                repeat(items.length()) { i ->
                    val item=items.getJSONObject(i)
                    val evidence = item.getJSONArray("evidence")
                    repeat(evidence.length()) { j ->
                        val sample = evidence.getJSONObject(j)
                        Note("${i + 1}. " + listOf("op", "selector", "status").map { sample.optString(it) }
                            .filter { it.isNotBlank() }.joinToString(" · "))
                    }
                }
                Text(row.optString("goal"))
                for(key in listOf("source","job","id","parent")) if(row.optString(key).isNotBlank()) Note("$key · "+row.optString(key))
            }
        }
    }

    private fun create(local: Boolean) {
        host.pages.open(host.getString(R.string.vi_workspace_create_android), scroll = false) { screen ->
            WatchChat(screen)
            val focus = LocalFocusManager.current
            val nameField = remember { FocusRequester() }
            val idField = remember { FocusRequester() }
            var title by remember { mutableStateOf("") }
            var id by remember { mutableStateOf("") }
            var nameError by remember { mutableStateOf(false) }
            var idError by remember { mutableStateOf<String?>(null) }

            fun createProject() {
                if (!screen.isShowing || host.thread != thread) return
                if (title.isBlank()) {
                    nameError = true
                    nameField.requestFocus()
                    return
                }
                if (!ProjectBuild.validId(id)) {
                    idError = host.getString(R.string.vi_workspace_package_example)
                    idField.requestFocus()
                    return
                }
                try {
                    if (local) space.createLocal(title, id) else space.create(title, id)
                } catch (_: Exception) {
                    idError = host.getString(R.string.vi_workspace_package_unavailable)
                    idField.requestFocus()
                    return
                }
                focus.clearFocus()
                screen.dismiss()
                runAction { host.sessions.fresh((if (local) "/local/" else "/shared/") + id) }
            }

            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Note(if (local) host.getString(R.string.vi_workspace_local_project)
                    else host.getString(R.string.vi_workspace_new_project))
                OutlinedTextField(title, { if (it.length <= 48) title = it; nameError = false },
                    label = { Text(host.getString(R.string.vi_workspace_app_name)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(nameField).testTag("projectName"),
                    shape = RoundedCornerShape(16.dp), isError = nameError,
                    supportingText = if (nameError) { { Text(host.getString(R.string.vi_workspace_missing_name)) } } else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { idField.requestFocus() }))
                OutlinedTextField(id, { id = it.trim(); idError = null },
                    label = { Text(host.getString(R.string.vi_workspace_package_id)) }, placeholder = { Text("com.example.app") },
                    modifier = Modifier.fillMaxWidth().focusRequester(idField).testTag("projectPackage"),
                    singleLine = true, shape = RoundedCornerShape(16.dp), isError = idError != null,
                    supportingText = { Text(idError ?: host.getString(R.string.vi_workspace_package_note)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                        autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { createProject() }))
            }
            Button(onClick = ::createProject,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("createProject")) {
                Text(host.getString(R.string.vi_workspace_create))
            }
        }
    }

    private fun details(entry: SpaceHistory.Entry, conflict: Boolean, exit: () -> Unit) {
        val app = entry.item.startsWith("app/")
        host.pages.open(entry.title) { screen ->
            WatchChat(screen)
            var history by remember { mutableStateOf(false) }
            val id = entry.item.substringAfter("/")
            Note((if (app) "$id · " else "") + stamp(entry) + " · " + entry.rev.take(7))
            Column {
                if (conflict) {
                    Line(host.getString(R.string.vi_workspace_keep),host.getString(R.string.vi_workspace_history_note)) {
                        confirm(host.getString(R.string.vi_workspace_conflict_title),host.getString(R.string.vi_workspace_use_revision)) {
                            if (space.choose(entry)) screen.dismiss()
                        }
                    }
                } else if (app) {
                    Line(host.getString(R.string.vi_workspace_build),host.getString(R.string.vi_workspace_signing_key),"send") {
                        runAction {
                            if (host.running || host.busy || host.hasCandidate()) {
                                host.message(host.getString(R.string.vi_workspace_build_wait))
                            } else {
                                space.build(entry)
                                screen.dismiss()
                                exit()
                            }
                        }
                    }
                }
                if(app && !conflict && host.projectBuild.available(space.sharedScope(),id,entry.rev))
                    Line(host.getString(R.string.vi_workspace_save_apk),icon="file") {
                        runAction {host.projectBuild.saveAs(space.sharedScope(),id,entry.rev)}
                    }
                Line(host.getString(R.string.vi_workspace_export_zip), icon = "file") {
                    runAction { space.export(entry) }
                }
                Line(host.getString(R.string.vi_workspace_history), icon = "layers") { history = !history }
                if (history) {
                    val revisions by produceState(emptyList<SpaceHistory.Entry>(),entry) {
                        value=withContext(Dispatchers.IO){space.rows(entry.item,true)}
                    }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max=360.dp)) {
                        items(revisions,key={it.rev}) { v ->
                            Line(stamp(v),v.rev.take(12), "file") {
                                if (!app || conflict || v.rev == entry.rev) runAction { space.export(v) }
                                else confirm(host.getString(R.string.vi_workspace_restore_title),host.getString(R.string.vi_workspace_restore_note)) {
                                    if (space.restore(v)) screen.dismiss()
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
internal fun ChatDestination(host:Main,id:String,original:Boolean=false) {
    val revision=host.sessions.observe()
    val dispatcher=remember(host) { host.workspace.asCoroutineDispatcher() }
    var exists by remember(id) { mutableStateOf<Boolean?>(null) }
    var title by remember(id) { mutableStateOf("") }
    LaunchedEffect(id,revision) {
        val pair=withContext(dispatcher) { host.sessions.exists(id) to host.sessions.titleForChat(id) }
        exists=pair.first
        title=pair.second
    }
    val running=host.requests.state(id)=="Running"
    val text=when {
        original && exists==false -> host.getString(R.string.vi_workspace_origin_deleted)
        original -> host.getString(R.string.vi_workspace_origin)
        exists==false -> host.getString(R.string.vi_workspace_destination_deleted)
        running -> host.getString(R.string.vi_workspace_progress)
        else -> host.getString(R.string.vi_workspace_destination)
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(MaterialTheme.colorScheme.onSurface.copy(alpha=.05f))
        .clickable(enabled=exists==true,role=Role.Button) { host.sessions.follow(id) }
        .padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text,fontWeight=FontWeight.Medium)
            if(!original && title.isNotBlank() && exists==true) Text(title,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,fontSize=14.sp,lineHeight=20.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(exists==true) Glyph("arrow",MaterialTheme.colorScheme.onSurface,Modifier.size(20.dp).rotate(-90f))
    }
}
