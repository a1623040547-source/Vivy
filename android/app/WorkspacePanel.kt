package app.vivy.android

import android.text.format.DateUtils
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.graphics.Color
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
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .045f),
                RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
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
    private fun Section(label: String, content: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxWidth()) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp).semantics { heading() })
            content()
        }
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
    fun currentTitle(fallback: String): Pair<String,String> {
        val tick = space.observe()
        val path = remember(tick) { WorkspacePath.resolve(space.currentProject()) }
        if (path.host() && path.root.isEmpty()) return fallback to ""
        var label by remember(path) { mutableStateOf(path.leaf() to "") }
        LaunchedEffect(path) {
            val resolved = withContext(dispatcher) {
                runCatching {
                    val target = space.target()
                    if (target.optBoolean("unavailable")) return@runCatching null
                    val name = target.getString("name")
                    if (path.root.isNotEmpty() || (space.localProjects()+space.rows(null,false))
                        .count { it.item.startsWith("app/") && it.title == name } > 1) name to path.path
                    else name to ""
                }.getOrNull()
            }
            label = resolved ?: (t("Unavailable", "不可用") to path.path)
        }
        return label
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun Choose(dismiss: () -> Unit) {
        val tick = space.observe()
        val current = WorkspacePath.resolve(space.currentProject()).path
        val sessions = host.sessions
        var choices by remember(tick) { mutableStateOf<List<Choice>?>(null) }
        var origin by remember { mutableStateOf("") }
        var missing by remember { mutableStateOf(false) }
        LaunchedEffect(tick) {
            val data = withContext(dispatcher) {
                val link = JSONObject(host.versions.get("workspace.link","{}")).optString("from")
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
                Triple(rows,link,link.isNotEmpty() && !sessions.exists(link))
            }
            choices=data.first; origin=data.second; missing=data.third
        }
        ModalBottomSheet(onDismissRequest=dismiss, sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
            containerColor=MaterialTheme.colorScheme.surface) {
            LazyColumn(Modifier.fillMaxWidth().padding(horizontal=24.dp)) {
                item {
                    Text(t("Switch workspace","切换工作空间"),fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                    Line(t("Current chat","当前会话")+"  ✓",current,"folder") { dismiss() }
                    if (missing) Note(t("Original chat deleted","来源会话已删除"))
                    else if(origin.isNotEmpty()) Line(t("Return to original chat","返回来源会话"),navigate=true) {
                        dismiss()
                        if (host.thread == thread) sessions.follow(origin)
                    }
                }
                items(choices.orEmpty().filter { it.path != current },key={it.path}) { item ->
                    val action = if(item.chat.isEmpty()) t("New chat","新建会话") else t("Continue latest chat","继续最近会话")
                    Line(item.title,"$action · ${item.path}","folder") {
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
                item {
                    HorizontalDivider()
                    Line(t("Manage projects and folders","管理工程与目录"),navigate=true) { dismiss(); show() }
                }
            }
        }
    }

    fun show() {
        if (host.thread != thread) return
        if (space.connected() && !space.syncing) space.sync(false)
        host.pages.open(t("Workspace", "工作空间")) { screen ->
            WatchChat(screen)
            val tick = space.observe()
            val target = remember(tick) { runCatching { space.target() }.getOrNull() }
            val current = target?.optString("path").orEmpty()
            val unavailable = target?.optBoolean("unavailable") == true
            val local = remember(tick) { space.localProjects() }
            var limit by remember { mutableIntStateOf(6) }
            if (current.isNotBlank()) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .045f))
                    .clickable(enabled = !unavailable, role = Role.Button) { folders(current) }
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Note(if (unavailable) t("Current folder unavailable", "当前目录不可用")
                            else t("Current folder", "当前会话目录"))
                        Text(if (current == WorkspacePath.HOST) t("Vivy source", "Vivy 源码")
                            else target?.optString("name").orEmpty().ifBlank { current.substringAfterLast('/') },
                            fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Note(current)
                    }
                    if (!unavailable) Chevron()
                }
            }
            Section(t("Agent permissions", "Agent 权限")) {
                AgentAccessRow(host, zh, MaterialTheme.colorScheme.onSurface)
            }
            Section(t("On this device", "本机项目")) {
                Line(t("New Android project", "新建 Android 项目"), icon = "add", navigate = true) { create(true) }
                if (current != WorkspacePath.HOST || unavailable) {
                    Line(t("Vivy source", "Vivy 源码"), WorkspacePath.HOST, "folder", navigate = true) {
                        folders(WorkspacePath.HOST)
                    }
                }
                local.take(limit).forEach { ProjectRow(it, true) { screen.dismiss() } }
                if (local.size > limit) TextButton({ limit += 8 }) { Text(t("Show more", "显示更多")) }
            }
            HorizontalDivider()
            Column {
                Line(t("Shared workspace", "共享空间"), if (space.connected()) space.name else
                    t("Connect a folder", "连接共享目录"), "layers", navigate = true) { shared { screen.dismiss() } }
                if (space.currentProject().isEmpty()) Line(t("Acceptance records", "验收记录"),
                    icon = "file", navigate = true) {
                    runAction { acceptanceRecords(space.localAcceptance()) }
                }
            }
        }
    }

    @Composable
    private fun ProjectRow(entry: SpaceHistory.Entry, local: Boolean, exit: () -> Unit) {
        val path = (if (local) "/local/" else "/shared/") + entry.item.substringAfter('/')
        val hint = entry.item.substringAfter('/') + if (local || entry.sent) "" else t(" · Local", " · 仅本机")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Line(entry.title, hint, "folder") { folders(path) }
            }
            val label = t("Project details", "项目详情") + " · " + entry.title
            IconButton({ details(entry, false, local, exit) }, Modifier.semantics { contentDescription = label }) {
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
        host.pages.open(t("Shared workspace", "共享空间")) { screen ->
            val tick = space.observe()
            WatchChat(screen)
            var page by remember { mutableIntStateOf(0) }
            var limit by remember(page) { mutableIntStateOf(8) }
            val heads = remember(tick) { space.rows(null, false) }
            if (!space.connected()) {
                Note(t("Choose a private folder to share projects. Anyone with access can read the saved data.",
                    "请选择私密目录来共享项目。能访问该目录的人都可以读取其中的数据。"))
                if (space.status.isNotEmpty()) Note(space.status)
                Button({ runAction { space.pick(true) } }, Modifier.fillMaxWidth(), enabled = !space.syncing) {
                    Text(t("Choose folder", "选择目录"))
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(space.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Note(if (space.syncing) t("Syncing…", "正在同步…") else space.status)
                    }
                    TextButton({ runAction { space.sync(true) } }, enabled = !space.syncing) { Text(t("Sync", "同步")) }
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .055f)).padding(3.dp)) {
                    listOf(t("Projects","项目"),t("Chats","会话"),t("Files","文件")).forEachIndexed { i, label ->
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                            .then(if (page == i) Modifier.background(MaterialTheme.colorScheme.surface) else Modifier)
                            .semantics { selected = page == i }
                            .clickable(role = Role.Tab) { page = i }.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                            Text(label, fontSize = 14.sp, fontWeight = if (i == page) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
                val prefix = listOf("app/", "chat/", "file/")[page]
                val rows = heads.filter { it.item.startsWith(prefix) || page == 0 && it.item == "vivy" }
                Column {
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
                    rows.take(limit).forEach { entry ->
                        val app = entry.item.startsWith("app/")
                        val conflict = app && rows.count { it.item == entry.item } > 1
                        val hint = when {
                            conflict -> t("Conflict","存在冲突") + " · " + entry.rev.take(7)
                            else -> stamp(entry)
                        }
                        if (app && !conflict) ProjectRow(entry, false) { screen.dismiss(); exit() }
                        else Line(entry.title, hint, if (app) "layers" else if (page == 1) "new" else "file") {
                            when (page) {
                                0 -> details(entry, conflict) { screen.dismiss(); exit() }
                                1 -> runAction { if (space.chat(entry)) exit() }
                                2 -> runAction { space.export(entry) }
                            }
                        }
                    }
                    if (rows.size > limit) TextButton({limit += 10}) { Text(t("Show more", "显示更多")) }
                }
            }
            if (space.connected()) {
                TextButton({
                    confirm(t("Disconnect folder?", "断开目录？"),
                        t("Releases access on this device. Copies in the folder and the local cache remain.",
                            "撤销本应用对目录的授权。保留已分享的内容和本机缓存。")) { space.disconnect() }
                }, enabled = !space.syncing) { Text(t("Disconnect","断开目录")) }
            }
        }
    }

    private fun confirm(title: String, message: String, action: () -> Unit) {
        DialogStyle.builder(host).setTitle(title).setMessage(message)
            .setNegativeButton(t("Cancel","取消"), null)
            .setPositiveButton(t("Continue","继续")) { _, _ -> runAction(action) }.show()
    }

    private fun acceptanceRecords(local: List<JSONObject>) {
        host.pages.open(t("Acceptance records", "验收记录")) { screen ->
            WatchChat(screen)
            val tick = space.observe()
            val shared = remember(tick) {
                space.rows(null, false).filter { it.item.startsWith(SpaceAcceptance.PREFIX) }.distinctBy { it.item }
            }
            var limit by remember { mutableIntStateOf(8) }
            Section(t("Agent permissions", "Agent 权限")) {
                AgentAccessRow(host, zh, MaterialTheme.colorScheme.onSurface)
            }
            Section(t("On this device", "本机记录")) {
                if (local.isEmpty()) Note(t("No recorded builds yet.", "暂无验收记录。"))
                local.forEach { row ->
                    Line(row.optString("goal").ifBlank { t("Untitled task", "未命名任务") },
                        stageLabel(row) + " · " + buildLabel(row), "file", navigate = true) {
                        acceptanceDetails(row, true)
                    }
                }
            }
            if (shared.isNotEmpty()) {
                HorizontalDivider()
                Note(t("Shared snapshots are for reference only. They cannot verify a local build.",
                    "目录中的共享快照仅供参考，不会改变本机验收结果。"))
            }
            shared.take(limit).forEach { entry ->
                Line(entry.title, stamp(entry), "file", navigate = true) { runAction { acceptanceDetails(space.sharedAcceptance(entry), false) } }
            }
            if (shared.size > limit) TextButton({ limit += 8 }) { Text(t("Show more", "显示更多")) }
        }
    }

    private fun buildLabel(row: JSONObject): String {
        val name = AppIdentity.LABEL
        return "$name · Build " + row.optInt("build") + " · " + row.optString("source").take(10)
    }

    private fun stageLabel(row: JSONObject): String = when (row.optString("stage")) {
        "built" -> t("Awaiting installation checks", "已构建，等待安装后实测")
        "verified" -> t("Verification passed", "验收通过")
        "failedChecks" -> t("Verification failed", "验收未通过")
        else -> t("More evidence needed", "仍需补充验证证据")
    }

    private fun acceptanceDetails(row: JSONObject, local: Boolean) {
        host.pages.open(buildLabel(row)) { screen ->
            WatchChat(screen)
            if (!local) Note(t("Shared copy. This device has not verified its contents.", "共享副本，内容未经本机验证。"))
            Note(stageLabel(row))
            Text(row.optString("goal"))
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
                    val evidence = item.getJSONArray("evidence")
                    repeat(evidence.length()) { j ->
                        val sample = evidence.getJSONObject(j)
                        Note(listOf("op", "selector", "status").map { sample.optString(it) }
                            .filter { it.isNotBlank() }.joinToString(" · "))
                    }
                }
            }
            listOf("pending", "unobserved").forEach { key ->
                val remaining = row.getJSONArray(key)
                if (remaining.length() > 0) {
                    Note(if (key == "pending") t("Awaiting action", "等待实际操作") else t("Unobserved", "缺少观测结果"))
                    repeat(remaining.length()) { n -> Note(remaining.getString(n)) }
                }
            }
            Note(t("Task ", "任务 ") + row.optString("job").take(10) +
                t(" · Run ", " · 记录 ") + row.optString("id").take(10))
            if (row.optString("parent").isNotEmpty())
                Note(t("Parent run ", "上次记录 ") + row.optString("parent").take(10))
            if (local && row.optString("workspace").isNotEmpty()) Button(onClick = {
                confirm(t("Share this record?", "分享这份验收记录？"),
                    t("Anyone with folder access can read the goal, criteria, checks and version identifiers. The shared copy stays in the folder.",
                        "持有目录权限的人都能看到任务目标、验收标准、检查摘要和版本标识。发布后副本会保留在目录中。")) {
                    space.shareAcceptance(row)
                    screen.dismiss()
                }
            }, enabled = !space.syncing) { Text(t("Share snapshot", "分享快照")) }
        }
    }

    private fun create(local: Boolean) {
        host.pages.open(t("New Android project", "新建 Android 项目")) { screen ->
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
                label = { Text(t("Package ID", "应用包名")) }, placeholder = { Text("com.example.counter") },
                modifier = Modifier.fillMaxWidth().focusRequester(idField).testTag("projectPackage"),
                singleLine = true, shape = RoundedCornerShape(16.dp), isError = idError != null,
                supportingText = if (idError != null) { { Text(idError.orEmpty()) } } else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                    autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { createProject() }))
            Button(onClick = ::createProject,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("createProject")) {
                Text(t("Create project", "创建项目"))
            }
        }
    }

    private fun details(entry: SpaceHistory.Entry, conflict: Boolean, local: Boolean = false, exit: () -> Unit) {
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
                                if (local) space.buildLocal(entry) else space.build(entry)
                                screen.dismiss()
                                exit()
                            }
                        }
                    }
                }
                Line(t("Export source ZIP", "导出源码 ZIP"), icon = "file") {
                    runAction { if (local) space.exportLocal(entry) else space.export(entry) }
                }
                if (!local) Line(t("History", "版本历史"), icon = "layers") { history = !history }
                if (history) {
                    space.rows(entry.item,true).take(40).forEach { v ->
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

@Composable
private fun AgentAccessRow(host: Main, zh: Boolean, ink: Color) {
    val access = host.access
    var enabled by remember(access) { mutableStateOf(access.full()) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .toggleable(enabled, role = Role.Switch) { value ->
                if (!host.isFinishing && !host.isDestroyed) {
                    access.setFull(value)
                    enabled = access.full()
                }
            }
            .heightIn(min = 62.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Glyph("access", ink, Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (zh) "完全访问" else "Full Access", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = ink)
            val detail = if (enabled) {
                if (zh) "所有会话可自动执行和远端写入" else "All chats can act and write remotely"
            } else {
                if (zh) "运行命令或写入远端前询问" else "Ask before commands and remote writes"
            }
            Text(detail, fontSize = 12.sp, lineHeight = 16.sp, color = ink.copy(alpha = .68f))
        }
        Switch(checked = enabled, onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = ink, checkedThumbColor = MaterialTheme.colorScheme.surface,
                uncheckedTrackColor = ink.copy(alpha = .08f), uncheckedBorderColor = ink.copy(alpha = .32f),
                uncheckedThumbColor = ink.copy(alpha = .52f)))
    }
}

@Composable
internal fun ChatDestination(host:Main,id:String,path:String,zh:Boolean) {
    val revision=host.sessions.observe()
    val dispatcher=remember(host) { host.workspace.asCoroutineDispatcher() }
    var exists by remember(id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(id,revision) {
        exists=withContext(dispatcher) { host.sessions.exists(id) }
    }
    val running=host.requests.state(id)=="Running"
    val text=when {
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
            Text(path,fontSize=14.sp,lineHeight=20.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(exists==true) Glyph("arrow",MaterialTheme.colorScheme.onSurface,Modifier.size(20.dp).rotate(-90f))
    }
}
