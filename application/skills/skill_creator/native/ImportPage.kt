package app.vivy.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun ImportPage(host: Main, zh: Boolean) {
    fun t(en: String, cn: String) = if (zh) cn else en
    val review = remember(host.thread) { SkillReview(host) }
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var ref by remember { mutableStateOf("") }
    var repository by remember { mutableStateOf<SkillRepository?>(null) }
    var selected by remember { mutableStateOf<SkillImport?>(null) }
    var device by remember(review) { mutableStateOf<SkillReview.DeviceOffer?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    var errorRow by remember { mutableStateOf<String?>(null) }
    fun report(e: Exception) {
        val conflict = e as? SkillImport.Conflict
        val target = conflict?.related.orEmpty().ifBlank { t("the dependency","依赖项") }
        error = when (conflict?.message) {
            "icon_path" -> t("Package icon missing or outside its folder. Choose a complete package.", "图标缺失或路径不正确，请选择完整的技能包。")
            "icon_sampling" -> t("Unsupported icon scaling. Choose a package with smooth or nearest PNG scaling.", "图标缩放设置无效。PNG 仅支持 smooth 或 nearest。")
            "icon_png" -> t("Invalid PNG icon. Use a static PNG up to 512 px and 71,994 bytes.", "PNG 图标无效。请使用最长边不超过 512 像素、大小不超过 71,994 字节的静态图。")
            "address" -> t("Enter a public https://github.com/owner/repo URL.", "请输入公开的 https://github.com/作者/仓库 地址。")
            "repository" -> t("Repository or revision not found. Check the link and access.", "未找到仓库或版本。请检查链接和访问权限。")
            "auth" -> t("GitHub denied access. Check repository permissions.", "GitHub 拒绝访问，请检查仓库权限。")
            "rate_limited" -> t("GitHub’s request limit was reached. Try again later.", "已达到 GitHub 请求限额，请稍后重试。")
            "unavailable" -> if ("_timeout:" in target)
                t("GitHub took too long to respond. Check the connection and try again.", "读取 GitHub 超时，请检查网络后重试。")
                else t("Couldn’t read this source from GitHub. Try again later.", "暂时无法读取 GitHub 来源，请稍后重试。")
            "empty" -> t("No Vivy packages or SKILL.md files found.", "未发现 Vivy 技能包或 SKILL.md。")
            "patch" -> t("Patch does not apply to this version. Use a matching release.", "此补丁无法应用到当前版本。请选择匹配的发行件。")
            "version_conflict" -> t("This version was recorded with a different source. Choose a new version.", "此版本已记录其他来源或内容。请选择新版本。")
            "existing" -> t("Already present. Open its workspace to maintain it.", "已有同名技能。请进入其源码工作区维护，未覆盖。")
            "dependency" -> t("Check the version and source of $target.", "请核对 $target 的版本和来源。")
            "missing_dependency" -> t("Install $target first.", "请先安装 $target。")
            "disabled_dependency" -> t("$target is off. Enable it before importing.", "$target 已停用。启用后再导入。")
            "native_dependency" -> t("$target needs an app update. Review its source separately.", "$target 涉及应用更新，请单独审阅其源码。")
            "cycle" -> t("Circular dependency. No skills were installed.", "存在循环依赖，未安装任何技能。")
            "referenced" -> if (conflict.related.isNotBlank())
                t("Needed by ${conflict.related}. Update the reference first.", "${conflict.related} 仍依赖此版本，请先调整引用。")
                else t("A project or skill needs this version. Update its reference first.", "仍有工程或技能依赖此版本，请先调整引用。")
            "binding" -> t("Review existing project pins or exclusions first.", "请先检查工程已有的版本引用或禁用项。")
            "root" -> t("Open the Vivy root with full access first.", "请在完全访问的 Vivy 根目录中导入。")
            "busy" -> t("Use an idle Vivy chat in execution mode without a draft or attachments.", "请在执行模式下使用空闲的 Vivy 会话，先处理草稿及附件。")
            "stale" -> t("The project changed. Review the source again.", "工程已变化，请重新检查来源。")
            else -> t("Couldn’t read this source. Check the network, package format and project scope.",
                "无法读取来源，请检查网络、包格式和项目范围。")
        }
    }
    fun load(rowId:String? = null, block: suspend () -> Unit) {
        if (loading) return
        errorRow = rowId
        loading = true
        error = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { report(e) }
            finally { loading = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load { selected = review.fromFile(uri) }
    }
    val offer = device
    val item = selected
    val repo = repository
    // Each source, result list and trust review starts at its own heading.
    // Retain the source position, bringing only off-screen errors into view.
    val manual = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val sourceScroll = rememberScrollState()
    val resultScroll = key(repo) { rememberScrollState() }
    val scroll = when {
        offer != null -> key(offer) { rememberScrollState() }
        item != null -> key(item) { rememberScrollState() }
        repo != null -> resultScroll
        else -> sourceScroll
    }
    Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (offer != null && repo != null) key(offer) {
            val info=offer.info
            val action=info.getString("nextAction")
            val update=action=="update"
            var trusted by remember { mutableStateOf(false) }
            var result by remember { mutableStateOf<String?>(null) }
            val active=remember { java.util.concurrent.atomic.AtomicBoolean(true) }
            DisposableEffect(offer) { onDispose { active.set(false) } }
            val heading=t("Standalone app","独立应用")
            if(loading) SkillTitle(heading)
            else SkillHeadingAction(if(result!=null || action=="none") t("Done","完成") else t("Back","返回"),
                true,{ device=null; error="" }) { SkillTitle(heading) }
            Text(offer.release.id,style=MaterialTheme.typography.titleMedium)
            val build=(if(update) info.getLong("installedVersionCode").toString()+" → " else "")+info.getLong("versionCode")
            val size=String.format(java.util.Locale.ROOT,"%.1f MiB",info.getLong("bytes")/1048576.0)
            SkillNote(info.getString("package")+"\n"+t("Build ","构建版本 ")+build+" · "+size)
            SkillNote(repo.origin.substringBefore(" @ ")+" · "+repo.origin.substringAfter(" @ ").take(8))
            Disclosure(t("Expected signing identity","预期签名"),remember { mutableStateOf(false) }) {
                SelectionContainer { Text("SHA-256 · "+offer.signer.chunked(8).joinToString(" ")) }
            }
            val bind=t("Installed. Open Applications to bind this app.","已安装。请在应用列表中绑定。")
            val bound=t("Installed and bound.","已安装并绑定。")
            SkillNote(result ?: when(action) {
                "none" -> bound
                "bind" -> bind
                "migrate" -> t("Review the existing source installation in Vivy chat before migrating.","请先在 Vivy 对话中检查原有的源码安装。")
                else -> if(loading) t("Waiting for Android…","正在等待 Android…") else t("Installs separately. Vivy stays unchanged.","独立安装，不更新 Vivy。")
            })
            if(result==null && action in setOf("install","update")) {
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp)
                    .toggleable(trusted, enabled=!loading,role=Role.Checkbox) { trusted=it },
                    verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(trusted,null,enabled=!loading,modifier=Modifier.padding(12.dp))
                    Text(t("I trust this source","我信任此来源"))
                }
                Button(onClick={
                    if(!loading && trusted) {
                        loading=true
                        review.installDevice(offer,{ active.get() && scope.isActive }) { receipt ->
                            loading=false
                            val data=receipt.optJSONObject("data")
                            result=when {
                                receipt.optBoolean("ok") && data?.optBoolean("installed")==true -> if(data.optBoolean("bound"))bound else bind
                                data?.optString("reason")=="permission_denied" -> t("Installation permission was not granted.","未获安装权限。")
                                data?.optString("reason")=="not_writable" -> t("Return to an idle Vivy workspace before installing.","请在 Vivy 工作区空闲时安装。")
                                else -> t("Installation not verified. Check Applications before retrying.","未确认安装成功。请先检查应用列表。")
                            }
                        }
                    }
                },enabled=trusted && !loading,modifier=Modifier.fillMaxWidth()) {
                    Text(if(update)t("Update app","更新应用") else t("Install app","安装应用"))
                }
            }
        } else if (item != null) {
            val artwork = remember(item) { skillArtwork("application/skills/${item.id}/", item.files::get) }
            SkillHeadingAction(t("Cancel import", "取消导入"), !loading, { selected = null; error = "" }) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (artwork != null) SkillIcon(artwork, item.name, Modifier.size(34.dp))
                    SkillTitle(item.name)
                }
            }
            val prior = review.previous(item)
            val document = item.source.endsWith("SKILL.md")
            if (item.dataOnly) {
                val manifest = org.json.JSONObject(item.files.getValue("application/skills/${item.id}/skill.json"))
                Text(if (zh) manifest.optString("descriptionZh").ifBlank { manifest.getString("description") }
                    else manifest.getString("description"))
                if (prior != null) SkillNote(t("Replaces ", "替换 ") + prior.getString("name") + " · " + prior.getString("version"))
                SkillNote(if (document) t("New tasks can look up this reference. No code is installed.",
                    "新任务可按需查阅此文档，不安装代码。")
                    else t("Available to new tasks in Vivy when enabled. No app update.", "启用后可供 Vivy 新任务使用，无需更新应用。"))
            } else if (item.replaces.isNotEmpty()) {
                Text(t("Update ", "更新 ") + item.replaces + " → " + item.version, style = MaterialTheme.typography.titleMedium)
                val n = item.removals.size
                if (n > 0) SkillNote(t("Removes $n obsolete " + if (n == 1) "file" else "files", "将移除 $n 个旧文件"))
            } else SkillNote(review.target + t(" · Available to this project after installation.", " · 安装后由本工程发现。"))
            val additions = review.dependencies
            if (additions.isNotEmpty()) {
                SkillTitle(t("Also installs", "同时安装"))
                for (dep in additions) key(dep.id) {
                    Text(dep.name + " · " + dep.version)
                    SkillNote(dep.source.substringBefore(" @ "))
                    Disclosure(t("Review contents", "查看内容")) {
                        SelectionContainer { SkillNote(dep.source + "\nSHA-256 · " + dep.digest) }
                        for ((path, content) in dep.files) Disclosure(path.substringAfter("/${dep.id}/")) {
                            SelectionContainer { Text(content, Modifier.fillMaxWidth().heightIn(max = 300.dp)
                                .verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
            if (item.hostChanges) Text(t("This release also changes Vivy’s own interface. Review the host files below.",
                "此发行件会同时修改 Vivy 自身界面，请逐项检查宿主变更。"), color = MaterialTheme.colorScheme.error)
            Text(item.source.substringBefore(" @ ") + (if (item.replaces.isEmpty()) " · " + item.version else ""), style = MaterialTheme.typography.labelLarge)
            Disclosure(t("Source and contents", "来源与内容")) {
                SelectionContainer { SkillNote(item.source + "\nSHA-256 · " + item.digest) }
                for(path in item.removals) Text(t("Remove ","删除 ")+path)
                for ((path, content) in item.files) key(path) {
                    Disclosure(path.removePrefix("application/skills/${item.id}/")) {
                        if (path.endsWith(".png") && path.startsWith("application/skills/")) {
                            SkillIcon(artwork, item.name, Modifier.size(96.dp))
                        } else SelectionContainer {
                            Text(content, Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (!item.dataOnly) SkillNote(t("This code runs with Vivy’s permissions. After verification, Android may install the update without another prompt.",
                "代码将使用 Vivy 的权限。验证通过后，Android 可能直接安装更新，不再询问。"))
            var trusted by remember(item) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp)
                    .toggleable(trusted, role=Role.Checkbox) { trusted=it },
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(trusted, onCheckedChange=null, modifier=Modifier.padding(12.dp))
                Text(if (item.hostChanges) t("I trust this source and approve host changes", "我信任此来源，并同意修改宿主源码")
                     else if (additions.isNotEmpty()) t("I trust these sources", "我信任上述来源")
                     else t("I trust this source", "我信任此来源"))
            }
            Button(onClick = { load {
                review.install(item)
                if (item.dataOnly) {
                    selected = null
                    repository = null
                    host.message(t("Saved ", "已保存 ") + item.name)
                }
            } }, enabled = trusted && !loading, modifier = Modifier.fillMaxWidth()) {
                Text(when {
                    !item.dataOnly -> t("Verify and update Vivy", "验证并更新 Vivy")
                    prior != null -> t("Update skill", "更新技能")
                    else -> t("Install skill", "安装技能")
                })
            }
        } else if (repo != null) {
            SkillHeadingAction(t("Change source", "更换来源"), !loading, { repository = null; error = "" }) {
                SkillTitle(t("Choose one skill", "选择一个技能"))
            }
            SkillNote(repo.origin.substringBefore(" @ ") + " · " + repo.origin.substringAfter(" @ ").take(8))
            fun title(id:String) = if (id=="SKILL.md") repo.origin.substringBefore(" @ ").substringAfterLast('/')
                else id.removeSuffix("/SKILL.md").substringAfterLast('/')
            val counts = remember(repo) { repo.ids.groupingBy(::title).eachCount() }
            Column {
                for (id in repo.ids) {
                    val name = title(id)
                    ListItem(
                        headlineContent = { Text(name) },
                        supportingContent = if(counts[name]==1) null else ({ Text(id) }),
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !loading) {
                            load {
                                try {
                                    device=review.device(repo,id)
                                    if(device==null)selected=review.fromRepo(repo,id)
                                } catch(e:ReleaseIssue) {
                                    error=t("Check the installed app’s identity and version before continuing.","请先核对已安装应用的身份和版本。")
                                }
                            }
                        })
                    HorizontalDivider()
                }
            }
        } else {
            val snapshot = review.shelf.snapshot()
            val chat = t("Import or update in chat", "在会话中导入或更新")
            val discuss = { host.skills.composeInChat() }
            var sources by remember(review) { mutableStateOf<List<InstalledSkill>?>(null) }
            var unavailable by remember(review) { mutableStateOf(false) }
            LaunchedEffect(review) {
                try { sources = review.sourceImports() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { unavailable = true }
            }
            val imported = sources.orEmpty().filterNot { snapshot.records.has(it.id) }
            val empty = snapshot.records.length() == 0 && imported.isEmpty()
            if (empty && !manual.value) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkillTitle(t("Installed skills and sources", "已安装的技能与来源"))
                    if (sources != null) SkillNote(t("No imports in this installation.", "当前安装中暂无导入项。"))
                }
                Button(discuss, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = !loading) { Text(chat) }
                SkillNote(t("Describe what you need, paste a link or attach a file.", "说出你的需求，或发送链接、附件。"))
            } else {
                SourceLink(chat, enabled = !loading, onClick = discuss)
            }
            if (unavailable) SkillNote(t("Open the Vivy root to check app imports. If already there, reopen this page.",
                "请在 Vivy 根目录核对应用导入记录。若已在根目录，请重新打开本页。"))
            else if (sources == null) SkillNote(t("Checking imports…","正在核对导入记录…"))
            if (!empty) {
                SkillTitle(t("Installed skills and sources", "已安装的技能与来源"))
                for (skill in imported) key(skill.id) {
                    SourceLink(skill.name, skill.version + t(" · Included in this build"," · 随当前版本安装"),
                        enabled = !loading) { review.openSource(skill) }
                    HorizontalDivider()
                }
                for (id in snapshot.records.keys().asSequence().sorted()) key(id) {
                    val row = snapshot.records.getJSONObject(id)
                    val enabled = row.getBoolean("enabled")
                    var removing by remember(snapshot) { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        val artwork = remember(row) {
                            val files = row.getJSONObject("files")
                            skillArtwork("application/skills/$id/") { files.optString(it) }
                        }
                        if (artwork != null) {
                            SkillIcon(artwork, row.getString("name"), Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                        }
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(row.getString("name"), style = MaterialTheme.typography.titleMedium)
                            SkillNote(row.getString("version") + " · " +
                                if (enabled) t("Enabled", "已启用") else t("Disabled", "已停用"))
                        }
                        Switch(enabled, { value -> load(id) { review.change(snapshot, id, value) } },
                            colors = SwitchDefaults.colors(uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant),
                            enabled = !loading, modifier = Modifier.semantics { contentDescription = row.getString("name") })
                        TextButton({ error = ""; removing = true }, enabled = !loading) {
                            Text(t("Remove", "移除"))
                        }
                    }
                    if (removing) ConfirmAction(
                        t("Remove ${row.getString("name")}?","移除“${row.getString("name")}”？"),
                        t("It will no longer be available to this project.","移除后，本工程将无法再使用该技能。"),
                        t("Remove","移除"),t("Cancel","取消"),{removing=false},
                        {if(removing && !loading){ removing=false; load(id) { review.change(snapshot, id, null) } }})
                    if (errorRow == id && error.isNotEmpty()) {
                        Text(error, Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    HorizontalDivider()
                }
            }
            Text(t("Manual review", "手动检查来源"), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Disclosure(if (manual.value) t("Public GitHub repository", "公开 GitHub 仓库")
                       else t("Public repository or local file", "公开仓库或本地文件"), manual) {
                SkillNote(t("No sign-in required.", "无需登录。"))
                val colors = MaterialTheme.colorScheme
                val fieldColors = TextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceVariant, unfocusedContainerColor = colors.surfaceVariant,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent)
                val shape = RoundedCornerShape(16.dp)
                TextField(address, { address = it; if (errorRow == null) error = "" }, label = { Text(t("Repository URL", "仓库地址")) },
                    placeholder = { Text("https://github.com/owner/repo") }, singleLine = true, enabled = !loading,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false,
                        imeAction = ImeAction.Next),
                    shape = shape, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                TextField(ref, { ref = it; if (errorRow == null) error = "" }, label = { Text(t("Revision (optional)", "版本（可选）")) },
                    placeholder = { Text(t("Branch, tag or commit", "分支、标签或提交")) }, singleLine = true,
                    enabled = !loading, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    shape = shape, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                Button(onClick = { load {
                    repository = withContext(Dispatchers.IO) { host.skills.workspace.repository(address.trim(), ref.trim(), false) { !host.isDestroyed && !host.isFinishing } }
                } }, enabled = !loading && address.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(t("Find apps and skills", "查找应用和技能"))
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(t("Or use a local file", "或从本机选择"), style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant)
                SourceLink(t("Choose file", "选择文件"),
                    t("Git patch, self-contained skill.json or SKILL.md", "Git 补丁、独立技能清单或技能说明文件"),
                    enabled = !loading) {
                    try { picker.launch(arrayOf("*/*")) }
                    catch (e: Exception) { errorRow = null; report(e) }
                }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (errorRow == null && error.isNotEmpty()) {
            val anchor = remember { BringIntoViewRequester() }
            Text(error, Modifier.bringIntoViewRequester(anchor).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error)
            LaunchedEffect(error) {
                withFrameNanos { }
                anchor.bringIntoView()
            }
        }
    }
}
