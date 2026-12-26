package app.vivy.android

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 12

@Composable
internal fun SkillLibraryPage(s: ChatScreen, close: () -> Unit) {
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    val focus = LocalFocusManager.current
    val ink = Color(s.spec.ink)
    val library = s.host.skills.library
    val all=remember(s,zh){library.installed()}
    val entries=remember(all) {
        val children=all.flatMap { it.members }.toSet()
        all.filter { it.id==CoreCatalog.ID || it.id !in children }.sortedBy { it.id!=CoreCatalog.ID }
    }
    val attached = remember(s, all, library.revision) { library.selected(all) }
    var filter by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var stack by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val target=stack.substringAfterLast("|")
    val detail=all.find { it.id+"/"+it.binding==target }
    var route by androidx.compose.runtime.saveable.rememberSaveable(target) { mutableStateOf(detail?.home?.takeUnless {it=="overview"}.orEmpty()) }
    val pages=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    fun t(en: String, cn: String) = if (zh) cn else en
    fun exit() {
        focus.clearFocus()
        close()
    }
    fun back() {
        if(route.isNotEmpty()) route="" else if (detail != null) stack=stack.substringBeforeLast("|","") else exit()
    }
    fun prepare(starter: String, item: InstalledSkill? = null) {
        if (!s.current()) return
        if (item != null) library.setAttached(item.id, true)
        if (s.draft.isBlank()) s.draft = starter
        else if (item == null) {
            val next = s.draft + "\n" + starter
            if (next.length > 4000) {
                s.host.message(t("Your message is full.", "当前消息已达到字数上限。"))
                return
            }
            s.draft = next
        }
        exit()
    }
    BackHandler { back() }
    Surface(Modifier.fillMaxSize(), color = Color(s.spec.paper), contentColor = ink) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
            Box(Modifier.fillMaxWidth().height(60.dp)) {
                IconButton(::back, Modifier.align(Alignment.CenterStart).semantics {
                    contentDescription = t("Back", "返回")
                }) { Glyph("arrow", ink, Modifier.rotate(90f)) }
                Text(t("Skills", "技能空间"), Modifier.align(Alignment.Center).semantics { heading() },
                    fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
            }
            val selected = detail
            if (selected == null) {
                SearchBox(zh, query, ink, t("Search skills", "搜索技能")) { query = it }
                Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Filter(t("All", "全部"), !filter, ink) { filter = false }
                    Filter(t("This chat", "当前会话") + "  " + attached.size, filter, ink) { filter = true }
                }
            }
            Box(Modifier.weight(1f)) {
                val needle = query.trim()
                val items = remember(entries, filter, attached, needle) {
                    (if(filter)all else entries).filter {
                        (!filter || it.id in attached) && (it.name.contains(needle, true) ||
                            it.id.contains(needle, true) || it.description.contains(needle, true))
                    }
                }
                Box(if (selected != null) Modifier.clearAndSetSemantics { } else Modifier) {
                    key(filter, needle) {
                        SkillGrid(items, attached, ink, zh,
                            open = { focus.clearFocus(); stack=it.id+"/"+it.binding })
                    }
                }
                if (selected != null) Surface(Modifier.fillMaxSize(), color = Color(s.spec.paper)) {
                    val active = selected.id in attached
                    val provider=s.host.skills.module(selected.id) as? SkillPages ?: CorePages.takeIf { core -> selected.pages.any { core.supports(selected.id,it) } }
                    if(route.isNotEmpty() && provider!=null && route in provider.routes && route in selected.pages &&
                        (provider !== CorePages || CorePages.supports(selected.id,route))) {
                        pages.SaveableStateProvider(target+"/"+route) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                                verticalArrangement=Arrangement.spacedBy(14.dp)) {
                                provider.Page(s.host,route,zh)
                            }
                        }
                    } else pages.SaveableStateProvider(target) {
                    SkillDetail(s, selected, active, ink, zh, {
                        if(s.current()) {
                            exit()
                            s.host.sessions.develop(selected.workspace)
                        }
                    }, provider, {route=it},
                        children=all.filter { it.id in selected.members }.sortedBy {selected.members.indexOf(it.id)},
                        visit={child->val next=child.id+"/"+child.binding
                            if(next !in stack.split("|"))stack+="|"+next},
                        toggle = { if (s.current()) library.setAttached(selected.id, !active) },
                        use = { prepare(selected.starter.ifBlank {
                            t("Use ${selected.name} to ", "使用「${selected.name}」帮我")
                        }, selected) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Filter(title: String, active: Boolean, ink: Color, choose: () -> Unit) {
    Box(Modifier.clip(CircleShape).background(if (active) ink else ink.copy(alpha = .055f))
        .semantics { selected = active }.clickable(role = Role.Tab, onClick = choose)
        .padding(horizontal = 17.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(title, color = if (active) MaterialTheme.colorScheme.surface else ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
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
            LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.fillMaxSize(),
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
            Box(Modifier.size(74.dp).background(ink.copy(alpha = .04f), shape)
                .border(1.dp, ink.copy(alpha = .055f), shape), contentAlignment = Alignment.Center) {
                SkillIcon(item.icon, name, Modifier.size(46.dp))
            }
            val surface=MaterialTheme.colorScheme.surface
            if (active) Canvas(Modifier.align(Alignment.BottomEnd).size(22.dp)
                .background(ink, CircleShape).border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)) {
                val u = size.width / 22
                drawLine(surface, Offset(6*u,11*u), Offset(10*u,15*u), 2*u, StrokeCap.Round)
                drawLine(surface, Offset(10*u,15*u), Offset(16*u,8*u), 2*u, StrokeCap.Round)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
