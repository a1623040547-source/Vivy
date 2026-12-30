package app.vivy.android

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class CreatorModule : SkillModule, SkillPages {
    override val id = "skill_creator"
    override val actions = setOf("routine","save_routine","run_routine","search_public", "discover", "inspect_skill", "stage_skill", "install_data", "install_device")
    override fun onResult(host: Main, code: Int, result: Int)=host.skills.deviceInstall.returned(code,result)
    override fun execute(guide: SkillGuide, request: JSONObject) {
        when(request.getString("action")){
            "routine","save_routine","run_routine" -> guide.routine(request)
            else -> guide.repositorySkill(request,guide.host.skills.deviceInstall)
        }
    }
    override val routes = setOf("workshop","import_skill","routines")
    override fun ownsScroll(route: String) = route == "import_skill"
    @Composable override fun Page(host: Main, route: String, zh: Boolean, open: (String) -> Unit) {
        fun t(en: String, cn: String) = if (zh) cn else en
        if (route == "routines") {
            RoutineShelf(host,zh)
            return
        }
        if (route == "import_skill") {
            ImportPage(host, zh)
            return
        }
        val colors = MaterialTheme.colorScheme
        SkillTitle(t("Reuse a workflow", "复用常用步骤"))
        SkillNote(t("A Routine saves steps in your project. A Skill adds a capability to Vivy.",
            "Routine 把步骤保存在工程里。技能为 Vivy 增加新能力。"))
        Column(Modifier.fillMaxWidth().background(colors.surfaceVariant, MaterialTheme.shapes.large)
            .padding(18.dp)) {
            Text(t("Routine example · Release notes","Routine 示例 · 整理更新说明"),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(16.dp))
            Step(host, "git-branch", t("Compare releases","对照上次发布"), t("Find what changed","找出本次改动"))
            Step(host, "list-checks", t("Group by use case","按使用场景归类"), t("Keep changes people will notice","保留用户能感受到的变化"))
            Step(host, "file-text", t("Draft the release notes","生成更新说明草稿"), "")
        }
        Button({ host.skills.composeInChat() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(t("Describe your goal in chat", "在会话中描述需求"))
        }
        HorizontalDivider()
        SourceLink(t("Routines","工作流程"), t("Review code and manage access","查看源码与管理授权"),
            icon = "file-text", onClick = { open("routines") })
        SourceLink(t("Installed skills and sources", "已安装技能与来源"),
            icon = "skills", onClick = { open("import_skill") })
    }

    @Composable private fun Step(host: Main, icon: String, label: String, note: String) {
        val colors = MaterialTheme.colorScheme
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).background(colors.surface, CircleShape), contentAlignment = Alignment.Center) {
                SkillIcon(host.skills.artwork(id, icon), label, Modifier.size(19.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, fontWeight = FontWeight.Medium)
                if (note.isNotEmpty()) SkillNote(note)
            }
        }
        if (note.isNotEmpty()) Spacer(Modifier.padding(start = 17.dp, top = 4.dp, bottom = 4.dp)
            .width(1.dp).height(12.dp).background(colors.outlineVariant))
    }
}

@Composable internal fun SourceLink(label: String, note: String = "", icon: String? = null,
                                    enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 52.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) Glyph(icon, colors.onSurface, Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (note.isNotEmpty()) SkillNote(note)
        }
        if (enabled) Glyph("arrow", colors.onSurfaceVariant, Modifier.size(20.dp).rotate(if (rtl) 90f else -90f))
    }
}
