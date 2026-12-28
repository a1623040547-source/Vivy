package app.vivy.android

import androidx.compose.foundation.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp



internal fun openSkillLibrary(s: ChatScreen, applications: Boolean = false) {
    val host = s.host
    val library = SkillSource { host.skills.library.shelf(applications) }
    val zh = host.resources.configuration.locales[0].language == "zh"
    fun t(en: String, cn: String) = if (zh) cn else en
    val ink = Color(0xfff3f9ff)
    val all = library.installed().filter { it.visible }
    val members = all.flatMap { it.members }.toSet()
    val entries = all.filter { it.id !in members }.sortedBy { it.id != CoreCatalog.ID }

    fun visit(root: AppPage, item: InstalledSkill, route: String = item.home) {
        if (!s.current()) return
        val provider = host.skills.module(item.id) as? SkillPages
        val children = item.members.mapNotNull { id -> all.find { it.id == id } }
        fun supported(key: String) = key in item.pages && provider != null && key in provider.routes
        if (supported(route) && provider?.launchActivity(host, route) == true) return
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
            if (supported(route) || children.isEmpty()) {
                if (supported(route) && provider?.drawsSurface == true) provider.Page(host,route,zh,open)
                else SkillPaper {
                    if (supported(route)) provider?.Page(host, route, zh, open)
                    else SkillDetail(item, MaterialTheme.colorScheme.onSurface, zh)
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        provider?.Home(host, item, zh, open)
                    }
                    SkillFacet(item, 62)
                }
                Column {
                    children.forEachIndexed { index, child ->
                        if (index > 0) HorizontalDivider(Modifier.padding(start = 58.dp), color = Color(0x338de8ff))
                        SkillRow(child, ink, false) { if (page.isShowing) visit(root, child) }
                    }
                }
            }
        }
    }

    val title = if (applications) t("Applications", "应用") else t("Skills", "技能空间")
    host.pages.open(title, scroll = false) { root ->
        var query by remember { mutableStateOf("") }
        val hint = if (applications) t("Search applications", "搜索应用") else t("Search skills", "搜索技能")
        SearchBox(zh, query, ink, hint) { query = it }
        val needle = query.trim()
        val items = remember(needle) {
            if (needle.isEmpty()) entries else all.filter {
                it.name.contains(needle, true) || it.id.contains(needle, true) ||
                    it.description.contains(needle, true) ||
                    (it.actions + it.tools + it.hostTools + it.scripts).any { name -> name.contains(needle, true) }
            }
        }
        key(needle) {
            if (applications && items.isEmpty()) {
                Text(if (needle.isEmpty()) t("No applications installed", "暂无已安装的应用")
                    else t("No matching applications", "没找到匹配的应用"), Modifier.padding(vertical = 32.dp), color = ink)
            } else SkillGrid(items, needle.isEmpty(), ink, zh) { if (root.isShowing) visit(root, it) }
        }
    }
}

private val porcelain = Brush.linearGradient(
    0f to Color(0xfffbfdff), .66f to Color(0xffe0f2ff),
    .665f to Color(0xffbbdaef), 1f to Color(0xffeefaff)
)

@Composable
private fun SkillFacet(item: InstalledSkill, side: Int) {
    val facet=Brush.linearGradient(0f to Color(0xff285574),.56f to Color(0xff173454),
        .57f to Color(0xff20496a),1f to Color(0xff132846))
    Box(Modifier.size(side.dp).clip(FluoriteCut).background(facet),
        contentAlignment = Alignment.Center) {
        val tint=if (side>44) Modifier else Modifier.drawWithCache {
            val paint=androidx.compose.ui.graphics.Paint().apply {
                colorFilter=androidx.compose.ui.graphics.ColorFilter.tint(Color(0xffb5f1ff))
            }
            onDrawWithContent {
                val canvas=drawContext.canvas
                canvas.saveLayer(androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset.Zero,size),paint)
                drawContent()
                canvas.restore()
            }
        }
        val emblem=if(side>44) Modifier.clip(FluoriteCut).background(porcelain).padding(7.dp) else tint
        SkillIcon(item.icon,item.name,Modifier.size((side * (if(side>44) .84f else .58f)).dp).then(emblem))
    }
}

@Composable
private fun SkillRow(item: InstalledSkill, ink: Color, featured: Boolean, open: () -> Unit) {
    val foreground = if (featured) Color(0xff112238) else ink
    val frame = if (featured) Modifier.clip(FluoriteCut).background(porcelain) else Modifier
    Row(Modifier.fillMaxWidth().then(frame).clickable(role = Role.Button, onClick = open)
        .heightIn(min = if (featured) 112.dp else 84.dp)
        .padding(horizontal = if (featured) 16.dp else 0.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (featured) SkillIcon(item.icon, item.name, Modifier.size(44.dp))
        else SkillFacet(item, 44)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.name, color = foreground, fontSize = if (featured) 21.sp else 17.sp,
                fontWeight = FontWeight.SemiBold)
            if (item.description.isNotBlank()) Text(item.description, fontSize = 14.sp, lineHeight = 20.sp,
                color = if (featured) Color(0xff2f5072) else Color(0xffb3c9e2))
        }
        Glyph("arrow", if (featured) foreground else Color(0xff8de8ff), Modifier.size(18.dp).rotate(-90f))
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
    Column(Modifier.fillMaxWidth().heightIn(min=100.dp).clip(FluoriteCut)
        .clickable(role = Role.Button, onClick = open).padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        SkillFacet(item, 60)
        Spacer(Modifier.height(9.dp))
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
