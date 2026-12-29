package app.vivy.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SkillOptions(host: Main, item: InstalledSkill, zh: Boolean, canDevelop: Boolean, develop: () -> Unit) {
    fun t(en: String, cn: String) = if (zh) cn else en
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.padding(end=10.dp)) {
        IconButton({ expanded = true }, Modifier.semantics {
            contentDescription = t("Skill options", "技能选项")
        }) {
            val ink = MaterialTheme.colorScheme.onSurface
            androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
                for (x in listOf(.2f,.5f,.8f)) drawCircle(ink, size.width / 14, center.copy(x = x * size.width))
            }
        }
        AnchoredMenu(expanded, { expanded = false }) {
            if (canDevelop && !item.portable) DropdownMenuItem(text = {
                Column {
                    Text(t("Develop this skill","开发此技能"), fontWeight = FontWeight.Medium)
                    Text(t("Open source workspace for ${item.name}", "打开「${item.name}」源码工作区"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }, onClick = { expanded = false; develop() })
            val module = host.skills.module(item.id) as? AccountService
            module?.disconnectLabel(host, zh)?.let { label ->
                HorizontalDivider()
                DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; module.disconnect(host) })
            }
        }
    }
}

@Composable
internal fun SkillDetail(item: InstalledSkill, ink: Color, zh: Boolean) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    fun t(en: String, cn: String) = if (zh) cn else en
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (item.icon != null) SkillIcon(item.icon, item.name, Modifier.size(34.dp))
            if (item.description.isNotBlank()) Text(item.description, color = ink, modifier = Modifier.weight(1f))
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
    }
}
