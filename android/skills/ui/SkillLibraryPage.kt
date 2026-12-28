package app.vivy.android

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
        if(applications && entries.isEmpty()){
            Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=48.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
                Glyph("layers",ink,Modifier.size(36.dp))
                Text(t("No apps yet","还没有应用"),fontWeight=FontWeight.SemiBold,fontSize=20.sp)
                Text(t("Ask Vivy to create an app in chat, or import one from a repository.",
                    "在对话中让 Vivy 创建应用，或从仓库导入。"),
                    textAlign=androidx.compose.ui.text.style.TextAlign.Center,color=MaterialTheme.colorScheme.onSurfaceVariant)
                all.find { it.id=="skill_creator" }?.let { creator ->
                    Button(onClick={visit(root,creator,"import_skill")},modifier=Modifier.heightIn(min=48.dp)){
                        Text(t("Import an app","导入应用"))
                    }
                }
            }
            return@open
        }
        var query by remember { mutableStateOf("") }
        SearchBox(zh, query, ink, if(applications)t("Search apps","搜索应用") else t("Search skills", "搜索技能")) { query = it }
        val needle = query.trim()
        val items = remember(needle) {
            if (needle.isEmpty()) entries else (if(applications) entries else all.filterNot { it.application }).filter {
                it.name.contains(needle, true) || it.id.contains(needle, true) ||
                    it.description.contains(needle, true)
            }
        }
        key(needle) {
            SkillGrid(items, needle.isEmpty(), ink, zh) { if (root.isShowing) visit(root, it) }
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
    if (items.isEmpty()) {
        Text(if (zh) "没找到匹配的技能" else "No matching skills", Modifier.padding(vertical = 32.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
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
