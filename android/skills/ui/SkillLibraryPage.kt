package app.vivy.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 12

internal fun openSkillLibrary(s: ChatScreen) {
    val host = s.host
    val library = host.skills.library
    val zh = host.resources.configuration.locales[0].language == "zh"
    fun t(en: String, cn: String) = if (zh) cn else en
    val ink = Color(s.spec.ink)
    val all = library.installed()
    val members = all.flatMap { it.members }.toSet()
    val entries = all.filter { it.id !in members }.sortedBy { it.id != CoreCatalog.ID }

    fun startChat(root: AppPage, item: InstalledSkill) {
        if (!s.current()) return
        library.setAttached(item.id, true)
        if (s.draft.isBlank()) s.draft = item.starter.ifBlank {
            t("Use ${item.name} to ", "使用「${item.name}」帮我")
        }
        root.dismiss()
    }

    fun options(root: AppPage, item: InstalledSkill) {
        host.pages.open(item.name, scroll = false) {
            val active = remember(library.revision) { item.id in library.selected(all) }
            SkillDetail(s, item, active, ink, zh,
                develop = {
                    if (s.current()) {
                        root.dismiss()
                        host.sessions.develop(item.workspace)
                    }
                },
                toggle = { if (s.current()) library.setAttached(item.id, !active) },
                use = { startChat(root, item) })
        }
    }

    fun visit(root: AppPage, item: InstalledSkill, route: String = item.home) {
        if (!s.current()) return
        val provider = host.skills.module(item.id) as? SkillPages
            ?: CorePages.takeIf { core -> item.pages.any { core.supports(item.id, it) } }
        val children = item.members.mapNotNull { id -> all.find { it.id == id } }
        fun supported(key: String) = key in item.pages && provider != null && key in provider.routes &&
            (provider !== CorePages || CorePages.supports(item.id, key))
        if (children.isEmpty() && item.pages.none(::supported)) return options(root, item)
        host.pages.open(item.name, action = { page ->
            IconButton({ if (page.isShowing) options(root, item) }, Modifier.semantics {
                contentDescription = t("Skill settings", "技能设置")
            }) { Text("•••", color = ink) }
        }) { page ->
            val open: (String) -> Unit = { key ->
                if (page.isShowing && key != route && supported(key)) visit(root, item, key)
            }
            if (supported(route)) provider?.Page(host, route, zh, s.draft.isNotBlank(), { if (page.isShowing) startChat(root, item) }, open)
            else {
                if (children.isNotEmpty()) MemberList(host, item, children, zh, ink) { child ->
                    if (page.isShowing) visit(root, child)
                }
                provider?.Home(host, item, zh, open)
            }
        }
    }

    host.pages.open(t("Skills", "技能空间"), scroll = false) { root ->
        val attached = remember(library.revision) { library.selected(all) }
        var filter by remember { mutableStateOf(false) }
        var query by remember { mutableStateOf("") }
        SearchBox(zh, query, ink, t("Search skills", "搜索技能")) { query = it }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Filter(t("All", "全部"), !filter, ink) { filter = false }
            Filter(t("This chat", "当前会话") + "  " + attached.size, filter, ink) { filter = true }
        }
        val needle = query.trim()
        val items = remember(filter, attached, needle) {
            (if (filter) all else entries).filter {
                (!filter || it.id in attached) && (it.name.contains(needle, true) ||
                    it.id.contains(needle, true) || it.description.contains(needle, true))
            }
        }
        key(filter, needle) {
            SkillGrid(items, attached, ink, zh) { if (root.isShowing) visit(root, it) }
        }
    }
}

@Composable
private fun MemberList(host: Main, item: InstalledSkill, children: List<InstalledSkill>,
                       zh: Boolean, ink: Color, visit: (InstalledSkill) -> Unit) {
    if (item.id == CoreCatalog.ID) CorePages.Workspace(host, zh)
    Column {
        for (child in children) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { visit(child) }
                .heightIn(min = 60.dp).padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SkillIcon(child.icon, child.name, Modifier.size(22.dp))
                Text(child.name, Modifier.weight(1f), color = ink, fontSize = 16.sp,
                    lineHeight = 24.sp, fontWeight = FontWeight.Medium)
                Glyph("arrow", ink.copy(alpha = .62f), Modifier.size(18.dp).rotate(-90f))
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun Filter(title: String, active: Boolean, ink: Color, choose: () -> Unit) {
    Column(Modifier.semantics { selected = active }.clickable(role = Role.Tab, onClick = choose)
        .heightIn(min = 48.dp), verticalArrangement = Arrangement.Center) {
        Text(title, Modifier.padding(vertical = 12.dp), color = ink.copy(alpha = if (active) 1f else .65f),
            fontSize = 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
        Box(Modifier.size(20.dp, 2.dp).background(if (active) ink else Color.Transparent))
    }
}

@Composable
private fun SkillGrid(
    items: List<InstalledSkill>, attached: Set<String>, ink: Color, zh: Boolean,
    open: (InstalledSkill) -> Unit
) {
    val count = items.size
    if (count == 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(if (zh) "暂无匹配的技能" else "No matching skills", color = ink.copy(alpha = .58f))
        }
        return
    }
    val pages = (count + PAGE_SIZE - 1) / PAGE_SIZE
    val pager = rememberPagerState(pageCount = { pages })
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
            val start = page * PAGE_SIZE
            LazyVerticalGrid(columns = GridCells.Adaptive(132.dp), modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items((count - start).coerceIn(0, PAGE_SIZE), key = { items[start + it].id }) {
                    val skill = items[start + it]
                    SkillTile(skill, skill.id in attached, ink, zh) {
                        open(skill)
                    }
                }
            }
        }
        if (pages > 1) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            fun go(offset: Int) {
                scope.launch { pager.animateScrollToPage((pager.currentPage + offset).coerceIn(0, pages - 1)) }
            }
            IconButton({ go(-1) }, Modifier.semantics { contentDescription = if (zh) "上一页" else "Previous page" },
                enabled = pager.currentPage > 0) { Glyph("arrow", LocalContentColor.current, Modifier.rotate(90f)) }
            Text("${pager.currentPage + 1} / $pages", Modifier.padding(horizontal = 16.dp),
                color = ink.copy(alpha = .65f), fontSize = 14.sp)
            IconButton({ go(1) }, Modifier.semantics { contentDescription = if (zh) "下一页" else "Next page" },
                enabled = pager.currentPage < pages - 1) { Glyph("arrow", LocalContentColor.current, Modifier.rotate(-90f)) }
        }
    }
}

@Composable
private fun SkillTile(item: InstalledSkill, active: Boolean, ink: Color, zh: Boolean, open: () -> Unit) {
    val name = item.name
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
        .semantics { if (active) stateDescription = if (zh) "已接入" else "In this chat" }
        .clickable(role = Role.Button, onClick = open).padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val shape = RoundedCornerShape(23.dp)
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(64.dp).background(ink.copy(alpha = .04f), shape)
                .border(1.dp, ink.copy(alpha = .055f), shape), contentAlignment = Alignment.Center) {
                SkillIcon(item.icon, name, Modifier.size(34.dp))
            }
            if (active) Canvas(Modifier.align(Alignment.BottomEnd).size(22.dp)
                .background(ink, CircleShape).border(2.dp, Color.White, CircleShape)) {
                val u = size.width / 22
                drawLine(Color.White, Offset(6*u,11*u), Offset(10*u,15*u), 2*u, StrokeCap.Round)
                drawLine(Color.White, Offset(10*u,15*u), Offset(16*u,8*u), 2*u, StrokeCap.Round)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
