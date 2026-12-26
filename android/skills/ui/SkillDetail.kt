package app.vivy.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SkillDetail(
    s: ChatScreen, item: InstalledSkill, attached: Boolean, ink: Color, zh: Boolean,
    develop:()->Unit, pages:SkillPages?, navigate:(String)->Unit, children:List<InstalledSkill>,visit:(InstalledSkill)->Unit, toggle: () -> Unit, use: () -> Unit
) {
    val muted = ink.copy(alpha = .62f)
    fun t(en: String, cn: String) = if (zh) cn else en
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(Modifier.size(76.dp).background(ink.copy(alpha = .045f), RoundedCornerShape(23.dp)),
                contentAlignment = Alignment.Center) {
                SkillIcon(item.icon, item.name, Modifier.size(48.dp))
            }
            Column {
                Text(item.name, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, color = ink)
                Spacer(Modifier.height(5.dp))
                Text("v" + item.version, color = muted, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(22.dp))
        Text(item.description, color = ink, fontSize = 16.sp, lineHeight = 25.sp)
        TextButton(develop) { Text(t("Develop in workspace", "在工作区继续开发")) }
        Text(item.workspace, color = muted, fontSize = 13.sp)
        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = ink.copy(alpha = .10f))
        for(child in children) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role=Role.Button){ visit(child) }
                .heightIn(min=48.dp).padding(horizontal=8.dp,vertical=12.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(child.name,color=ink,fontSize=16.sp,lineHeight=24.sp,fontWeight=FontWeight.Medium)
                Text(child.description,color=muted,fontSize=14.sp,lineHeight=20.sp)
            }
            Glyph("arrow",muted,Modifier.size(18.dp).rotate(-90f))
        }
        if(pages!=null && item.pages.isNotEmpty()) {
            key(item.binding) { pages.Home(s.host,item,zh) { if(it in pages.routes && it in item.pages)navigate(it) } }
        }
        if (item.extensions.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (action in item.extensions) {
                    val places = action.targets.joinToString(if (zh) "、" else ", ") {
                        when (it) {
                            "draft" -> t("draft", "输入框")
                            "message" -> t("message", "消息")
                            else -> t("selection", "选中文本")
                        }
                    }
                    Text(action.label, color = ink, fontWeight = FontWeight.Medium)
                    Text(places, color = muted, fontSize = 14.sp)
                }
                Text(t("Only the text you choose is sent to the connected model when you run an action.",
                    "点选操作后，仅将目标文本交给当前连接的模型处理。"),
                    color = muted, fontSize = 14.sp, lineHeight = 21.sp)
            }
            HorizontalDivider(color = ink.copy(alpha = .10f))
        }
        if (item.actions.isNotEmpty() || item.agentGuide.isNotBlank() || item.starter.isNotBlank() ||
            item.scripts.isNotEmpty() || item.tools.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(t("Use in this chat", "接入当前会话"), color = ink, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(t("Vivy will prefer this skill for relevant requests.",
                        "下一轮起，优先用它处理相关任务。"),
                        color = muted, fontSize = 14.sp, lineHeight = 21.sp)
                }
                Switch(checked = attached, onCheckedChange = { toggle() },
                    modifier = Modifier.semantics {
                        contentDescription = t("Use in this chat", "接入当前会话")
                    }, colors = SwitchDefaults.colors(
                        checkedTrackColor = ink, checkedThumbColor = MaterialTheme.colorScheme.surface,
                        uncheckedTrackColor = ink.copy(alpha = .15f), uncheckedThumbColor = MaterialTheme.colorScheme.surface,
                        uncheckedBorderColor = Color.Transparent))
            }
            HorizontalDivider(color = ink.copy(alpha = .10f))
            if (item.starter.isNotBlank() && s.draft.isBlank()) {
                Spacer(Modifier.height(26.dp))
                Text(t("Try asking", "试试这样问"), color = muted, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Text(item.starter, Modifier.fillMaxWidth().background(ink.copy(alpha = .045f), RoundedCornerShape(16.dp))
                    .padding(16.dp), fontSize = 15.sp, lineHeight = 23.sp, color = ink)
            }
            Spacer(Modifier.height(22.dp))
            if(item.starter.isNotBlank()||item.actions.isNotEmpty()||item.tools.isNotEmpty()||item.scripts.isNotEmpty()) Button(use, Modifier.fillMaxWidth().heightIn(min = 50.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = MaterialTheme.colorScheme.surface)) {
                Text(if (s.draft.isBlank()) t("Try in chat", "在对话中试用") else t("Use with my draft", "用于当前草稿"),
                    fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
        }
        val module = s.host.skills.module(item.id) as? AccountService
        if (module != null) {
            var label by remember(module, zh) { mutableStateOf(module.disconnectLabel(s.host, zh)) }
            if (label != null) TextButton({
                if (s.current()) {
                    module.disconnect(s.host)
                    label = module.disconnectLabel(s.host, zh)
                }
            }, Modifier.align(Alignment.CenterHorizontally)) {
                Text(label.orEmpty(), color = muted)
            }
        }
    }
}

@Composable
internal fun chatSkills(s: ChatScreen, zh: Boolean): List<InstalledSkill> {
    if (s.trial) return emptyList()
    val library = s.host.skills.library
    return remember(s, zh, library.revision) {
        val all = library.installed()
        val chosen = library.selected(all)
        all.filter { it.id in chosen }
    }
}

@Composable
internal fun AttachedSkills(s: ChatScreen, items: List<InstalledSkill>, zh: Boolean) {
    if (items.isEmpty()) return
    val ink = Color(s.spec.ink)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { item ->
            val name = item.name
            Row(Modifier.clip(CircleShape).background(ink.copy(alpha = .055f))
                .clickable(role = Role.Button) {
                    if (s.current()) s.host.skills.library.setAttached(item.id, false)
                }.padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                SkillIcon(item.icon, name, Modifier.size(18.dp))
                Text(name, Modifier.widthIn(max = 150.dp), color = ink, fontSize = 14.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Glyph("close", ink.copy(alpha = .65f), Modifier.size(15.dp).clearAndSetSemantics {
                    contentDescription = if (zh) "移除$name" else "Remove $name"
                })
            }
        }
    }
}
