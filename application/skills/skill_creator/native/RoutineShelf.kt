package app.vivy.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable internal fun RoutineShelf(host:Main,zh:Boolean) {
    fun t(en:String,cn:String)=if(zh) cn else en
    var owners by remember { mutableStateOf(emptyMap<String, String>()) }
    var owner by remember { mutableStateOf("") }
    var offset by remember { mutableIntStateOf(0) }
    var generation by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf("") }
    var all by remember { mutableStateOf(false) }
    var any by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var change by remember { mutableStateOf("") }
    val retry=t("The file or workspace changed, or access failed. Refresh and review the current version.",
        "文件或工作空间已改变，或访问失败。请刷新并核对当前版本。")
    LaunchedEffect(generation, zh) {
        val ids=runCatching { host.skills.workspace.routineOwners() }.getOrDefault(listOf("root"))
        val skills=host.skills.library.installed().associate { "skill/"+it.id to it.name }
        val target=if(ids.any { it.startsWith("/") }) host.skills.target() else null
        val names=ids.associateWith { id ->
            when {
                id=="root" -> t("Shared workspace","共享工作空间")
                id.startsWith("skill/") -> skills[id] ?: id.removePrefix("skill/")
                else -> listOfNotNull(target?.optString("projectName"),target?.optString("distinguish"))
                    .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { id }
            }
        }
        val counts=names.values.groupingBy { it.lowercase() }.eachCount()
        owners=names.mapValues { (id,name) ->
            if(counts[name.lowercase()]==1) name else "$name · ${id.removePrefix("skill/")}"
        }
        if(owner !in owners) {
            offset=0
            owner=ids.first()
        }
        any=withContext(Dispatchers.IO){ RoutineApprovals.hasAny(host) }
    }
    fun label(id:String)=owners[id] ?: id
    val page by produceState<Result<JSONObject>?>(null,owner,offset,generation) {
        value=null
        if(owner.isNotEmpty()) value=withContext(Dispatchers.IO) {
            runCatching { host.skills.workspace.inspectRoutine(owner,JSONObject().put("offset",offset)) }
        }
    }
    SkillTitle(t("Routines","工作流程"))
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Box(Modifier.weight(1f)) {
            val selector=t("Routine owner","工作流程归属")
            OutlinedButton({menu=true}, enabled=owner.isNotEmpty(),
                modifier=Modifier.heightIn(min=48.dp).semantics {
                    contentDescription=selector
                    stateDescription=label(owner)
                }) {
                Text(label(owner), Modifier.weight(1f,fill=false))
                Spacer(Modifier.width(8.dp))
                Glyph("arrow", MaterialTheme.colorScheme.onSurfaceVariant,
                    Modifier.size(18.dp).disclosureRotation(menu))
            }
            AnchoredMenu(menu,{menu=false},Modifier.widthIn(min=200.dp,max=304.dp).heightIn(max=320.dp)) {
                owners.forEach { (id,name) ->
                    DropdownMenuItem(text={Text(name)},
                        modifier=Modifier.semantics { this.selected=id==owner },
                        trailingIcon={ if(id==owner) Glyph("check",MaterialTheme.colorScheme.onSurface,Modifier.size(18.dp)) },
                        onClick={
                            menu=false
                            if(id!=owner) { offset=0; owner=id; message="" }
                        })
                }
            }
        }
        TextButton({offset=0;message="";generation++}){Text(t("Refresh","刷新"))}
    }
    if(message.isNotEmpty()) SkillNote(message)
    val data=page?.getOrNull()
    if(data==null) {
        if(page==null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else SkillNote(t("Workspace unavailable. Check folder access and refresh.","工作空间不可用，请检查文件夹权限并刷新。"))
    } else {
        val rows=data.getJSONArray("routines")
        if(rows.length()==0) SkillNote(t("No routines here yet. Describe a reusable task in chat.","这里暂无工作流程。可在会话里描述希望复用的任务。"))
        repeat(rows.length()) { i ->
            val row=rows.getJSONObject(i)
            val name=row.getString("name")
            val kind=when {
                row.optBoolean("invalid")->t("Invalid file","无效文件")
                row.optBoolean("recoveryOnly")->t("Backup · read only","备份 · 只读")
                row.has("jni")->"JNI · "+row.getString("jni")
                row.optBoolean("program")->"Java"
                row.optBoolean("script")->"Android shell"
                else->t("Instructions","指令")
            }
            val detail=row.optString("description").trim().take(100)
            SourceLink(name,if(detail.isEmpty()) kind else "$kind · $detail",
                enabled=!row.optBoolean("invalid")){selected=name}
        }
        Row {
            if(offset>0) TextButton({offset=(offset-12).coerceAtLeast(0)}){Text(t("Previous","上一页"))}
            if(data.has("next")) TextButton({offset=data.getInt("next")}){Text(t("Next","下一页"))}
        }
    }
    if(any) {
        HorizontalDivider()
        TextButton({all=true}){Text(t("Revoke all program approvals","撤销所有程序授权"))}
    }
    if(selected.isEmpty() && !all) return
    key(owner,selected,all) {
        var doc by remember { mutableStateOf<JSONObject?>(null) }
        var approved by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if(!all) withContext(Dispatchers.IO) {
                runCatching {
                    val d=host.skills.workspace.inspectRoutine(owner,JSONObject().put("name",selected))
                    val target=if(d.has("jni")) d.optString("installation") else d.optString("sourceDigest")
                    approved=target.isNotBlank() && RoutineApprovals.permits(host,owner,selected,d.getString("digest"),target)
                    doc=d
                }.onFailure { failed=true }
            }
        }
        val shown=doc
        val busy=change.isNotEmpty()
        fun close(){selected="";all=false}
        LaunchedEffect(change) {
            if(!busy) return@LaunchedEffect
            val action=change
            val ok=withContext(Dispatchers.IO) {
                runCatching {
                    when(action){
                        "all"->RoutineApprovals.revokeAll(host)
                        "revoke"->RoutineApprovals.revoke(host,owner,selected)
                        else->RoutineApprovals.approve(host,owner,checkNotNull(shown))
                    }
                }.isSuccess
            }
            message=if(!ok) retry else if(action=="approve") t("Version approved","已授权当前版本") else t("Approval revoked","授权已撤销")
            change="";close();generation++
        }
        AlertDialog(onDismissRequest={if(!busy)close()},title={Text(if(all)t("Revoke all program approvals?","撤销全部程序授权？") else selected)},
            text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    when {
                        all->Text(t("Future runs across all projects will need approval again. Files stay in place.","所有工程未来运行程序 时需要重新授权。文件将保留。"))
                        failed->Text(retry)
                        shown==null->LinearProgressIndicator()
                        else->{
                            Text(label(owner)+" · "+shown.getString("digest").take(12),style=MaterialTheme.typography.labelMedium)
                            if(shown.optBoolean("recoveryOnly")) Text(t(
                                "Backup only. Ask in chat to restore this version before using it.",
                                "仅有备份。可在会话中请求恢复此版本后再使用。"))
                            else if(shown.has("jni")){
                                Text(shown.getString("jni"),fontFamily=FontFamily.Monospace)
                                if(!shown.has("installation")) Text(t("This device provider is missing, unbound or on another version.","设备扩展未安装、未绑定或版本不符。"))
                                else {
                                    Text(shown.getString("providerPackage"))
                                    Text(if(approved)t("Approved for isolated execution","已授权隔离执行")
                                        else t("Allow the agent to send input to this installed version’s isolated service.","允许 Agent 向此已安装版本的隔离服务发送输入。"))
                                }
                            }
                            else if(shown.has("java")) Text(if(approved)t("Approved for isolated execution","已授权隔离执行")
                                else t("Allow the agent to run this exact Java version in isolation with the input it supplies.","允许 Agent 提供输入并隔离运行此版本的 Java 代码。"))
                            Text(shown.optString("prompt"))
                            if(shown.has("java") || shown.has("android"))
                                Text(shown.optString("java",shown.optString("android")).replace(Regex("[\\p{Cf}\\p{Cc}&&[^\\n\\r\\t]]")) { "\\u%04x".format(it.value.first().code) },fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton={
                if(all || (shown!=null && (shown.has("java") || shown.has("installation")) && !shown.optBoolean("recoveryOnly")))
                    Button({change=if(all)"all" else if(approved)"revoke" else "approve"},enabled=!busy){
                        Text(if(all||approved)t("Revoke","撤销") else t("Approve version","授权此版本"))
                    }
            },dismissButton={TextButton({close()},enabled=!busy){Text(t("Close","关闭"))}})
    }
}
