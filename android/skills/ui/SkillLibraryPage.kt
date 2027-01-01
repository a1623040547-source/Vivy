package app.vivy.android

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.foundation.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp



internal fun openSkillLibrary(s: ChatScreen, applications:Boolean=false, directId:String?=null) {
    val host = s.host
    val library = host.skills.library
    val zh = host.resources.configuration.locales[0].language == "zh"
    fun t(en: String, cn: String) = if (zh) cn else en
    val ink = Color(s.spec.ink)
    val all = library.installed().filter { it.visible && !it.portable }
    val members = all.flatMap { it.members }.toSet()
    val entries = all.filter { it.id !in members && it.application==applications }.sortedBy { it.id != CoreCatalog.ID }

    fun visit(root: AppPage?, item: InstalledSkill, route: String = item.home) {
        if (!s.current()) return
        val provider = host.skills.module(item.id) as? SkillPages
        val options: @Composable (AppPage) -> Unit = { page ->
            if (!page.interceptsBack || provider is AccountService) {
                SkillOptions(host, item, zh, canDevelop = !page.interceptsBack) {
                    if (s.current() && page.isShowing && page.onBack == null) {
                        (root ?: page).dismiss()
                        host.sessions.develop(item.workspace)
                    }
                }
            }
        }
        if (!s.trial && item.application && route == item.home && provider is SideRoom) {
            val port = RoomPort(s,item.id)
            host.pages.open(item.name, scroll = false, action = options) { page ->
                port.attach(page)
                provider.Content(host,port,zh)
            }
            return
        }
        val children = item.members.mapNotNull { id -> all.find { it.id == id } }
        fun supported(key: String) = key in item.pages && provider != null && key in provider.routes
        if (supported(route)) {
            try {
                if (provider?.launchActivity(host, route) == true) return
            } catch (_: android.content.ActivityNotFoundException) {
                host.message(t("This skill is unavailable in this build.", "当前版本无法打开此技能。"))
                return
            }
        }
        host.pages.open(item.name, scroll = !(supported(route) && provider?.ownsScroll(route) == true),
            paged = supported(route) && provider?.usesPageTabs(route) == true, action = options) { page ->
            val open: (String) -> Unit = { key ->
                if (page.isShowing && key != route && supported(key)) visit(root ?: page, item, key)
            }
            if (supported(route)) provider?.Page(host, route, zh, open)
            else {
                if (children.isEmpty()) SkillDetail(item, ink, zh)
                else {
                    provider?.Home(host, item, zh, open)
                    children.groupBy { provider?.memberGroup(it.id,zh) }.forEach { (group, members) ->
                        Column {
                            if (group != null) Text(group,
                                modifier=Modifier.padding(top=6.dp,bottom=2.dp).semantics { heading() },
                                fontSize=14.sp, fontWeight=FontWeight.SemiBold,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                            members.forEachIndexed { index, child ->
                                if (index > 0) HorizontalDivider(Modifier.padding(start = 39.dp))
                                LibraryActions(s,page,zh).Entry(child.id,{ if (page.isShowing) visit(root ?: page, child) }) {
                                    SkillRow(child, ink, false, it)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (directId != null) {
        if (!s.trial) all.find { it.id == directId }?.let { visit(null, it) }
        return
    }
    host.pages.open(if(applications)t("Applications","应用") else t("Skills", "技能空间"), scroll = false) { root ->
        val actions = LibraryActions(s,root,zh)
        if (!s.trial) LaunchedEffect(host) { host.skills.sidebar.load(host) }
        var restore by remember { mutableStateOf<InstalledChanges?>(null) }
        var historyReady by remember { mutableStateOf(false) }
        var issue by remember { mutableStateOf(false) }
        var draftBlocked by remember { mutableStateOf(false) }
        LaunchedEffect(host.versions.live) {
            historyReady = false
            withContext(host.workspace.asCoroutineDispatcher()) {
                runCatching { InstalledChanges.previous(host.versions,library.shelf.snapshot()) }
            }.onSuccess { restore=it }.onFailure { issue=true }
            historyReady = true
        }
        val recovery: @Composable () -> Unit = {
            restore?.let { prior ->
                val needsReview = prior.retained.isNotEmpty()
                var reviewing by remember(prior) { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=12.dp)) {
                    Text(prior.names,fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                    Text(if(prior.overBudget) t("The combined source exceeds the workspace limit. Your saved version is intact.","合并后的源码超过工作空间上限。原版本已保留。")
                        else if(prior.candidate==null) t("Previous version saved. Changes need review.","旧版本已保留，部分改动需要合并。")
                        else if(needsReview) stringResource(R.string.vi_restore_conflict)
                        else if(prior.historical)t("From an older installation. Restore only if you still want these items.","来自较早的安装记录。仅在仍需要这些项目时恢复。")
                        else t("Rebuild with your saved apps and skills.","将已保存的应用和技能合并到当前版本。"),fontSize=14.sp)
                    if(needsReview && reviewing) {
                        prior.retained.forEach { path ->
                            Text(path, Modifier.padding(vertical=8.dp),fontSize=15.sp,fontWeight=FontWeight.Medium)
                        }
                        Text(stringResource(R.string.vi_restore_explain),fontSize=14.sp)
                        TextButton(onClick={reviewing=false}) { Text(stringResource(android.R.string.cancel)) }
                    }
                    if(prior.candidate!=null) Button(onClick={
                        if(needsReview && !reviewing) {
                            reviewing=true
                            return@Button
                        }
                        if(s.current() && root.isShowing) runCatching {
                            check(prior.live===host.versions.live && prior.packages===library.shelf.snapshot())
                            draftBlocked = host.live?.draft?.isNotBlank() == true
                            if(!draftBlocked) host.tasks.installSkill(prior.candidate)
                        }.onFailure { issue=true }
                    },modifier=Modifier.padding(top=8.dp).fillMaxWidth()){
                        Text(if(needsReview) stringResource(if(reviewing) R.string.vi_restore_keep else R.string.vi_restore_review)
                            else if(prior.historical)t("Restore from history","从历史版本恢复") else t("Restore together","一并恢复"))
                    }
                }
            }
            if(draftBlocked) Text(t("Your draft is safe. Open a new Vivy chat to restore.","当前草稿已保留，请在 Vivy 新会话中恢复。"),Modifier.padding(horizontal=20.dp))
            else if(issue) Text(t("Could not start recovery. Your saved versions are unchanged.","无法开始恢复，已保存的版本未改动。"),Modifier.padding(horizontal=20.dp))
        }
        var refresh by remember { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()
        val outside = if(applications) deviceEntries(host, refresh) else emptyList()
        val emptyApps: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=48.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
                Glyph("layers",ink,Modifier.size(36.dp))
                Text(t("No apps yet","还没有应用"),fontWeight=FontWeight.SemiBold,fontSize=20.sp)
                Text(t("Describe the app you want in chat, or share a link or file.",
                    "在会话里说说你想要的应用，也可以直接发链接或文件。"),
                    textAlign=androidx.compose.ui.text.style.TextAlign.Center,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick={if(s.current())host.pages.composeInChat()},modifier=Modifier.heightIn(min=48.dp)){
                    Text(t("Go to chat","去会话"))
                }
            }
        }
        var query by remember { mutableStateOf("") }
        SearchBox(zh, query, ink, if(applications)t("Search apps","搜索应用") else t("Search skill pages", "搜索技能页面")) { query = it }
        val needle = query.trim()
        val nativeItems = remember(needle) {
            if (needle.isEmpty()) entries else (if(applications) entries else all.filterNot { it.application }).filter {
                it.name.contains(needle, true) || it.id.contains(needle, true) ||
                    it.description.contains(needle, true)
            }
        }
        val archive = outside.orEmpty().firstOrNull { it.id == "archive" }
        val conflict = archive != null && (archive.component.packageName != "dev.vivy.archive" ||
            archive.component.className != "dev.vivy.archive.Reader")
        val offerArchive = applications && !s.trial && outside != null && (archive == null || conflict) &&
            entries.none { it.id == "archive" } && ("Archive".contains(needle,true) || "dev.vivy.archive".contains(needle,true))
        val matches = outside.orEmpty().sortedBy { it.id != "archive" }.filterNot { conflict && it == archive && !it.bound }.filter {
            it.label.contains(needle,true) || it.id.contains(needle,true) ||
                it.component.packageName.contains(needle,true)
        }
        val deviceRow: @Composable (DeviceEntry) -> Unit = { entry ->
            val isReader = entry.id == "archive" && !conflict
            val canOpen = entry.available && (entry.id != "archive" || isReader)
            fun operate(bind: Boolean) {
                if (!root.isShowing || !s.current()) return
                scope.launch {
                    try {
                        if (bind && entry.bound) host.bridge.authorization.withdraw(entry.id)
                        withContext(kotlinx.coroutines.Dispatchers.IO) {
                            if (bind) DeviceEntries.changeBinding(host, entry)
                            else check(entry.available && entry in DeviceEntries.list(host))
                        }
                        if (bind) refresh++
                        else if (root.isShowing && s.current()) {
                            // Explicit public launch carries no user data or grants.
                            host.startActivity(android.content.Intent(DeviceEntries.OPEN).setComponent(entry.component))
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        refresh++
                        host.message(host.getString(R.string.vi_device_unavailable))
                    }
                }
            }
            val title = host.getString(R.string.vi_device_identity, entry.label)
            val action = host.getString(if (entry.bound) R.string.vi_device_unbind else R.string.vi_device_bind)
            fun confirmIdentity() {
                val details = host.getString(R.string.vi_device_details, entry.id,
                    entry.component.flattenToShortString(), entry.revision, entry.signer.chunked(8).joinToString(" "))
                val note = host.getString(when {
                    !entry.available -> R.string.vi_device_stale_note
                    entry.bound -> R.string.vi_device_forget
                    else -> R.string.vi_device_confirm
                })
                host.dialog(title, details + "\n\n" + note, action, { operate(true) }, {})
            }
            Row(Modifier.fillMaxWidth().padding(start=20.dp,end=8.dp), verticalAlignment=Alignment.CenterVertically) {
                actions.Entry(entry.sidebarId, { if(canOpen) operate(false) }, Modifier.weight(1f), enabled=canOpen, device=entry) { click ->
                    Row(Modifier.fillMaxWidth().then(click)
                        .padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        if (isReader) ArchiveMark(false) else DeviceIcon(host, entry, ink)
                        Column(Modifier.weight(1f).padding(horizontal=14.dp)) {
                            Text(if (entry.available) entry.label else host.getString(R.string.vi_device_stale, entry.id),
                                fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Text(if (isReader && entry.available)
                                if (entry.bound) t("Installed · Bound","已安装 · 已绑定") else t("Installed","已安装")
                            else entry.component.packageName, fontSize=if (isReader) 14.sp else 12.sp,color=ink.copy(alpha=.65f),maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
                if (!entry.available) {
                    TextButton(onClick = ::confirmIdentity) { Text(action, color = ink) }
                } else IconButton(onClick = {
                    if (!isReader) confirmIdentity()
                    else host.pages.open(t("Access","访问")) { access ->
                        Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                            Text("Vivy",fontWeight=FontWeight.SemiBold)
                            Text(if (entry.bound) t("Bound","已绑定") else t("Not bound","未绑定"))
                            Text(t("Opening the reader does not grant access. Binding is a separate action.",
                                "打开阅读器不会授予访问权限。绑定需要单独确认。"))
                            OutlinedButton(onClick={ host.pages.dismiss(access, animate=false); confirmIdentity() }) { Text(action) }
                            HorizontalDivider()
                            Text("Archive",fontWeight=FontWeight.SemiBold)
                            Text(t("Offer this book to agents","向智能体提供本书"))
                            Text(t("Off by default. Check this setting in Archive. Only public chapters can be shared. Practice notes stay private.",
                                "此设置默认关闭，可在 Archive 内查看。仅可共享公开章节，练习笔记始终保密。"))
                        }
                    }
                }, modifier=Modifier.semantics {
                    contentDescription = "$title · $action"
                }) {
                    if (isReader) Text("•••",color=ink)
                    else Glyph(if (entry.bound) "access" else "adjust", ink, Modifier.size(21.dp))
                }
            }
        }
        key(needle) {
            if (!offerArchive && needle.isNotEmpty() && nativeItems.isEmpty() && matches.isEmpty() && outside != null) {
                Column(Modifier.fillMaxWidth().padding(top=24.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(if(applications) t("No matching installed app","没有匹配的已安装应用")
                        else t("No matching skill page","没有匹配的技能页面"), fontWeight=FontWeight.SemiBold)
                    Text(t("Ask in chat or share a repository link.", "可以在会话里描述需求，或发送仓库链接。"),
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick={
                        if (s.current() && root.isShowing) {
                            if (s.draft.isBlank() && needle.isNotEmpty())
                                s.draft=if(applications) t("Help me find an app for $needle","帮我找应用：$needle")
                                    else t("Help me find a skill for $needle","帮我找技能：$needle")
                            host.pages.composeInChat()
                        }
                    },modifier=Modifier.heightIn(min=48.dp)){Text(t("Go to chat","去会话"))}
                }
            } else SkillGrid(nativeItems, needle.isEmpty(), ink, actions, { if (root.isShowing) visit(root, it) }) {
                // Keep the search box and native tiles in place while device and history scans finish.
                if (offerArchive) item(key = "optional:archive", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth().clickable {
                        scope.launch {
                            val current = withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching { DeviceEntries.list(host).firstOrNull { it.id == "archive" } }
                            }
                            if (!root.isShowing || !s.current()) return@launch
                            if (current.isFailure) {
                                host.message(host.getString(R.string.vi_device_unavailable))
                                return@launch
                            }
                            if (current.getOrNull() != archive) {
                                refresh++
                                val reader = current.getOrNull()
                                if (reader != null && reader.available && reader.component.packageName == "dev.vivy.archive" &&
                                    reader.component.className == "dev.vivy.archive.Reader") {
                                    runCatching { host.startActivity(android.content.Intent(DeviceEntries.OPEN).setComponent(reader.component)) }
                                        .onFailure { host.message(host.getString(R.string.vi_device_unavailable)) }
                                }
                                return@launch
                            }
                            host.pages.open("Archive") { page ->
                                Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                                    ArchiveMark(true)
                                    Text(if (conflict) t("Check app identity","核对应用身份")
                                        else t("How to Build a Cookbook","如何建构 Cookbook"),fontSize=25.sp,
                                        lineHeight=31.sp,fontWeight=FontWeight.Bold)
                                    if (conflict) {
                                        Text(t("Vivy couldn’t verify this copy of Archive. Check the project before choosing a trusted release.",
                                            "Vivy 无法核验此应用。请先核对项目，再选择受信任的版本。"))
                                    } else {
                                        Text(t("Read offline and keep private notes with each chapter.","离线阅读，为每章留下私人笔记。"))
                                        HorizontalDivider()
                                        Text(t("No verified download yet","暂无已核验的下载"),fontWeight=FontWeight.SemiBold)
                                        Text(t("Archive is a separate app for Android 10 or later. Android will ask you to confirm installation when a verified package is available.",
                                            "Archive 是适用于 Android 10 及以上的独立应用。提供已核验的安装包后，Android 会请你确认安装。"),
                                            color=ink.copy(alpha=.7f),fontSize=14.sp)
                                    }
                                    Button(onClick={
                                        if (page.isShowing && s.current()) runCatching {
                                            host.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                                                android.net.Uri.parse("https://github.com/a1623040547-source/vivy-archive#readme")))
                                        }.onFailure { host.message(t("Could not open the project.","无法打开项目。")) }
                                    },modifier=Modifier.heightIn(min=48.dp),colors=ButtonDefaults.buttonColors(
                                        containerColor=ink,contentColor=MaterialTheme.colorScheme.surface)) {
                                        Text(t("View project  ↗","查看项目  ↗"))
                                    }
                                    Text("GitHub · vivy-archive",fontSize=14.sp,color=ink.copy(alpha=.7f))
                                }
                            }
                        }
                    }.padding(horizontal=20.dp, vertical=12.dp), verticalAlignment=Alignment.CenterVertically) {
                        ArchiveMark(false)
                        Column(Modifier.weight(1f).padding(horizontal=14.dp)) {
                            Text("Archive",fontWeight=FontWeight.Medium)
                            Text(if (conflict) t("Review identity","核对身份") else t("Optional · Not installed","可选 · 未安装"),
                                fontSize=14.sp,color=ink.copy(alpha=.7f))
                        }
                        Text("›",fontSize=24.sp,color=ink.copy(alpha=.7f))
                    }
                }
                items(matches.size, key = { matches[it].sidebarId }, span = { GridItemSpan(maxLineSpan) }) {
                    deviceRow(matches[it])
                }
                if (needle.isEmpty() && outside != null) {
                    if (!offerArchive && applications && historyReady && entries.isEmpty() && matches.isEmpty() && restore == null) {
                        item(key = "empty:apps", span = { GridItemSpan(maxLineSpan) }) { emptyApps() }
                    }
                    if (restore != null || draftBlocked || issue) {
                        item(key = "history:restore", span = { GridItemSpan(maxLineSpan) }) {
                            Column(Modifier.fillMaxWidth()) { recovery() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SkillRow(item: InstalledSkill, ink: Color, featured: Boolean, click: Modifier) {
    Row(Modifier.fillMaxWidth().then(click)
        .heightIn(min = if (featured) 95.dp else 76.dp)
        .padding(horizontal = if (featured) 10.dp else 0.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
        SkillIcon(item.icon, item.name, Modifier.size(if (featured) 34.dp else 24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.name, fontSize = if (featured) 18.sp else 16.sp, fontWeight = FontWeight.SemiBold)
            if (item.description.isNotBlank()) Text(item.description, fontSize = 14.sp, lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Glyph("arrow", ink.copy(alpha = .62f), Modifier.size(18.dp).rotate(-90f))
    }
}

@Composable
private fun SkillGrid(items: List<InstalledSkill>, featured: Boolean, ink: Color, actions: LibraryActions,
                      open: (InstalledSkill) -> Unit, trailing: LazyGridScope.() -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val core = items.firstOrNull { featured && it.id == CoreCatalog.ID }
    val tiles = if (core == null) items else items.filterNot { it == core }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = (maxWidth / (88.dp * scale)).toInt().coerceAtLeast(1)
        val columns = if (maxWidth < 480.dp) available.coerceAtMost(3) else available
        LazyVerticalGrid(columns = GridCells.Fixed(columns), modifier = Modifier.fillMaxSize()) {
            if (core != null) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(bottom = 22.dp)) {
                    actions.Entry(core.id,{ open(core) }) { SkillRow(core, ink, true, it) }
                    HorizontalDivider()
                }
            }
            items(tiles.size, key = { tiles[it].id }) { index ->
                actions.Entry(tiles[index].id,{ open(tiles[index]) }) { SkillTile(tiles[index], ink, it) }
            }
            trailing()
        }
    }
}

@Composable
private fun SkillTile(item: InstalledSkill, ink: Color, click: Modifier) {
    val name = item.name
    Column(Modifier.fillMaxWidth().heightIn(min=100.dp).clip(RoundedCornerShape(20.dp))
        .then(click).padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        SkillIcon(item.icon, name, Modifier.size(34.dp))
        Spacer(Modifier.height(12.dp))
        val style = LocalTextStyle.current.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium,
            lineHeight = 19.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        BoxWithConstraints(contentAlignment = Alignment.TopCenter) {
            val measure = androidx.compose.ui.text.rememberTextMeasurer()
            val label = remember(name, style, constraints.maxWidth, measure) {
                val cut = name.lastIndexOf('-')
                if (cut > 0 && measure.measure(name, style, softWrap = false).size.width > constraints.maxWidth)
                    name.substring(0,cut+1) + "\n" + name.substring(cut+1) else name
            }
            Text(label, Modifier.clearAndSetSemantics { text=androidx.compose.ui.text.AnnotatedString(name) },
                style = style, color = ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun DeviceIcon(host: Main, entry: DeviceEntry, ink: Color, side: androidx.compose.ui.unit.Dp = 36.dp) {
    val size = with(LocalDensity.current) { side.roundToPx().coerceIn(1, 256) }
    key(entry, size) {
        val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null) {
            if (entry.available) value = withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val icon = host.packageManager.getActivityIcon(entry.component).mutate()
                    val target = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
                    icon.setBounds(0, 0, size, size)
                    icon.draw(android.graphics.Canvas(target))
                    target.asImageBitmap()
                } catch (_: android.content.pm.PackageManager.NameNotFoundException) { null }
                catch (_: android.content.res.Resources.NotFoundException) { null }
            }
        }
        Box(Modifier.size(side), contentAlignment = Alignment.Center) {
            bitmap?.let { Image(it, null, Modifier.fillMaxSize()) }
                ?: Glyph("layers", ink, Modifier.size(24.dp))
        }
    }
}

@Composable
internal fun deviceEntries(host:Main, refresh:Int, strict:Boolean=false):List<DeviceEntry>? {
    var generation by remember { mutableIntStateOf(0) }
    DisposableEffect(host) {
        val lifecycle=host.lifecycle
        val observer=androidx.lifecycle.LifecycleEventObserver { _, e ->
            if(e==androidx.lifecycle.Lifecycle.Event.ON_RESUME) generation++
        }
        lifecycle.addObserver(observer)
        // A store update need not take focus away from the open catalogue.
        val receiver=object:android.content.BroadcastReceiver() {
            override fun onReceive(context:android.content.Context,event:android.content.Intent) {
                if(!event.getBooleanExtra(android.content.Intent.EXTRA_REPLACING,false)
                    || event.action==android.content.Intent.ACTION_PACKAGE_ADDED
                    || event.action==android.content.Intent.ACTION_PACKAGE_REPLACED) generation++
            }
        }
        val packages=android.content.IntentFilter().apply {
            addDataScheme("package")
            addAction(android.content.Intent.ACTION_PACKAGE_ADDED)
            addAction(android.content.Intent.ACTION_PACKAGE_REPLACED)
            addAction(android.content.Intent.ACTION_PACKAGE_REMOVED)
            addAction(android.content.Intent.ACTION_PACKAGE_CHANGED)
        }
        // All actions are protected system broadcasts. Never trust a package name
        // from the notification itself, re-query the platform instead.
        host.registerReceiver(receiver,packages)
        // Package broadcasts can precede launcher visibility after a retained-data reinstall.
        val launcher = host.getSystemService(android.content.pm.LauncherApps::class.java)
        val observerApps = object : android.content.pm.LauncherApps.Callback() {
            override fun onPackageAdded(name:String, user:android.os.UserHandle) { generation++ }
            override fun onPackageRemoved(name:String, user:android.os.UserHandle) { generation++ }
            override fun onPackageChanged(name:String, user:android.os.UserHandle) { generation++ }
            override fun onPackagesAvailable(names:Array<out String>, user:android.os.UserHandle, replacing:Boolean) { generation++ }
            override fun onPackagesUnavailable(names:Array<out String>, user:android.os.UserHandle, replacing:Boolean) { generation++ }
        }
        val registered = runCatching { launcher?.registerCallback(observerApps) }.isSuccess
        onDispose {
            if (registered) launcher?.unregisterCallback(observerApps)
            host.unregisterReceiver(receiver)
            lifecycle.removeObserver(observer)
        }
    }
    return produceState<List<DeviceEntry>?>(null,generation,refresh,host.versions.live,host.skills.library.shelf.snapshot()) {
        value=withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { DeviceEntries.list(host) }.getOrElse { if(strict) null else emptyList() }
        }
    }.value
}


@Composable
private fun ArchiveMark(large:Boolean) {
    Box(Modifier.size(if (large) 56.dp else 36.dp)
        .background(Color(0xff9a3925), RoundedCornerShape(if (large) 16.dp else 10.dp)),contentAlignment=Alignment.Center) {
        Canvas(Modifier.size(24.dp)) {
            val unit=size.width/24f
            val book=androidx.compose.ui.graphics.Path().apply {
                moveTo(3*unit,5*unit)
                quadraticTo(8*unit,3*unit,12*unit,6*unit)
                quadraticTo(16*unit,3*unit,21*unit,5*unit)
                lineTo(21*unit,19*unit)
                quadraticTo(16*unit,17*unit,12*unit,20*unit)
                quadraticTo(8*unit,17*unit,3*unit,19*unit)
                close()
                moveTo(12*unit,6*unit)
                lineTo(12*unit,20*unit)
            }
            drawPath(book,Color(0xfffff9ed),style=androidx.compose.ui.graphics.drawscope.Stroke(width=1.6f*unit))
        }
    }
}
