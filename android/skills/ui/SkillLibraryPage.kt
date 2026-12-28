package app.vivy.android

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import androidx.compose.foundation.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp



internal fun openSkillLibrary(s: ChatScreen, applications:Boolean=false) {
    val host = s.host
    val library = host.skills.library
    val zh = host.resources.configuration.locales[0].language == "zh"
    fun t(en: String, cn: String) = if (zh) cn else en
    val ink = Color(s.spec.ink)
    val all = library.installed().filter { it.visible && !it.portable }
    val members = all.flatMap { it.members }.toSet()
    val entries = all.filter { it.id !in members && it.application==applications }.sortedBy { it.id != CoreCatalog.ID }

    fun visit(root: AppPage, item: InstalledSkill, route: String = item.home) {
        if (!s.current()) return
        val provider = host.skills.module(item.id) as? SkillPages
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
        host.pages.open(item.name, scroll = !(supported(route) && provider?.ownsScroll(route) == true), action = { page ->
            SkillOptions(host, item, zh) {
                if (s.current() && page.isShowing) {
                    root.dismiss()
                    host.sessions.develop(item.workspace)
                }
            }
        }) { page ->
            val open: (String) -> Unit = { key ->
                if (page.isShowing && key != route && supported(key)) visit(root, item, key)
            }
            if (supported(route)) provider?.Page(host, route, zh, open)
            else {
                if (children.isEmpty()) SkillDetail(item, ink, zh)
                else {
                    provider?.Home(host, item, zh, open)
                    Column {
                        children.forEachIndexed { index, child ->
                            if (index > 0) HorizontalDivider(Modifier.padding(start = 39.dp))
                            SkillRow(child, ink, false) { if (page.isShowing) visit(root, child) }
                        }
                    }
                }
            }
        }
    }

    host.pages.open(if(applications)t("Applications","应用") else t("Skills", "技能空间"), scroll = false) { root ->
        var restore by remember { mutableStateOf<InstalledChanges?>(null) }
        var issue by remember { mutableStateOf(false) }
        var draftBlocked by remember { mutableStateOf(false) }
        LaunchedEffect(host.versions.live) {
            withContext(host.workspace.asCoroutineDispatcher()) {
                runCatching { InstalledChanges.previous(host.versions,library.shelf.snapshot()) }
            }.onSuccess { restore=it }.onFailure { issue=true }
        }
        restore?.let { prior ->
            Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=12.dp)) {
                Text(prior.names,fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                Text(if(prior.candidate==null) t("Previous version saved. Changes need review.","旧版本已保留，部分改动需要合并。")
                    else if(prior.historical)t("From an older installation. Restore only if you still want these items.","来自较早的安装记录。仅在仍需要这些项目时恢复。")
                    else t("Rebuild with your saved apps and skills.","将已保存的应用和技能合并到当前版本。"),fontSize=14.sp)
                if(prior.candidate!=null) Button(onClick={
                    if(s.current() && root.isShowing) runCatching {
                        check(prior.live===host.versions.live && prior.packages===library.shelf.snapshot())
                        draftBlocked = host.live?.draft?.isNotBlank() == true
                        if(!draftBlocked) host.tasks.installSkill(prior.candidate)
                    }.onFailure { issue=true }
                },modifier=Modifier.padding(top=8.dp).fillMaxWidth()){
                    Text(if(prior.historical)t("Restore from history","从历史版本恢复") else t("Restore together","一并恢复"))
                }
            }
        }
        if(draftBlocked) Text(t("Your draft is safe. Open a new Vivy chat to restore.","当前草稿已保留，请在 Vivy 新会话中恢复。"),Modifier.padding(horizontal=20.dp))
        else if(issue) Text(t("Could not start recovery. Your saved versions are unchanged.","无法开始恢复，已保存的版本未改动。"),Modifier.padding(horizontal=20.dp))
        if(applications && entries.isEmpty() && restore!=null)return@open
        val outside = if(applications) deviceEntries(host, all.map { it.id }.toSet()) else emptyList()
        if(applications && outside == null) return@open
        if(applications && entries.isEmpty() && outside.isNullOrEmpty()){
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
            return@open
        }
        var query by remember { mutableStateOf("") }
        SearchBox(zh, query, ink, if(applications)t("Search installed apps","搜索已安装应用") else t("Search skill pages", "搜索技能页面")) { query = it }
        val needle = query.trim()
        val items = remember(needle) {
            if (needle.isEmpty()) entries else (if(applications) entries else all.filterNot { it.application }).filter {
                it.name.contains(needle, true) || it.id.contains(needle, true) ||
                    it.description.contains(needle, true)
            }
        }
        val matches = outside.orEmpty().filter { it.label.contains(needle,true) || it.id.contains(needle,true) }
        matches.forEach { entry ->
            Row(Modifier.fillMaxWidth().clickable {
                if (root.isShowing && s.current()) {
                    try { entry.open(host) }
                    catch (_: Exception) { host.message(t("App unavailable","应用不可用")) }
                }
            }.padding(horizontal=20.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Glyph("layers", ink, Modifier.size(24.dp))
                Column(Modifier.weight(1f).padding(horizontal=14.dp)) {
                    Text(entry.label, fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(entry.component.packageName, fontSize=12.sp,color=ink.copy(alpha=.65f),maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                Glyph("arrow",ink,Modifier.size(18.dp).rotate(-90f))
            }
        }
        key(needle) {
            if (items.isEmpty() && matches.isEmpty()) {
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
            } else SkillGrid(items, needle.isEmpty(), ink, zh) { if (root.isShowing) visit(root, it) }
        }
    }
}

@Composable
private fun SkillRow(item: InstalledSkill, ink: Color, featured: Boolean, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open)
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
private fun SkillGrid(items: List<InstalledSkill>, featured: Boolean, ink: Color, zh: Boolean,
                      open: (InstalledSkill) -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val core = items.firstOrNull { featured && it.id == CoreCatalog.ID }
    val tiles = if (core == null) items else items.filterNot { it == core }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = (maxWidth / (88.dp * scale)).toInt().coerceAtLeast(1)
        val columns = if (maxWidth < 480.dp) available.coerceAtMost(3) else available
        LazyVerticalGrid(columns = GridCells.Fixed(columns), modifier = Modifier.fillMaxSize()) {
            if (core != null) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(bottom = 22.dp)) {
                    SkillRow(core, ink, true) { open(core) }
                    HorizontalDivider()
                }
            }
            items(tiles.size, key = { tiles[it].id }) { index ->
                SkillTile(tiles[index], ink) { open(tiles[index]) }
            }
        }
    }
}

