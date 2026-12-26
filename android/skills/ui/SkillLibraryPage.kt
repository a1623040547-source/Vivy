package app.vivy.android

import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.draw.drawBehind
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
        val children = item.members.mapNotNull { id -> all.find { it.id == id } }
        fun supported(key: String) = key in item.pages && provider != null && key in provider.routes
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
                provider?.Home(host, item, zh, open)
                for (child in children) key(child.id) {
                    val module = host.skills.module(child.id) as? SkillPages
                    val inline = module?.inlineInGroup == true && child.home in child.pages && child.home in module.routes
                    var expanded by remember { mutableStateOf(false) }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).clickable(role = Role.Button) {
                            if (page.isShowing) {
                                if (inline) expanded = !expanded else visit(root, child)
                            }
                        }.heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SkillIcon(child.icon, child.name, Modifier.size(22.dp))
                            Text(child.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                            Glyph("arrow", ink.copy(alpha = .62f), Modifier.size(18.dp)
                                .rotate(if (!inline) -90f else if (expanded) 180f else 0f))
                        }
                        if (inline) IconButton({ if (page.isShowing) options(root, child) },
                            Modifier.semantics { contentDescription = child.name + t(" settings", "设置") }) {
                            Text("•••", color = ink)
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(expanded) {
                        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            module?.Page(host, child.home, zh, s.draft.isNotBlank(),
                                { if (page.isShowing) startChat(root, child) },
                                { if (page.isShowing) visit(root, child, it) })
                        }
                    }
                }
            }
        }
    }

    host.pages.open(t("Skills", "技能空间"), scroll = false) { root ->
        val attached = remember(library.revision) { library.selected(all) }
        val pager = rememberPagerState { 2 }
        val scope = rememberCoroutineScope()
        var query by remember { mutableStateOf("") }
        SearchBox(zh, query, ink, t("Search skills", "搜索技能")) { query = it }
        val titles = listOf(t("All", "全部"), t("This chat", "当前会话") + "  " + attached.size)
        val inset = with(LocalDensity.current) { 12.dp.roundToPx().toFloat() }
        val edges = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
        Row(Modifier.fillMaxWidth().selectableGroup().drawBehind {
            val a = edges[0] ?: return@drawBehind
            val b = edges[1] ?: return@drawBehind
            val fraction = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
            val x = a.first + (b.first - a.first) * fraction
            val width = a.second + (b.second - a.second) * fraction
            val y = size.height - 1.dp.toPx()
            drawLine(ink, Offset(x, y), Offset(x + width, y), 2.dp.toPx(), StrokeCap.Round)
        }) {
            titles.forEachIndexed { index, title ->
                val active = pager.settledPage == index
                Box(Modifier.onGloballyPositioned {
                    edges[index] = it.positionInParent().x + inset to (it.size.width - 2 * inset)
                }.selectable(active, role = Role.Tab) {
                    if (pager.settledPage != index || pager.isScrollInProgress)
                        scope.launch { pager.animateScrollToPage(index) }
                }.heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(title, color = ink.copy(alpha = if (active) 1f else .65f),
                        fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        val needle = query.trim()
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            val items = remember(page, attached, needle) {
                (if (page == 1 || needle.isNotEmpty()) all else entries).filter {
                    (page == 0 || it.id in attached) && (it.name.contains(needle, true) ||
                        it.id.contains(needle, true) || it.description.contains(needle, true))
                }
            }
            key(needle) {
                SkillGrid(items, attached, ink, zh, page == 1 && attached.isEmpty() && needle.isEmpty()) {
                    if (root.isShowing) visit(root, it)
                }
            }
        }
    }
}

@Composable
private fun SkillGrid(
    items: List<InstalledSkill>, attached: Set<String>, ink: Color, zh: Boolean, emptyChat: Boolean,
    open: (InstalledSkill) -> Unit
) {
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(if (emptyChat) (if (zh) "此会话尚未添加技能" else "No skills added to this chat")
                else if (zh) "暂无匹配的技能" else "No matching skills", color = ink.copy(alpha = .65f))
        }
        return
    }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = (maxWidth / (88.dp * scale)).toInt().coerceAtLeast(1)
        val columns = if (maxWidth < 480.dp) available.coerceAtMost(3) else available
        LazyVerticalGrid(columns = GridCells.Fixed(columns), modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 12.dp)) {
            items(items.size, key = { items[it].id }) {
                val skill = items[it]
                SkillTile(skill, skill.id in attached, ink, zh) { open(skill) }
            }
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
        val shape = RoundedCornerShape(18.dp)
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(54.dp).background(ink.copy(alpha = .04f), shape)
                .border(1.dp, ink.copy(alpha = .055f), shape), contentAlignment = Alignment.Center) {
                SkillIcon(item.icon, name, Modifier.size(30.dp))
            }
            if (active) Canvas(Modifier.align(Alignment.BottomEnd).size(22.dp)
                .background(ink, CircleShape).border(2.dp, Color.White, CircleShape)) {
                val u = size.width / 22
                drawLine(Color.White, Offset(6*u,11*u), Offset(10*u,15*u), 2*u, StrokeCap.Round)
                drawLine(Color.White, Offset(10*u,15*u), Offset(16*u,8*u), 2*u, StrokeCap.Round)
            }
        }
        Spacer(Modifier.height(8.dp))
        val style = LocalTextStyle.current.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium,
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
