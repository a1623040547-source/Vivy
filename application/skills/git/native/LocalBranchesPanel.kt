package app.vivy.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun LocalBranchesPanel(
    host: Main,
    zh: Boolean,
    refreshKey: Int,
    changed: () -> Unit,
    execute: (JSONObject, (JSONObject) -> Unit) -> Unit
) {
    fun t(en: String, cn: String) = if (zh) cn else en
    var refresh by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<JSONObject?>(null) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("draft") }
    var version by remember { mutableStateOf("") }
    var switchNow by remember { mutableStateOf(true) }
    LaunchedEffect(refresh, refreshKey) {
        failed = false
        val pageBusy = host.skills.workspace.branchPageBusy()
        val next = withContext(host.workspace.asCoroutineDispatcher()) {
            runCatching { host.skills.workspace.localBranches(pageBusy) }.getOrNull()
        }
        data = next
        failed = next == null
    }
    fun run(request: JSONObject, success: (() -> Unit)? = null) {
        if (busy) return
        busy = true
        result = null
        execute(request) { receipt ->
            busy = false
            result = receipt
            if (receipt.optBoolean("ok")) {
                refresh++
                changed()
                success?.invoke()
            }
        }
    }
    val current = data
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SkillTitle(t("Local branches", "本地分支"))
        if (failed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("Local branches unavailable", "无法读取本地分支"), Modifier.weight(1f))
                TextButton({ refresh++ }) { Text(t("Retry", "重试")) }
            }
            return@Column
        }
        if (current == null) {
            SkillNote(t("Reading local branches…", "正在读取本地分支…"))
            return@Column
        }
        if (!current.optBoolean("supported")) {
            SkillNote(t("Open the Vivy project root to switch local branches.",
                "请切换到 Vivy 工程根目录，再切换本地分支。"))
            return@Column
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val branch = current.optString("name")
        val label = current.optString("displayName").ifBlank { branch }
        val dirty = current.optBoolean("dirty")
        val writable = current.optBoolean("writable") && !busy
        val status = if (branch.isEmpty()) t("Active version", "当前生效版本")
            else if (dirty) t("$label · Unsaved changes", "$label · 有未保存改动")
            else t("$label · Saved", "$label · 已保存")
        SkillNote(status)
        if (branch.isNotEmpty() && dirty) {
            OutlinedButton({
                run(JSONObject().put("action", "save_branch").put("name", branch))
            }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = writable) {
                Text(t("Save current branch", "保存当前分支"))
            }
        }
        if (creating) {
            OutlinedTextField(
                name,
                { name = it; result = null },
                Modifier.fillMaxWidth(),
                enabled = !busy,
                singleLine = true,
                label = { Text(t("Branch name", "分支名")) },
                placeholder = { Text(t("feat/theme", "feat/theme")) }
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((key, label) in listOf(
                    "draft" to t("Draft", "草稿"),
                    "installed" to t("Installed", "已安装"),
                    "history" to t("History", "历史")
                )) {
                    TextButton({
                        source = key
                        result = null
                    }, Modifier.weight(1f), enabled = !busy) {
                        Text(
                            label,
                            fontWeight = if (source == key) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (source == key) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (source == "history") {
                OutlinedTextField(
                    version,
                    { version = it.filter(Char::isDigit); result = null },
                    Modifier.fillMaxWidth(),
                    enabled = !busy,
                    singleLine = true,
                    label = { Text(t("Version", "版本号")) }
                )
            }
            OutlinedTextField(
                message,
                { message = it; result = null },
                Modifier.fillMaxWidth(),
                enabled = !busy,
                singleLine = true,
                label = { Text(t("Message", "说明")) }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(switchNow, { switchNow = it }, enabled = !busy)
                Text(t("Switch after creating", "创建后切换"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({
                    creating = false
                    result = null
                }, Modifier.weight(1f), enabled = !busy) {
                    Text(t("Cancel", "取消"))
                }
                Button({
                    val request = JSONObject().put("action", "create_branch")
                        .put("name", name).put("source", source)
                        .put("message", message).put("switch", switchNow)
                    if (source == "history") request.put("version", version)
                    run(request) {
                        creating = false
                        name = ""
                        message = ""
                        version = ""
                    }
                }, Modifier.weight(1f), enabled = writable && name.isNotBlank() &&
                    (source != "history" || version.isNotBlank())) {
                    Text(t("Create branch", "创建分支"))
                }
            }
        } else {
            OutlinedButton({
                creating = true
                result = null
            }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = writable) {
                Text(t("New branch", "新建分支"))
            }
        }
        result?.takeIf { !it.optBoolean("ok") }?.let { receipt ->
            val code = receipt.optString("code")
            val detail = when (code) {
                "conflict" -> t("Save the current branch or draft before switching.",
                    "当前分支或草稿有未保存改动，请先保存。")
                "busy" -> t("Finish the current task or preview first.",
                    "请先完成当前任务或预览。")
                "denied" -> t("Full access is required for local branches.",
                    "管理本地分支需要完全访问。")
                "stale" -> t("The workspace changed. Reopen Git.", "项目或草稿已变化，请重新打开 Git 管理。")
                "not_found" -> t("Branch not found.", "未找到这个分支。")
                "invalid" -> t("Use letters, numbers, _, - and / in the branch name.",
                    "分支名只能包含字母、数字、下划线、连字符和斜杠。")
                "too_large" -> t("This branch exceeds the workspace limit.", "该分支超过工作区上限。")
                "unavailable" -> t("Local Git is unavailable. Try again.", "本地 Git 暂不可用，请重试。")
                else -> t("Branch action failed.", "分支操作失败。")
            }
            Text(detail, color = MaterialTheme.colorScheme.error)
        }
        val items = current.optJSONArray("items") ?: return@Column
        Column(Modifier.fillMaxWidth()) {
            Text(t("Switch branch", "切换分支"), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            if (items.length() == 0) {
                Spacer(Modifier.height(6.dp))
                SkillNote(t("No local branches yet.", "还没有保存的本地分支。"))
            }
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                if (i > 0) HorizontalDivider()
                val selected = item.getBoolean("current")
                val branchName = item.getString("name")
                val branchLabel = item.optString("displayName").ifBlank { branchName }
                val revision = item.optString("revision").take(7)
                val summary = item.optString("message")
                Row(
                    Modifier.fillMaxWidth().clickable(
                        enabled = writable && !selected,
                        role = Role.Button
                    ) {
                        run(JSONObject().put("action", "switch_branch").put("name", branchName))
                    }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(branchLabel, style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium)
                        Text(
                            listOf(revision, summary).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        if (selected) t("Current", "当前") else t("Switch", "切换"),
                        color = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