@Composable
private fun SkillTile(item: InstalledSkill, ink: Color, open: () -> Unit) {
    val name = item.name
    Column(Modifier.fillMaxWidth().heightIn(min=100.dp).clip(RoundedCornerShape(20.dp))
        .clickable(role = Role.Button, onClick = open).padding(horizontal = 4.dp, vertical = 12.dp),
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

// Discovery is not authorization. Public UI launch carries no host data or grants.
private const val OPEN_ENTRY = "app.vivy.action.OPEN_V1"
private data class DeviceEntry(val id:String, val label:String,
    val component:android.content.ComponentName, val revision:Long, val signer:String) {
    fun open(host:Main) {
        val pm=host.packageManager
        check(pm.getPackageInfo(component.packageName,0).longVersionCode==revision)
        check(pm.hasSigningCertificate(component.packageName,android.util.Base64.decode(signer,0),0))
        host.startActivity(android.content.Intent(OPEN_ENTRY).setComponent(component))
    }
}

@Composable
private fun deviceEntries(host:Main, masked:Set<String>):List<DeviceEntry>? {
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
        onDispose {
            host.unregisterReceiver(receiver)
            lifecycle.removeObserver(observer)
        }
    }
    return produceState<List<DeviceEntry>?>(null,generation,masked) {
        value=withContext(kotlinx.coroutines.Dispatchers.IO) {
            val pm=host.packageManager
            pm.queryIntentActivities(android.content.Intent(OPEN_ENTRY),0x10000 or 0x80).mapNotNull { info ->
                runCatching {
                    val a=info.activityInfo
                    require(a.exported && a.enabled && a.permission.isNullOrEmpty())
                    val id=a.metaData.getString("app.vivy.id")!!
                    require(id.matches(Regex("[a-z][a-z0-9_]{0,30}")) && id !in masked)
                    val pkg=pm.getPackageInfo(a.packageName,android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
                    val cert=pkg.signingInfo!!.apkContentsSigners.single().toByteArray()
                    DeviceEntry(id,info.loadLabel(pm).toString(),android.content.ComponentName(a.packageName,a.name),
                        pkg.longVersionCode,android.util.Base64.encodeToString(cert,2))
                }.getOrNull()
            }.groupBy { it.id }.values.mapNotNull { it.singleOrNull() }
        }
    }.value
}
