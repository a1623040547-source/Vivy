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
    var route by androidx.compose.runtime.saveable.rememberSaveable(target) { mutableStateOf("") }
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
    fun create() {
        prepare(t("Help me create a reusable skill with its own icon for ",
            "帮我创建一个可复用的技能，配上合适的图标，用来"))
    }
    BackHandler { back() }
    Surface(Modifier.fillMaxSize(), color = Color(s.spec.paper), contentColor = ink) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
            Box(Modifier.fillMaxWidth().height(60.dp)) {
                IconButton(::back, Modifier.align(Alignment.CenterStart).semantics {
                    contentDescription = t("Back", "返回")
                }) { Glyph("arrow", ink, Modifier.rotate(90f)) }
                if (detail == null && entries.size >= PAGE_SIZE) {
                    IconButton(::create, Modifier.align(Alignment.CenterEnd).semantics {
                        contentDescription = t("Create skill", "创建技能")
                    }) { Glyph("add", ink) }
                }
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
                        SkillGrid(items, attached, !filter && needle.isEmpty() && entries.size < PAGE_SIZE, ink, zh,
                            open = { focus.clearFocus(); stack=it.id+"/"+it.binding },
                            create = ::create)
                    }
                }
                if (selected != null) Surface(Modifier.fillMaxSize(), color = Color(s.spec.paper)) {
                    val active = selected.id in attached
                    val provider=s.host.skills.module(selected.id) as? SkillPages ?: CorePages.takeIf {selected.id in it.routes && selected.pages.any { page->page in it.routes }}
                    if(route.isNotEmpty() && provider!=null && route in provider.routes && route in selected.pages) {
                        pages.SaveableStateProvider(target+"/"+route) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                                verticalArrangement=Arrangement.spacedBy(14.dp)) {
                                provider.Page(s.host,route,zh)
                            }
                        }
                    } else pages.SaveableStateProvider(target) {
                    SkillDetail(s, selected, active, ink, zh, provider, {route=it},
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
        Text(title, color = if (active) Color.White else ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SkillGrid(
    items: List<InstalledSkill>, attached: Set<String>, allowCreate: Boolean, ink: Color, zh: Boolean,
    open: (InstalledSkill) -> Unit, create: () -> Unit
) {
    val count = items.size + if (allowCreate) 1 else 0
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
                items((count - start).coerceIn(0, PAGE_SIZE), key = { items.getOrNull(start + it)?.id ?: "+" }) {
                    val skill = items.getOrNull(start + it)
                    SkillTile(skill, skill?.id in attached, ink, zh) {
                        if (skill == null) create() else open(skill)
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
private fun SkillTile(item: InstalledSkill?, active: Boolean, ink: Color, zh: Boolean, open: () -> Unit) {
    val name = item?.name ?: if (zh) "创建技能" else "Create skill"
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
        .semantics { if (active) stateDescription = if (zh) "已接入" else "In this chat" }
        .clickable(role = Role.Button, onClick = open).padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val shape = RoundedCornerShape(23.dp)
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(74.dp).background(ink.copy(alpha = .04f), shape)
                .border(1.dp, ink.copy(alpha = .055f), shape), contentAlignment = Alignment.Center) {
                if (item == null) Glyph("add", ink.copy(alpha = .62f), Modifier.size(32.dp))
                else SkillIcon(item.icon, name, Modifier.size(46.dp))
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
