package app.vivy.android

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class CreatorModule : SkillModule, SkillPages {
    override val id = "skill_creator"
    override val actions = setOf("routine","save_routine","run_routine","search_public", "discover", "inspect_skill", "stage_skill", "install_data", "install_device")
    private val route=DeviceInstallRoute()
    override fun onResult(host: Main, code: Int, result: Int)=route.returned(code)
    override fun execute(guide: SkillGuide, request: JSONObject) {
        when(request.getString("action")){
            "routine","save_routine","run_routine" -> guide.routine(request)
            else -> guide.repositorySkill(request,route)
        }
    }
    override val routes = setOf("workshop","import_skill")
    override fun ownsScroll(route: String) = route == "import_skill"
    @Composable override fun Page(host: Main, route: String, zh: Boolean, open: (String) -> Unit) {
        fun t(en: String, cn: String) = if (zh) cn else en
        if (route == "import_skill") {
            ImportPage(host, zh)
            return
        }
        SkillTitle(t("Turn routine steps into a skill", "把常用步骤做成技能"))
        SkillNote(t("Keep repeated instructions in the project. Next time, just describe the goal.",
            "把反复交代的步骤留在工程里。下次只说目标，助手就能按约定处理。"))
        Button({ host.skills.composeInChat() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(t("Discuss in chat", "在会话中描述需求"))
        }
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.large)
            .padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(t("Example · Release notes","示例 · 发布前整理变更"),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            Step(host, "git-branch", t("Compare with the last release","对照上次发布"), t("Find what changed","找出本次改动"))
            Step(host, "list-checks", t("Group by use case","按使用场景归类"), t("Keep user-visible changes","保留用户能感受到的变化"))
            Step(host, "file-text", t("Draft the release notes","生成更新说明草稿"), "")
        }
        OutlinedButton({ open("import_skill") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(t("Installed skills and sources", "已安装技能与来源"))
        }
    }

    @Composable private fun Step(host: Main, icon: String, label: String, note: String) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SkillIcon(host.skills.artwork(id, icon), label, Modifier.size(22.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label, fontWeight = FontWeight.SemiBold)
                if (note.isNotEmpty()) SkillNote(note)
            }
        }
    }
}
