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
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun LocalChanges(host: Main, target: JSONObject, zh: Boolean) {
    fun t(en: String, cn: String) = if (zh) cn else en
    val colors=MaterialTheme.colorScheme
    val title=listOf(target.optString("projectName"),target.optString("distinguish")).filter{it.isNotBlank()}.joinToString(" · ")
    Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp)){
        SkillIcon(host.skills.artwork("git","icon"),"Git",Modifier.size(24.dp))
        Column(Modifier.weight(1f)){
            Text(title,fontSize=18.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold)
            Text(if(target.optString("path")==WorkspacePath.HOST)t("Running build ","运行版本 ")+host.skills.installedBuild
                else t("Current project","当前工程"),color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
        }
    }
    if(target.optString("root").isNotEmpty()) {
        SkillNote(t("Open the project root in Workspace to manage versions.",
            "请在工作空间切回工程根目录，再管理本机版本。"))
        return
    }
    Disclosure(t("Changes and versions","改动与版本")) { LocalHistoryRows(host,target,zh) }
}

@Composable private fun LocalHistoryRows(host:Main,target:JSONObject,zh:Boolean){
    fun t(en:String,cn:String)=if(zh)cn else en
    val compose = remember(host) { host.skills.workspace.chatDraft() }
    var refresh by remember { mutableIntStateOf(0) }
    var local by remember { mutableStateOf<JSONObject?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(refresh) {
        failed = false
        local = withContext(host.workspace.asCoroutineDispatcher()) {
            runCatching { host.skills.workspace.localVersions() }.getOrNull()
        }
        failed = local?.optJSONArray("items") == null
    }
    val data = local
    if (failed) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Local history unavailable", "无法读取本机记录"), Modifier.weight(1f))
            TextButton({ refresh++ }) { Text(t("Retry", "重试")) }
        }
        return
    }
    if (data == null) {
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(10.dp)){
            CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp,color=MaterialTheme.colorScheme.onSurface)
            SkillNote(t("Checking local versions…","正在核对本机版本…"))
        }
        return
    }
    val items = data.getJSONArray("items")
    Column(Modifier.fillMaxWidth()) {
        if(data.optBoolean("draft"))SkillNote(t("Draft differs from the installed app.","草稿与当前安装的版本不同。"))
        if (items.length() == 0) {
            Spacer(Modifier.height(6.dp))
            SkillNote(t("No changes saved separately yet.",
                "还没有单独保存的改动。"))
        }
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            if (i > 0) HorizontalDivider()
            key(item) { ChangeRow(item, data.has("build"), data.optBoolean("draft"), zh, compose) { version ->
                host.pages.open(t("Changed files","变更文件")) {
                    SavedChanges(host,target,item,version,zh)
                }
            } }
        }
        TextButton({
            compose(t("Review the current project's changes and suggest how to save them separately. Show me the grouping first.",
                "请梳理当前项目的改动，建议哪些可以分开保存，先让我看看分组。"))
        }, Modifier.fillMaxWidth().heightIn(min = 48.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            val ink = MaterialTheme.colorScheme.onSurface
            Glyph("layers", ink, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(t("Organize changes in chat", "在会话中整理改动"), Modifier.weight(1f), color = ink,
                style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun ChangeRow(item: JSONObject, hostProject: Boolean, draft: Boolean, zh: Boolean,
                      compose: (String) -> Unit, preview: (String) -> Unit) {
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
            DropdownMenuItem(text = { Text(t("View changed files","查看变更文件")) }, onClick = {
                expanded = false
                preview(workingVersion.ifBlank { activeVersion.ifBlank { latest } })
            })
            HorizontalDivider()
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

@Composable private fun SavedChanges(host:Main,target:JSONObject,item:JSONObject,initial:String,zh:Boolean) {
    fun t(en:String,cn:String)=if(zh)cn else en
    val project=target.getString("id")
    val name=item.getString("name")
    val versions=item.getJSONArray("versions")
    var version by remember { mutableStateOf(initial) }
    var menu by remember { mutableStateOf(false) }
    val colors=MaterialTheme.colorScheme
    val scope=skillTarget(host) ?: return
    if(scope.optBoolean("unavailable") || scope.optString("id")!=project || scope.optString("root").isNotEmpty()) {
        SkillNote(t("Project changed. Reopen Git.","工程已切换，请重新打开 Git。"))
        return
    }
    val title=listOf(target.optString("projectName"),target.optString("distinguish")).filter{it.isNotBlank()}.joinToString(" · ")
    Text(title,color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
        if(versions.length()==1) Text(version)
        else Box(Modifier.weight(1f),contentAlignment=Alignment.CenterEnd) {
            TextButton({ menu=true }) {
                Text(version,Modifier.weight(1f,fill=false))
                Glyph("arrow",colors.onSurface,Modifier.size(20.dp).disclosureRotation(menu))
            }
            AnchoredMenu(menu,{menu=false},Modifier.widthIn(min=160.dp,max=304.dp)) {
                for(i in versions.length()-1 downTo 0) {
                    val label=versions.getString(i)
                    DropdownMenuItem(text={ Text(label) },onClick={ version=label;menu=false })
                }
            }
        }
    }
    var offset by remember(version) { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    val result by key(version,offset,scope,retry) {
        produceState<Result<JSONObject>?>(null) {
            value=withContext(host.workspace.asCoroutineDispatcher()) {
                runCatching { host.skills.workspace.savedChanges(project,name,version,offset) }
            }
        }
    }
    val page=result?.getOrNull()
    if(page==null) {
        if(result==null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            SkillNote(t("Saved files unavailable.","暂时无法读取版本记录。"))
            TextButton({retry++}) { Text(t("Retry","重试")) }
        }
        return
    }
    val rows=page.getJSONArray("changes")
    val total=page.getInt("total")
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(if(total==0)t("No changed files","无变更文件") else "${offset+1}–${offset+rows.length()} / $total",
            Modifier.weight(1f),color=colors.onSurfaceVariant)
        if(offset>0) TextButton({offset=(offset-16).coerceAtLeast(0)}) { Text(t("Previous","上一页")) }
        if(page.has("nextOffset")) TextButton({offset=page.getInt("nextOffset")}) { Text(t("Next","下一页")) }
    }
    for(i in 0 until rows.length()) {
        val file=rows.getJSONObject(i)
        val status=when(file.getString("change")) {
            "added" -> t("Added","新增")
            "deleted" -> t("Deleted","删除")
            else -> t("Modified","修改")
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(vertical=12.dp)) {
            Text(file.getString("path"),style=MaterialTheme.typography.bodyLarge)
            Text(status+if(file.getBoolean("binary"))t(" · Binary"," · 二进制") else "",
                style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
        }
    }
}
