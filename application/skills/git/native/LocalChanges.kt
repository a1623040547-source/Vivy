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
internal fun LocalChanges(host: Main, target: JSONObject, zh: Boolean, refreshKey: Int = 0) {
    fun t(en: String, cn: String) = if (zh) cn else en
    if(target.optString("root").isNotEmpty()) {
        SkillTitle(t("Local changes","本机改动"))
        SkillNote(t("Open the project root in Workspace to manage versions.",
            "请在工作空间切回工程根目录，再管理本机版本。"))
        return
    }
    val compose = remember(host) { host.skills.workspace.chatDraft() }
    var refresh by remember { mutableIntStateOf(0) }
    var local by remember { mutableStateOf<JSONObject?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(refresh, refreshKey) {
        failed = false
        local = withContext(host.workspace.asCoroutineDispatcher()) {
            runCatching { host.skills.workspace.localVersions() }.getOrNull()
        }
        failed = local?.optJSONArray("items") == null
    }
    val data = local
    val title = target.optString("projectName").ifBlank { data?.optString("project").orEmpty() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SkillTitle(listOf(title, target.optString("distinguish")).filter { it.isNotBlank() }.joinToString(" · "))
        if (data != null && !failed) {
            val edition = if (data.has("build")) t("Running build ", "运行版本 ") + data.getLong("build")
                else t("Saved project", "项目已保存")
            SkillNote(if (data.optBoolean("draft")) edition + t(" · Draft changes", " · 有草稿") else edition)
        }
    }
    if (failed) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Local history unavailable", "无法读取本机记录"), Modifier.weight(1f))
            TextButton({ refresh++ }) { Text(t("Retry", "重试")) }
        }
        return
    }
    if (data == null) {
        SkillNote(t("Reading local history…", "正在读取本机记录…"))
        return
    }
    val items = data.getJSONArray("items")
    Column(Modifier.fillMaxWidth()) {
        Text(t("Local changes", "本机改动"), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        if (items.length() == 0) {
            Spacer(Modifier.height(6.dp))
            SkillNote(t("No changes saved separately yet.",
                "还没有单独保存的改动。"))
        }
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            if (i > 0) HorizontalDivider()
            key(item) { ChangeRow(item, data.has("build"), data.optBoolean("draft"), zh, compose) }
        }
        TextButton({
            compose(t("Review the current project's changes and suggest how to save them separately. Show me the grouping first.",
                "请梳理当前项目的改动，建议哪些可以分开保存，先让我看看分组。"))
        }, Modifier.fillMaxWidth().heightIn(min = 48.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            val ink = MaterialTheme.colorScheme.onSurface
            Glyph("layers", ink, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(t("Draft a request to organize changes", "起草整理改动的请求"), Modifier.weight(1f), color = ink,
                style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun ChangeRow(item: JSONObject, hostProject: Boolean, draft: Boolean, zh: Boolean,
                      compose: (String) -> Unit) {
    fun t(en: String, cn: String) = if (zh) cn else en
    val name = item.getString("name")
    val latest = item.getString("version")
    val activeVersion = item.optString("activeVersion").ifBlank { if (item.optBoolean("active")) latest else "" }
    val workingVersion = if (!draft) activeVersion else item.optString("workingVersion")
        .ifBlank { if (item.optBoolean("working")) latest else "" }
    val active = activeVersion.isNotEmpty()
    val included = workingVersion.isNotEmpty()
    val version = workingVersion.ifBlank { latest }
    val state = when {
        included && !active -> t("Added in draft", "草稿已加入")
        !included && active -> t("Removed in draft", "草稿已撤回")
        activeVersion != workingVersion -> t("In draft", "草稿中")
        active && hostProject -> t("In use", "使用中")
        active -> t("In project", "已加入项目")
        else -> t("Not included", "未加入")
    }
    val history = item.optInt("history")
    var expanded by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Box {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button,
            onClickLabel = t("Choose a change to discuss", "选择要在会话中处理的改动")) { expanded = true }
            .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                val count = if (history > 1) t(" · $history versions", " · 共 ${history} 版") else ""
                val editions = when {
                    active && !included -> "$activeVersion · $state"
                    active && activeVersion != workingVersion -> t("Current $activeVersion · Draft $workingVersion",
                        "当前 $activeVersion · 草稿 $workingVersion")
                    else -> "$state · $version"
                }
                Text(editions + count, style = MaterialTheme.typography.bodyMedium, color = muted)
            }
            Glyph("arrow", muted, Modifier.size(20.dp).disclosureRotation(expanded))
        }
        AnchoredMenu(expanded, { expanded = false }, Modifier.widthIn(min = 200.dp, max = 304.dp)) {
            Text(t("Draft a request in chat", "填入会话草稿"), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = muted)
            val subject = JSONObject.quote(name)
            fun request(en: String, cn: String) {
                expanded = false
                compose(t("$en Keep other changes intact. Ask before installing.",
                    "$cn 保留其他改动，安装前先问我。"))
            }
            DropdownMenuItem(text = { Text(if (included) t("Revert this change", "撤回此改动") else t("Apply $version", "加入 $version")) },
                onClick = {
                    val edition = JSONObject.quote(version)
                    if (included) request("Revert only $subject ($edition) in this project.", "请在当前项目中撤回 $subject（$edition）。")
                    else request("Apply $subject ($edition) to this project.", "请在当前项目中加入 $subject（$edition）。")
                })
            DropdownMenuItem(text = { Text(t("Discuss an update", "讨论如何更新")) }, onClick = {
                request("Review $subject against this project's latest changes and suggest an update.",
                    "请对照当前项目的最新改动，为 $subject 提出更新方案。")
            })
            item.optJSONArray("versions")?.let { versions ->
                for (i in 0 until versions.length()) {
                    val other = versions.getString(i)
                    if (other == version) continue
                    DropdownMenuItem(text = { Text(t("Use $other", "改用 $other")) }, onClick = {
                        val edition = JSONObject.quote(other)
                        request("Use version $edition of $subject in this project.", "请在当前项目中使用 $subject 的 $edition 版本。")
                    })
                }
            }
        }
    }
}
