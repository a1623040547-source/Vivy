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
    private fun t(en: String, cn: String) = if (zh) cn else en
    private fun runAction(action: () -> Unit) {
        if (host.isFinishing || host.isDestroyed || host.thread != thread) return
        try {
            action()
        } catch (_: Exception) {
            host.message(t("Check the folder, revision and size, then try again.", "请检查目录授权、版本和大小后重试。"))
        }
    }

    @Composable
    private fun WatchChat(screen: AppPage) {
        val chats = host.sessions.observe()
        LaunchedEffect(chats) { if (host.thread != thread) screen.dismiss() }
    }

    @Composable
    private fun Line(label: String, hint: String = "", icon: String = "layers",
                     navigate: Boolean = false, action: () -> Unit) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = action).heightIn(min = 60.dp).padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                if (icon == "folder") FolderIcon()
                else Glyph(icon, MaterialTheme.colorScheme.onSurface, Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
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
            if (entry.sent) "" else t(" · Local", " · 仅本机")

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
                t(manifest.getString("name"),manifest.optString("nameZh").ifBlank { manifest.getString("name") })
            }.getOrNull() else null
            mutableStateOf(if(local!=null) local to "Vivy" else
                initial.ifBlank { if(path.host()) path.leaf() else t("Project","项目") } to "")
        }
        LaunchedEffect(path,tick) {
            val resolved = withContext(dispatcher) {
                runCatching {
                    val target = space.target()
                    if (target.optBoolean("deleted")) return@runCatching t("Project deleted","原项目已删除") to path.leaf()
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
            label = resolved ?: (t("Unavailable", "不可用") to path.leaf())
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
                Text(t("Switch workspace","切换工作空间"),fontSize=14.sp,modifier=Modifier.padding(vertical=8.dp),
                    color=MaterialTheme.colorScheme.onSurfaceVariant,fontWeight=FontWeight.SemiBold)
                Line(active.first,listOf(t("✓ Current chat","✓ 当前会话"),active.second).filter{it.isNotBlank()}.joinToString(" · "),"folder") { dismiss() }
                if (choices==null) LinearProgressIndicator(Modifier.fillMaxWidth())
                for (item in choices.orEmpty().filter { detached || it.path != current }) {
                    val action = if(item.chat.isEmpty()) t("New chat","新建会话") else t("Continue latest chat","继续最近会话")
                    val duplicate=choices.orEmpty().count{it.title==item.title}>1
                    val context=when{
                        duplicate -> item.path.substringAfterLast('/')
                        item.path.startsWith("/shared/") -> t("Shared","共享")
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
                Line(t("Manage workspace","管理工作空间"),navigate=true) { dismiss(); show() }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    fun show() {
        if (host.thread != thread) return
        if (space.connected() && !space.syncing) space.sync(false)
        host.pages.open(t("Workspace","工作空间"), scroll=false, action = {
            IconButton({ create(true) },Modifier.semantics { contentDescription=t("New Android project","新建 Android 项目") }) {
                Glyph("add",MaterialTheme.colorScheme.onSurface)
            }
        }) { screen ->
            WatchChat(screen)
            val tick = space.observe()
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
                    Section(t("On this device","本机项目"))
                    if (active.isEmpty() && space.currentProject().isNotEmpty())
                        Note(t("Current chat folder unavailable","当前会话目录不可用"))
                }
                val split=rows.indexOfFirst { (it?.let { e -> "/local/"+e.item.substringAfter('/') } ?: WorkspacePath.HOST)==expanded }
                fun androidx.compose.foundation.lazy.LazyListScope.projectsRange(from:Int,to:Int){
                  items(to-from,key={i->rows[i+from]?.item ?: WorkspacePath.HOST}){i->
                    val entry=rows[i+from]
                    val mount=if(entry==null) WorkspacePath.HOST else "/local/"+entry.item.substringAfter('/')
                    val title=entry?.title ?: t("Vivy source","Vivy 源码")
                    val duplicate=entry!=null && (names[title] ?: 0)>1
                    val hint=listOfNotNull(if(active==mount)t("✓ Current","✓ 当前") else null,
                        if(duplicate)mount.substringAfterLast('/') else null).joinToString(" · ")
                    Column(Modifier.animateItem()) {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                Line(title,hint,"folder") { expanded=if(expanded==mount)"" else mount }
                            }
                            Box {
                            IconButton({
                                if (entry==null) vivy=true else scope.launch {
                                    projectCount=withContext(Dispatchers.IO){space.projectChats(mount).size}
                                    menu=entry
                                }
                            },Modifier.semantics{contentDescription=t("Options for ","管理项目 ")+title}) {
                                Glyph("options",MaterialTheme.colorScheme.onSurface)
                            }
                            if (entry==null) AnchoredMenu(vivy,{vivy=false}) {
                                val build=Delivery.latestHost(host)
                                if(build>0) DropdownMenuItem(text={Text(t("Save APK #$build as…","另存 APK · 第 $build 版"))},
                                    leadingIcon={Glyph("file",MaterialTheme.colorScheme.onSurface)},onClick={
                                        vivy=false
                                        runAction { Delivery.saveHostAs(host) }
                                    })
                                DropdownMenuItem(text={Text(t("Acceptance records","验收记录"))},leadingIcon={Glyph("file",MaterialTheme.colorScheme.onSurface)},onClick={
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
                                Line(t("New chat","新建会话"),icon="add") { runAction { host.sessions.fresh(mount) } }
                                Line(t("Choose subfolder","选择子目录"),icon="folder",navigate=true) { folders(mount) }
                                if(chats?.isEmpty()==true) Note(t("No chats yet","尚无会话"))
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
                            Line(label.ifBlank { t("Untitled chat","未命名会话") },hint,icon="file") {
                                runAction {host.sessions.follow(chat.id())}
                            }
                        }
                    }
                    projectsRange(split+1,rows.size)
                }
                item("shared"){
                    Column {
                        HorizontalDivider()
                        Line(t("Shared workspace","共享空间"),if(space.connected()) space.name else
                            t("Share projects, chats and files","通过文件夹共享项目、会话和文件"),"layers",navigate=true){shared{screen.dismiss()}}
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
                    t("Finish the active task or export first.","请先结束此项目正在进行的任务或导出。")
                else t("Project changed. Reopen its menu.","项目已变化，请重新打开项目菜单。")
            }
        }
        if(action.isEmpty()) {
            AnchoredMenu(true,close) {
                Column(Modifier.width(254.dp).padding(horizontal=16.dp)) {
                    Line(t("Rename project","重命名项目"),icon="edit"){action="rename"}
                    Line(t("Build APK","构建 APK"),icon="send"){runAction{
                        if(host.running||host.busy||host.hasCandidate())host.message(t("Finish the current task first.","请先结束当前任务。"))
                        else {space.buildLocal(entry);close();exit()}
                    }}
                    val pkg=entry.item.substringAfter('/')
                    if(host.projectBuild.available(WorkspacePath.DEVICE,pkg,entry.rev))
                        Line(t("Save APK as…","另存 APK"),icon="file"){runAction{
                            host.projectBuild.saveAs(WorkspacePath.DEVICE,pkg,entry.rev)
                            close()
                        }}
                    Line(t("Export source ZIP","导出源码 ZIP"),icon="file"){runAction{space.exportLocal(entry);close()}}
                    HorizontalDivider()
                    TextButton({action="delete"},Modifier.fillMaxWidth().heightIn(min=56.dp)) {
                        Text(t("Delete local project","删除本机项目"),Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.error)
                    }
                }
            }
        } else {
            val deleting=action=="delete"
            AlertDialog(onDismissRequest={if(!saving)close()},containerColor=MaterialTheme.colorScheme.surface,
                title={Text(if(deleting)t("Delete this project?","删除这个项目？") else t("Rename project","重命名项目"))},
                text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    if(deleting){
                        Text(entry.title,fontWeight=FontWeight.SemiBold)
                        Text("/local/$pkg")
                        Text(t("All local source revisions will be deleted permanently. Existing chats keep their messages but lose this folder. Installed apps, exported files and signing keys stay.",
                            "永久删除本机源码和全部修订。保留已有会话的消息，但无法再使用此目录。已安装应用、已导出文件与签名密钥不受影响。"))
                        OutlinedButton({runAction{space.exportLocal(entry);close()}},Modifier.fillMaxWidth(),enabled=!saving){
                            Text(t("Export ZIP first","先导出源码 ZIP"))
                        }
                    } else {
                        OutlinedTextField(value,{if(it.length<=48)value=it},singleLine=true,enabled=!saving,
                            label={Text(t("Project name","项目名称"))},keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),
                            keyboardActions=KeyboardActions(onDone={save()}))
                        Text(t("Only the workspace name changes. The package ID, folder and app label stay the same.",
                            "只修改工作空间里的项目名，包名、目录和应用名称保持不变。"))
                    }
                    if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
                }},
                dismissButton={TextButton(close,enabled=!saving){Text(t("Cancel","取消"))}},
                confirmButton={TextButton(::save,enabled=!saving&&(deleting||value.isNotBlank())){
                    if(deleting)Text(t("Delete","删除"),color=MaterialTheme.colorScheme.error)
                    else Text(t("Save","保存"))
                }})
        }
    }

    @Composable
    private fun ProjectRow(entry: SpaceHistory.Entry, exit: () -> Unit) {
        val path = "/shared/" + entry.item.substringAfter('/')
        val hint = entry.item.substringAfter('/') + if (entry.sent) "" else t(" · Local", " · 仅本机")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Line(entry.title, hint, "folder") { folders(path) }
            }
            val label = t("Project details", "项目详情") + " · " + entry.title
            IconButton({ details(entry, false, exit) }, Modifier.semantics { contentDescription = label }) {
                Glyph("options", MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(20.dp))
            }
        }
    }

    private fun folders(initial: String) {
        val root = runCatching { WorkspacePath.resolve(initial).mount }.getOrElse {
            host.message(t("This folder is unavailable.", "此目录不可用。"))
            return
        }
        host.pages.open(t("Choose folder", "选择工作目录"), scroll = false) { screen ->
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
                        if (folderPath != root) Line(t("Parent folder", "上一级目录"), icon = "send") { up() }
                    }
                    when {
                        rows == null -> item {
                            Note(t("This folder is unavailable. Check the project or its connection.",
                                "此目录不可用，请检查项目或共享连接。"))
                        }
                        rows.isEmpty() -> item { Note(t("No subfolders", "没有子目录")) }
                        else -> items(rows, key = { it }) { folder ->
                            Line(folder, icon = "folder", navigate = true) { if (path == folderPath) path = "$folderPath/$folder" }
                        }
                    }
                }
                }
            }
            Button(onClick = { runAction { host.sessions.fresh(path) } }, enabled = children != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(t("New chat here", "在此目录新建会话"))
            }
        }
    }

    private fun shared(exit: () -> Unit) {
        host.pages.open(t("Shared workspace", "共享空间"), paged=true) { screen ->
            val tick = space.observe()
            WatchChat(screen)
            var heads by remember { mutableStateOf<List<SpaceHistory.Entry>>(emptyList()) }
            LaunchedEffect(tick) { heads=withContext(Dispatchers.IO){space.rows(null,false)} }
            if (!space.connected()) {
                Column(Modifier.padding(horizontal = PageGutter), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Note(t("Share selected projects, chats and files with other devices. Anyone with folder access can read them.",
                        "通过文件夹在设备间共享选定的项目、会话和文件。有目录权限的人都能读取这些内容。"))
                    if (space.status.isNotEmpty()) Note(space.status)
                    Button({ runAction { space.pick(true) } }, Modifier.fillMaxWidth(), enabled = !space.syncing) {
                        Text(t("Choose folder", "选择目录"))
                    }
                }
            } else {
                Row(Modifier.padding(horizontal = PageGutter), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(space.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Note(if (space.syncing) t("Syncing…", "正在同步…") else space.status)
                    }
                    TextButton({ runAction { space.sync(true) } }, enabled = !space.syncing) { Text(t("Sync", "同步")) }
                    TextButton({
                        confirm(t("Disconnect folder?", "断开目录？"),
                            t("Releases access on this device. Copies in the folder and the local cache remain.",
                                "撤销本应用对目录的授权。保留已分享的内容和本机缓存。")) { space.disconnect() }
                    }, enabled = !space.syncing) { Text(t("Disconnect","断开目录")) }
                }
                PageTabs(listOf(t("Projects","项目"),t("Chats","会话"),t("Files","文件")),scrollContent=false) { page ->
                    val prefix = listOf("app/", "chat/", "file/")[page]
                    val rows = remember(heads,prefix){heads.filter { it.item.startsWith(prefix) || page == 0 && it.item == "vivy" }}
                    val counts=remember(rows){rows.groupingBy { it.item }.eachCount()}
                    LazyColumn(Modifier.fillMaxSize()){
                    item("actions"){Column {
                    when (page) {
                        0 -> {
                            Line(t("New Android project", "新建 Android 项目"), icon = "add", navigate = true) { create(false) }
                            Line(t("Save Vivy source","保存 Vivy 源码"),t("Current version only","仅当前生效的版本"),"layers") {
                                confirm(t("Save source?","保存源码？"),t("The folder will contain the active source, including any secrets written into code.", "将当前源码存入目录，包括直接写进代码中的敏感内容。")) { space.shareApp() }
                            }
                        }
                        1 -> {
                            Line(t("Share current chat","分享当前会话"),t("Save a text snapshot","保存一份文字快照"),"add") {
                                if (host.sessions.count() == 0) host.message(t("This chat is empty.", "当前会话为空。"))
                                else confirm(t("Share this chat?", "分享此会话？"),
                                    t("All saved messages and the task status will be readable in this folder. Attachments and drafts stay local. Deleting this chat won't delete shared copies.",
                                      "目录中将保存所有已发送的文字消息与任务状态。附件和草稿保留在本机。删除本地会话不会删除已分享的副本。")) { space.shareChat() }
                            }
                        }
                        2 -> Line(t("Add a file", "添加文件"), t("Up to 1 MiB", "最大 1 MiB"), "add") {
                            if (space.syncing) host.message(t("Syncing files. Try again shortly.", "文件同步中，请稍后重试。"))
                            else runAction { space.pick(false) }
                        }
                    }
                    if (rows.isNotEmpty()) HorizontalDivider()
                    }}
                    items(rows,key={it.rev}) { entry ->
                        val app = entry.item.startsWith("app/")
                        val conflict = app && (counts[entry.item] ?: 0) > 1
                        val hint = when {
                            conflict -> t("Conflict","存在冲突") + " · " + entry.rev.take(7)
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
            .setNegativeButton(t("Cancel","取消"), null)
            .setPositiveButton(t("Continue","继续")) { _, _ -> runAction(action) }.show()
    }

    private fun acceptanceRecords(local: List<JSONObject>) {
        host.pages.open(t("Acceptance records", "验收记录"),scroll=false) { screen ->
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
                Note(t("Shared snapshots are for reference only. They cannot verify a local build.",
                    "目录中的共享快照仅供参考，不会改变本机验收结果。"))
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
        "built" -> t("Awaiting installation checks", "已构建，等待安装后实测")
        "verified" -> t("Verification passed", "验收通过")
        "failedChecks" -> t("Verification failed", "验收未通过")
        else -> t("More evidence needed", "仍需补充验证证据")
    }

    private fun acceptanceDetails(row: JSONObject, local: Boolean) {
        host.pages.open(buildLabel(row), action={ screen ->
            if(local && row.optString("workspace").isNotEmpty()) {
                space.observe()
                IconButton({
                confirm(t("Share this record?", "分享这份验收记录？"),
                    t("Anyone with folder access can read the goal, criteria, checks and version identifiers. The shared copy stays in the folder.",
                        "持有目录权限的人都能看到任务目标、验收标准、检查摘要和版本标识。发布后副本会保留在目录中。")) {
                    space.shareAcceptance(row)
                    screen.dismiss()
                }
                },Modifier.semantics{contentDescription=t("Share acceptance snapshot to shared folder","分享本次验收快照到共享目录")},enabled=!space.syncing){
                    Glyph("share",MaterialTheme.colorScheme.onSurface)
                }
            }
        }) { screen ->
            WatchChat(screen)
            if (!local) Note(t("Shared copy. This device has not verified its contents.", "共享副本，内容未经本机验证。"))
            Note(stageLabel(row))
            Text(row.optString("conversation"),style=MaterialTheme.typography.titleMedium)
            val items = row.getJSONArray("items")
            repeat(items.length()) { i ->
                val item = items.getJSONObject(i)
                val status = when (item.optString("status")) {
                    "covered" -> t("Covered", "有证据")
                    "failed" -> t("Failed", "未通过")
                    "pending" -> t("Pending", "待测")
                    "unverified" -> t("Unverified", "未验证")
                    else -> t("Unknown", "未知")
                }
                Column {
                    Text("${i + 1}. " + item.optString("text"))
                    Note(status)

                }
            }
            Disclosure(t("Technical details","技术详情")) {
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
        host.pages.open(t("New Android project", "新建 Android 项目"), scroll = false) { screen ->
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
                    idError = t("Use a package ID like com.example.counter.", "请使用类似 com.example.counter 的包名。")
                    idField.requestFocus()
                    return
                }
                try {
                    if (local) space.createLocal(title, id) else space.create(title, id)
                } catch (_: Exception) {
                    idError = t("Check that the package ID is available and the folder is accessible.",
                        "请检查包名是否已占用，以及目录是否可用。")
                    idField.requestFocus()
                    return
                }
                focus.clearFocus()
                screen.dismiss()
                runAction { host.sessions.fresh((if (local) "/local/" else "/shared/") + id) }
            }

            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Note(if (local) t("Saved on this device. A new chat opens in the project folder.",
                    "项目保存在本机，创建后会在项目目录新建会话。")
                    else t("A new chat opens in this project. Changes sync to the shared folder.",
                        "创建后会在此项目新建会话，修改将同步到共享目录。"))
                OutlinedTextField(title, { if (it.length <= 48) title = it; nameError = false },
                    label = { Text(t("App name", "应用名称")) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(nameField).testTag("projectName"),
                    shape = RoundedCornerShape(16.dp), isError = nameError,
                    supportingText = if (nameError) { { Text(t("Enter an app name.", "请填写应用名称。")) } } else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { idField.requestFocus() }))
                OutlinedTextField(id, { id = it.trim(); idError = null },
                    label = { Text(t("Package ID", "应用包名")) }, placeholder = { Text("com.example.app") },
                    modifier = Modifier.fillMaxWidth().focusRequester(idField).testTag("projectPackage"),
                    singleLine = true, shape = RoundedCornerShape(16.dp), isError = idError != null,
                    supportingText = { Text(idError ?: t("The package ID is permanent.","创建后包名固定。")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                        autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { createProject() }))
            }
            Button(onClick = ::createProject,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("createProject")) {
                Text(t("Create project", "创建项目"))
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
                    Line(t("Keep this version","采用此版本"),t("Other versions stay in history","其他版本保留在历史中")) {
                        confirm(t("Resolve conflict?", "解决冲突？"),t("Use this revision for future edits?", "将此版本作为后续编辑的起点？")) {
                            if (space.choose(entry)) screen.dismiss()
                        }
                    }
                } else if (app) {
                    Line(t("Build APK", "构建 APK"),t("Use the original signing key for updates","更新项目时需使用原签名密钥"),"send") {
                        runAction {
                            if (host.running || host.busy || host.hasCandidate()) {
                                host.message(t("Build after the current task finishes.", "当前任务结束后即可构建。"))
                            } else {
                                space.build(entry)
                                screen.dismiss()
                                exit()
                            }
                        }
                    }
                }
                if(app && !conflict && host.projectBuild.available(space.sharedScope(),id,entry.rev))
                    Line(t("Save APK as…","另存 APK"),icon="file") {
                        runAction {host.projectBuild.saveAs(space.sharedScope(),id,entry.rev)}
                    }
                Line(t("Export source ZIP", "导出源码 ZIP"), icon = "file") {
                    runAction { space.export(entry) }
                }
                Line(t("History", "版本历史"), icon = "layers") { history = !history }
                if (history) {
                    val revisions by produceState(emptyList<SpaceHistory.Entry>(),entry) {
                        value=withContext(Dispatchers.IO){space.rows(entry.item,true)}
                    }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max=360.dp)) {
                        items(revisions,key={it.rev}) { v ->
                            Line(stamp(v),v.rev.take(12), "file") {
                                if (!app || conflict || v.rev == entry.rev) runAction { space.export(v) }
                                else confirm(t("Restore revision?", "恢复此版本？"),t("Create a new revision from this snapshot.", "从这份快照创建新版本，保留现有历史。")) {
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
internal fun ChatDestination(host:Main,id:String,zh:Boolean,original:Boolean=false) {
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
        original && exists==false -> if(zh)"来源会话已删除" else "Original chat deleted"
        original -> if(zh)"返回来源会话" else "Return to original chat"
        exists==false -> if(zh)"目标会话已删除" else "Destination chat deleted"
        running -> if(zh)"查看任务进展" else "View progress"
        else -> if(zh)"查看目标会话" else "Open destination chat"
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
