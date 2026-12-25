package app.vivy.android

import android.text.format.DateUtils
import androidx.activity.ComponentDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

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
    private fun WatchChat(dialog: ComponentDialog) {
        val chats = host.sessions.observe()
        LaunchedEffect(chats) { if (host.thread != thread) dialog.dismiss() }
    }

    @Composable
    private fun Line(label: String, hint: String = "", icon: String = "layers", action: () -> Unit) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = action).heightIn(min = 50.dp).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (icon == "folder") FolderIcon()
            else Glyph(icon, MaterialTheme.colorScheme.onSurface, Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (hint.isNotEmpty()) Note(hint)
            }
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

    fun show() {
        if (host.thread != thread) return
        if (space.connected() && !space.syncing) space.sync(false)
        DialogStyle.builder(host).setTitle(t("Workspace", "工作空间")).present { dialog ->
            WatchChat(dialog)
            val tick = space.observe()
            val target = remember(tick) { runCatching { space.target() }.getOrNull() }
            val current = target?.optString("path").orEmpty()
            val unavailable = target?.optBoolean("unavailable") == true
            val local = remember(tick) { space.localProjects() }
            var limit by remember { mutableIntStateOf(6) }
            if (current.isNotBlank()) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .045f))
                    .clickable(enabled = !unavailable, role = Role.Button) { folders(current) }.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Note(if (unavailable) t("Current folder unavailable", "当前会话目录不可用")
                        else t("Current chat", "当前会话目录"))
                    Text(current, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                }
            }
            Column {
                Line(t("Vivy source", "Vivy 源码"), WorkspacePath.HOST, "folder") { folders(WorkspacePath.HOST) }
                Line(t("New Android project", "新建 Android 项目"), icon = "add") { create(true) }
                if (local.isNotEmpty()) {
                    HorizontalDivider()
                    local.take(limit).forEach { ProjectRow(it, true) { dialog.dismiss() } }
                    if (local.size > limit) TextButton({ limit += 8 }) { Text(t("Show more", "显示更多")) }
                }
                HorizontalDivider()
                Line(t("Shared workspace", "共享空间"), if (space.connected()) space.name else
                    t("Connect a folder", "连接共享目录"), "layers") { shared { dialog.dismiss() } }
                if (space.currentProject().isEmpty()) Line(t("Acceptance records", "验收记录"), icon = "file") {
                    runAction { acceptanceRecords(space.localAcceptance()) }
                }
            }
            TextButton({ dialog.dismiss() }) { Text(t("Done", "完成")) }
        }
    }

    @Composable
    private fun ProjectRow(entry: SpaceHistory.Entry, local: Boolean, exit: () -> Unit) {
        val path = (if (local) "/local/" else "/shared/") + entry.item.substringAfter('/')
        val hint = if (local || entry.sent) path else path + t(" · Local", " · 仅本机")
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
        DialogStyle.builder(host).setTitle(t("Choose folder", "选择工作目录")).present { dialog ->
            WatchChat(dialog)
            val tick = space.observe()
            var path by remember { mutableStateOf(initial) }
            val children = remember(path, tick) { runCatching { space.folders(path) }.getOrNull() }
            fun up() { if (path != root) path = path.substringBeforeLast('/') }
            BackHandler(enabled = path != root) { up() }
            Text(path, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
            Button(onClick = { runAction { host.sessions.fresh(path) } },
                enabled = children != null, modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)) {
                Text(t("New chat here", "在此目录新建会话"))
            }
            Column {
                if (path != root) Line(t("Parent folder", "上一级目录"), icon = "send") { up() }
                if (children == null) {
                    Note(t("This folder is unavailable. Check the project or its connection.", "此目录不可用，请检查项目或共享连接。"))
                } else if (children.isEmpty()) {
                    Note(t("No subfolders", "没有子目录"))
                } else key(path) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                        items(children, key = { it }) { folder ->
                            Line(folder, icon = "folder") { path = "$path/$folder" }
                        }
                    }
                }
            }
            TextButton({ dialog.dismiss() }) { Text(t("Cancel", "取消")) }
        }
    }

    private fun shared(exit: () -> Unit) {
        DialogStyle.builder(host).setTitle(t("Shared workspace", "共享空间")).present { dialog ->
            val tick = space.observe()
            WatchChat(dialog)
            var page by remember { mutableIntStateOf(0) }
            var limit by remember(page) { mutableIntStateOf(8) }
            val heads = remember(tick) { space.rows(null, false) }
            if (!space.connected()) {
                Note(t("Choose a private folder. Open the same folder in Vivy and WAW to share projects. Anyone with folder access can read the saved data.",
                    "请选择私密目录。在 Vivy 和 WAW 中打开同一目录即可共享项目。持有目录权限的人都可以读取已保存的数据。"))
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
                            .clickable(role = Role.Tab) { page = i }.heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                            Text(label, fontSize = 14.sp, fontWeight = if (i == page) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
                val prefix = listOf("app/", "chat/", "file/")[page]
                val rows = heads.filter { it.item.startsWith(prefix) || page == 0 && it.item == "vivy" }
                Column {
                    when (page) {
                        0 -> {
                            Line(t("New Android project", "新建 Android 项目"), icon = "add") { create(false) }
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
                        if (app && !conflict) ProjectRow(entry, false) { dialog.dismiss(); exit() }
                        else Line(entry.title, hint, if (app) "layers" else if (page == 1) "new" else "file") {
                            when (page) {
                                0 -> details(entry, conflict) { dialog.dismiss(); exit() }
                                1 -> runAction { if (space.chat(entry)) dialog.dismiss() }
                                2 -> runAction { space.export(entry) }
                            }
                        }
                    }
                    if (rows.size > limit) TextButton({limit += 10}) { Text(t("Show more", "显示更多")) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (space.connected()) TextButton({
                    confirm(t("Disconnect folder?", "断开目录？"),
                        t("Releases access on this device. Copies in the folder and the local cache remain.",
                            "撤销本应用对目录的授权。保留已分享的内容和本机缓存。")) { space.disconnect() }
                }, enabled = !space.syncing) { Text(t("Disconnect","断开目录")) }
                TextButton({ dialog.dismiss() }) { Text(t("Done","完成")) }
            }
        }
    }

    private fun confirm(title: String, message: String, action: () -> Unit) {
        DialogStyle.builder(host).setTitle(title).setMessage(message)
            .setNegativeButton(t("Cancel","取消"), null)
            .setPositiveButton(t("Continue","继续")) { _, _ -> runAction(action) }.show()
    }

    private fun acceptanceRecords(local: List<JSONObject>) {
        DialogStyle.builder(host).setTitle(t("Acceptance records", "验收记录")).present { dialog ->
            WatchChat(dialog)
            val tick = space.observe()
            val shared = remember(tick) {
                space.rows(null, false).filter { it.item.startsWith(SpaceAcceptance.PREFIX) }.distinctBy { it.item }
            }
            var limit by remember { mutableIntStateOf(8) }
            Note(t("Recent records on this device", "本机最近的验收记录"))
            if (local.isEmpty()) Note(t("No recorded builds yet.", "暂无验收记录。"))
            local.forEach { row ->
                Line(row.optString("goal").ifBlank { t("Untitled task", "未命名任务") }, buildLabel(row) + " · " + stageLabel(row)) {
                    acceptanceDetails(row, true)
                }
            }
            if (shared.isNotEmpty()) {
                HorizontalDivider()
                Note(t("Shared snapshots are for reference only. They cannot verify a local build.",
                    "目录中的共享快照仅供参考，不会改变本机验收结果。"))
            }
            shared.take(limit).forEach { entry ->
                Line(entry.title, stamp(entry)) { runAction { acceptanceDetails(space.sharedAcceptance(entry), false) } }
            }
            if (shared.size > limit) TextButton({ limit += 8 }) { Text(t("Show more", "显示更多")) }
            TextButton({ dialog.dismiss() }) { Text(t("Done", "完成")) }
        }
    }

    private fun buildLabel(row: JSONObject): String {
        val name = when (val pkg = row.optString("package")) {
            AppIdentity.VIVY, AppIdentity.WAW -> AppIdentity.nameOf(pkg)
            else -> pkg.ifBlank { t("Archived", "历史记录") }
        }
        return "$name · Build " + row.optInt("build") + " · " + row.optString("source").take(10)
    }

    private fun stageLabel(row: JSONObject): String = when (row.optString("stage")) {
        "built" -> t("Awaiting installation checks", "已构建，等待安装后实测")
        "verified" -> t("Verification passed", "验收通过")
        "failedChecks" -> t("Verification failed", "验收未通过")
        else -> t("More evidence needed", "仍需补充验证证据")
    }

    private fun acceptanceDetails(row: JSONObject, local: Boolean) {
        DialogStyle.builder(host).setTitle(buildLabel(row)).present { dialog ->
            WatchChat(dialog)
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
                    dialog.dismiss()
                }
            }, enabled = !space.syncing) { Text(t("Share snapshot", "分享快照")) }
            TextButton({ dialog.dismiss() }) { Text(t("Close", "关闭")) }
        }
    }

    private fun create(local: Boolean) {
        val modal = DialogStyle.builder(host).setTitle(t("New Android project", "新建 Android 项目"))
        modal.present { dialog ->
            WatchChat(dialog)
            var title by remember { mutableStateOf("") }
            var id by remember { mutableStateOf("") }
            var error by remember { mutableStateOf(false) }
            OutlinedTextField(title, { if (it.length <= 48) title = it; error = false },
                label = { Text(t("App name","应用名称")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(id, { id = it.trim(); error = false },
                label = { Text(t("Package ID","应用包名")) }, placeholder = { Text("com.example.counter") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Note(if (local) t("Saved on this device. A new chat opens in the project folder.", "项目保存在本机，创建后会在项目目录新建会话。")
                else t("A new chat opens here. Changes sync to the shared folder.", "创建后会在此项目新建会话，修改将同步到共享目录。"))
            if (error) Text(t("Use a name and a unique package ID.", "请填写名称和未使用的合法包名。"), color = MaterialTheme.colorScheme.error)
            modal.Actions(t("Cancel","取消"),t("Create","创建"), dialog::cancel) {
                if (host.thread != thread) return@Actions
                try {
                    if (local) space.createLocal(title, id) else space.create(title, id)
                } catch (_: Exception) {
                    error = true
                    return@Actions
                }
                dialog.dismiss()
                runAction { host.sessions.fresh((if (local) "/local/" else "/shared/") + id) }
            }
        }
    }

    private fun details(entry: SpaceHistory.Entry, conflict: Boolean, local: Boolean = false, exit: () -> Unit) {
        val app = entry.item.startsWith("app/")
        val modal = DialogStyle.builder(host).setTitle(entry.title)
        modal.present { dialog ->
            WatchChat(dialog)
            var history by remember { mutableStateOf(false) }
            val id = entry.item.substringAfter("/")
            Note((if (app) "$id · " else "") + stamp(entry) + " · " + entry.rev.take(7))
            Column {
                if (conflict) {
                    Line(t("Keep this version","采用此版本"),t("Other versions stay in history","其他版本保留在历史中")) {
                        confirm(t("Resolve conflict?", "解决冲突？"),t("Use this revision for future edits?", "将此版本作为后续编辑的起点？")) {
                            if (space.choose(entry)) dialog.dismiss()
                        }
                    }
                } else if (app) {
                    Line(t("Build APK", "构建 APK"),t("Use the same instance for signed updates","覆盖更新需使用首次签名的实例"),"send") {
                        runAction {
                            if (host.running || host.busy || host.hasCandidate()) {
                                host.message(t("Build after the current task finishes.", "当前任务结束后即可构建。"))
                            } else {
                                if (local) space.buildLocal(entry) else space.build(entry)
                                dialog.dismiss()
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
                                if (space.restore(v)) dialog.dismiss()
                            }
                        }
                    }
                }
            }
        }
    }
}
