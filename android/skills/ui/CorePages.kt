package app.vivy.android

import androidx.compose.runtime.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import androidx.compose.material3.*
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only compiled modules supply pages. Route IDs are local to their installed binding. */
internal interface SkillPages {
    val routes:Set<String>
    @Composable fun Home(host:Main,item:InstalledSkill, zh:Boolean, open:(String)->Unit)
    @Composable fun Page(host:Main, route:String, zh:Boolean,hasDraft: Boolean, startChat: () -> Unit, open:(String)->Unit)
}

internal object CorePages:SkillPages {
    @Composable fun Workspace(host: Main, zh: Boolean) {
        val revision = host.space.observe()
        val path = remember(revision, host.thread) { runCatching { host.space.target().getString("path") }.getOrNull() }
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (zh) "当前工作区" else "Current workspace", style = MaterialTheme.typography.labelLarge)
            Text(path ?: if (zh) "目录不可用" else "Folder unavailable", style = MaterialTheme.typography.headlineMedium)
            Text("Build " + host.versions.code, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    private val members=mapOf("mobile_design" to setOf("interaction","review"),"agent" to setOf("agent"), "environment" to setOf("environment"),
        "build" to setOf("build"), "observability" to setOf("observability","metrics","evaluation"))
    override val routes=members.values.flatten().toSet()
    fun supports(id:String,route:String)=members[id]?.contains(route)==true
    private fun title(key:String,zh:Boolean)=when(key) {
        "interaction" -> if(zh)"交互示例" else "Interaction example"
        "review" -> if(zh)"如何评估" else "Review a change"
        "agent" -> if(zh)"Agent 与会话" else "Agent and session"
        "environment" -> if(zh)"工作区" else "Workspace"
        "build" -> if(zh)"构建与更新" else "Build and update"
        "metrics" -> if(zh)"会话指标" else "Session metrics"
        "evaluation" -> if(zh)"目标证据" else "Goal evidence"
        else -> if(zh)"事件与诊断" else "Events and diagnostics"
    }
    @Composable override fun Home(host:Main,item:InstalledSkill,zh:Boolean,open:(String)->Unit) {
        for(route in item.pages.filter {supports(item.id,it)})TextButton({open(route)}) { Text(title(route,zh)) }
    }
    @Composable override fun Page(host:Main,route:String,zh:Boolean,hasDraft: Boolean, startChat: () -> Unit, open:(String)->Unit) {
        if (route == "observability") {
            Row {
                for (key in listOf("metrics", "evaluation")) TextButton({ open(key) }) { Text(title(key, zh)) }
            }
        }
        if (route == "interaction") TextButton({ open("review") }) { Text(title("review", zh)) }
        if (route !in setOf("build", "environment", "agent")) Text(title(route,zh),style=MaterialTheme.typography.titleLarge)
        if(route=="interaction") {
            var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            Text(if(zh)"在原位置展开信息，保留正在浏览的上下文。" else "Reveal details in place while keeping the current context.")
            OutlinedCard(onClick={expanded=!expanded},modifier=Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(if(expanded) (if(zh)"收起详情" else "Hide details") else (if(zh)"展开详情" else "Show details"))
                    if(expanded) Text(if(zh)"试试在展开途中再次轻触。确认内容能自然收回，系统减少动效时也能读懂状态。" else "Tap again during expansion. Check reversibility and clarity with motion disabled.")
                }
            }
            return
        }
        if(route=="review") {
            Text(if(zh)"先记录用户想完成的操作。用同一设备和负载比较修改前后，检查小屏、大字、读屏、键盘和返回取消。" else "Compare the same task and load. Check small screens, large text, screen reader, keyboard and back cancellation.")
            Text(if(zh)"用截图比较层级和可读性，用录屏检查动效，用帧跟踪测量卡顿和输入延迟。可观测性页面提供任务事件与耗时，无法替代渲染测量和用户反馈。" else "Compare hierarchy in screenshots, motion in recordings and latency in frame traces. Observability provides task timing. Check rendering and user feedback separately.")
            return
        }
        val log=remember(host.thread){SessionLog.of(host)}
        if(route in setOf("metrics","observability","evaluation")) {
            var aggregate by remember { mutableStateOf(false) }
            var cursor by remember { mutableLongStateOf(0L) }
            var errorOnly by remember { mutableStateOf(false) }
            var page by remember { mutableStateOf<JSONObject?>(null) }
            LaunchedEffect(log,route,cursor,errorOnly,aggregate) {
                page=null
                val request=JSONObject().put("metrics",route!="observability").put("after",cursor).put("limit",16)
                if(errorOnly)request.put("status","error")
                page=withContext(Dispatchers.IO){runCatching {if(aggregate)log.appMetrics() else log.query(request,null)}.getOrNull()?:JSONObject().put("error",true)}
            }
            if (route == "observability") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (errors in listOf(false, true)) {
                        FilterChip(colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onSurface,
                            selectedLabelColor = MaterialTheme.colorScheme.surface), selected = errorOnly == errors, onClick = { cursor = 0; errorOnly = errors },
                            label = { Text(if (errors) (if (zh) "错误" else "Errors") else (if (zh) "全部" else "All")) })
                    }
                }
            } else TextButton({ aggregate = !aggregate }) {
                Text(if (aggregate) (if (zh) "查看当前会话" else "Show current session") else (if (zh) "查看应用汇总" else "Show application totals"))
            }
            val data = page
            if (data == null) {
                LinearProgressIndicator()
                return
            }
            if (data.has("error")) {
                Text(if (zh) "暂无可用记录" else "Records unavailable")
                return
            }
            if (route == "observability") {
                val rows = data.getJSONArray("rows")
                if (rows.length() == 0) Text(if (errorOnly) (if (zh) "没有错误记录" else "No errors recorded")
                    else (if (zh) "本次会话暂无记录" else "No events in this session yet"))
                Column {
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        val seq = row.getLong("seq")
                        var expanded by remember(seq) { mutableStateOf(false) }
                        HorizontalDivider()
                        Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 14.dp)) {
                            Text("#$seq  " + row.optString("kind"), fontWeight = FontWeight.Medium)
                            Text(listOf("status", "code", "http").map { row.optString(it) }
                                .filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                            AnimatedVisibility(expanded) { Text(row.toString(2)) }
                        }
                    }
                }
                if (cursor > 0) TextButton({ cursor = 0 }) { Text(if (zh) "返回首屏" else "First page") }
                if (data.has("next")) TextButton({ cursor = data.getLong("next") }) { Text(if (zh) "下一页" else "Next page") }
                HorizontalDivider()
                OutlinedButton({ LogExport.open(host, log.project, false) }) { Text(if (zh) "保存会话日志" else "Save session log") }
                TextButton({ LogExport.open(host, log.project, true) }) { Text(if (zh) "分享会话日志" else "Share session log") }
            } else {
                val m=data.getJSONObject("metrics")
                Text(if(aggregate) (if(zh)"整个应用 · 保留区间" else "Application · retained window") else (if(zh)"当前会话 · 保留区间" else "Current session · retained window"))
                if(m.optBoolean("segmentsExpired")||m.optLong("lost")>0)Text(if(zh)"记录不完整" else "Incomplete history")
                val values=if(route=="evaluation")m.getJSONObject("evaluation") else m
                val labels=if(route=="evaluation") listOf("sample","verified","failed","pending","active","cancelled","verifiedRate","coverage")
                    else listOf("events","errorEvents","modelResponses","http400","withoutResponse","toolResults","uniqueToolSuccess","lookups","repeated","lookupBytes","inputTokens","outputTokens","firstPublicMeanMs","sameReadResults","lost")
                val cn=if(route=="evaluation") listOf("样本","已验证","失败","待证据","进行中","取消","已验证率","可判定覆盖率")
                    else listOf("记录","错误记录","模型尝试","HTTP 400","未获响应","已结束工具调用","工具成功","查找","重复查找","载入字节","输入 Token","输出 Token","首条公开消息均值（毫秒）","重复读取结果","丢失记录")
                if(route=="evaluation")Text(if(zh)"仅统计有评价记录的任务。编译和安装不能代替体验验收。" else "Only assessed tasks count. A build or install does not prove the user goal.")
                Column {
                    for ((i,k) in labels.withIndex()) {
                    val value=when {
                        values.isNull(k) -> if(zh)"暂无数据" else "No data"
                        k=="verifiedRate"||k=="coverage" -> "%.1f%%".format(values.getDouble(k)*100)
                        else -> values.optString(k)
                    }
                        val caption = if (zh) cn[i] else k.replace(Regex("([a-z])([A-Z])"), "$1 $2").replaceFirstChar { it.uppercase() }
                        Field(caption, value)
                    }
                }
            }
            return
        }
        fun t(en: String, cn: String) = if (zh) cn else en
        fun available(ok: Boolean) = if (ok) t("Available", "可用") else t("Unavailable", "不可用")
        val code = host.versions.code.toString()
        when (route) {
            "agent" -> {
                val status = host.task.optString("status").ifBlank { t("Idle", "空闲") }
                Heading(t("Session", "会话"), status)
                Column {
                    Field(t("Runtime", "运行时"), "Codex")
                    Field(t("Connection configured", "已配置连接"), if (host.gateway.ready()) t("Yes", "是") else t("No", "否"))
                    Field(t("Build", "版本"), code)
                }
            }
            "environment" -> {
                val revision = host.space.observe()
                val target = remember(revision, host.thread) { runCatching { host.space.target() }.getOrNull() }
                Heading(t("Working directory", "工作目录"), target?.optString("path") ?: t("Unavailable", "不可用"))
                Column {
                    Field(t("Source", "来源"), target?.optString("name").orEmpty())
                    Field(t("Revision", "修订"), target?.optString("revision").orEmpty())
                    Field(t("Access", "访问范围"), if (host.access.full()) t("Full", "完全访问") else t("Limited", "受限"))
                    Field(t("Build", "版本"), code)
                }
            }
            "build" -> {
                if (runCatching { !WorkspacePath.resolve(host.space.target().getString("path")).host() }.getOrDefault(true)) {
                    Text(t("This compiler targets Vivy. Open the Vivy workspace for update details.",
                        "此编译器用于构建 Vivy。进入 Vivy 工作区可查看更新详情。"))
                    return
                }
                val info = Delivery.describe(host, host.builder.capabilities(), null)
                Heading(t("Installed → next", "已安装 → 下一版"), info.optString("installedBuild") + " → " + info.optString("nextBuild"))
                Column(Modifier.animateContentSize()) {
                    Field(t("Application", "应用"), info.optString("label"))
                    Field(t("Compiler", "编译器"), available(info.optBoolean("canCompile")))
                    Field(t("Update signing", "更新签名"), available(info.optBoolean("canSignUpdate")))
                    Field(t("APK export", "导出 APK"), available(info.optBoolean("export")))
                    var detail by remember { mutableStateOf(false) }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().clickable { detail = !detail }.padding(vertical = 18.dp)) {
                        Text(t("Build details", "构建详情"), Modifier.weight(1f))
                        Text(if (detail) "−" else "+")
                    }
                    if (detail) for (key in info.keys()) Field(key, info.optString(key))
                }
            }
        }
    }

    @Composable private fun Heading(label: String, value: String) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
    }

    @Composable private fun Field(label: String, value: String) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Text(value.ifBlank { "—" }, Modifier.weight(1f), textAlign = TextAlign.End,
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
