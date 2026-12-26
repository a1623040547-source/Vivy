package app.vivy.android

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import org.json.JSONObject

internal class CreatorModule : SkillModule, SkillPages {
    override val id = "skill_creator"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("workshop", "inventory")

    @Composable override fun Home(host: Main, item: InstalledSkill, zh: Boolean, open: (String) -> Unit) {
        TextButton({ open("workshop") }) { Text(if (zh) "开发指南" else "Development guide") }
        TextButton({ open("inventory") }) { Text(if (zh) "已安装的技能" else "Installed Skills") }
    }

    @Composable override fun Page(host: Main, route: String, zh: Boolean, hasDraft: Boolean, startChat: () -> Unit, open: (String) -> Unit) {
        val installed = host.skills.library.installed()
        fun t(en: String, cn: String) = if (zh) cn else en
        if (route == "inventory") {
            Text(t("Installed Skills", "已安装的技能"), style = MaterialTheme.typography.titleLarge)
            Column {
                for (item in installed.sortedBy { it.name }) {
                    var expanded by remember(item.id) { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }
                        .animateContentSize().padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SkillIcon(item.icon, item.name, Modifier.size(22.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontWeight = FontWeight.Medium)
                            if (expanded) Text(item.description, Modifier.padding(top = 8.dp))
                        }
                        Text(item.version, style = MaterialTheme.typography.bodySmall)
                        Text(if (expanded) "−" else "+")
                    }
                    HorizontalDivider()
                }
            }
            return
        }
        Text(t("Turn a routine into a skill", "把常做的事变成技能"),
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(t("Start with the input you have and the result you want.", "从手头有什么、想得到什么结果说起。"),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.fillMaxWidth().background(Color(0xfffaf3e7),MaterialTheme.shapes.large).padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Text(t("Example  /  Weekly journal","示例  /  工作周记"),color=Color(0xff854d20),style=MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                for (journal in listOf(false,true)) {
                    if (journal) Text("→",Modifier.padding(horizontal=8.dp))
                    Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.size(68.dp,60.dp),contentAlignment=Alignment.Center) {
                            if(journal) Column(Modifier.size(48.dp,54.dp).background(Color(0xff894e20),MaterialTheme.shapes.small).padding(10.dp),
                                verticalArrangement=Arrangement.SpaceEvenly) {
                                for(fraction in listOf(1f,.7f,.9f)) Box(Modifier.fillMaxWidth(fraction).height(2.dp).background(Color.White))
                            } else for(i in 0..2) Box(Modifier.offset((i*7-7).dp,(i*6-6).dp).size(42.dp,36.dp)
                                .background(listOf(Color(0xffb47840),Color(0xffe5b677),Color.White)[i],MaterialTheme.shapes.small))
                        }
                        Text(if(journal)t("Dated entries","每日记录") else t("Passages","片段"),fontWeight=FontWeight.Medium)
                    }
                }
            }
            Text(t("Group selections by day and keep links to the originals.","按天整理选中的片段，保留原文链接。"))
        }

        Button(startChat, Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = MaterialTheme.shapes.large, colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.onSurface,
                contentColor = MaterialTheme.colorScheme.surface)) {
            Text(if (!hasDraft) t("Start in chat", "在聊天里开始") else t("Continue with my draft", "用当前草稿继续"))
        }
        Row(Modifier.fillMaxWidth().clickable { open("inventory") }.heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(t("Installed Skills", "已安装的技能"), Modifier.weight(1f))
            for (entry in installed.take(3)) SkillIcon(entry.icon,entry.name,Modifier.padding(end=6.dp).size(20.dp))
            Text(installed.size.toString() + "  ›")
        }
        HorizontalDivider()
        var show by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().animateContentSize()) {
            Row(Modifier.fillMaxWidth().clickable { show = !show }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(t("Development guide", "开发指南"), Modifier.weight(1f))
                Text(if (show) "−" else "+")
            }
            if (show) Text(t("Choose a workspace and check existing skills first. Keep source, tests and versions together. Verify the result with your own examples. Android asks before installing an update.",
                "先在工作区查看已有技能能否复用或组合。把源码、测试和版本放在一起，使用实际样例验证结果。需要更新应用时由 Android 确认安装。"))
        }
    }
}
