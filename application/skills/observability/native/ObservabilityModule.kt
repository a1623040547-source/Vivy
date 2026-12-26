package app.vivy.android

import androidx.compose.runtime.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class ObservabilityModule : SkillModule, SkillPages {
    override val id = "observability"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("observability")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, hasDraft:Boolean, startChat:()->Unit, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val log=remember(host.thread){SessionLog.of(host)}
        var aggregate by remember(log) { mutableStateOf(false) }
        var response by remember(log,aggregate) { mutableStateOf<JSONObject?>(null) }
        LaunchedEffect(log,aggregate) {
            response=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { if(aggregate) log.appMetrics() else log.query(JSONObject().put("metrics",true),null) }
                    .getOrNull() ?: JSONObject().put("error",true)
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            for (app in listOf(false,true)) FilterChip(selected=aggregate==app,onClick={aggregate=app},
                colors=FilterChipDefaults.filterChipColors(selectedContainerColor=MaterialTheme.colorScheme.onSurface,
                    selectedLabelColor=MaterialTheme.colorScheme.surface),
                label={Text(if(app)t("Application","应用汇总") else t("This chat","当前会话"))})
        }
        if(!aggregate) {
            val task=host.skills.sessionInfo()
            val status=task.optString("status")
            val summary=when {
                task.optBoolean("running") -> t("In progress","进行中")
                status=="Cancelled" -> t("Stopped","已停止")
                status=="Provider failed" -> t("Request failed","请求失败")
                status=="Failed" -> t("Task failed","任务失败")
                task.optBoolean("reply") -> t("Reply received","已收到回复")
                else -> status.ifBlank { t("No recent task","暂无任务") }
            }
            SkillHeading(t("Latest task","最近任务"),summary)
            task.takeIf{status=="Provider failed"}?.let { error ->
                Text(listOfNotNull(error.optInt("http").takeIf{it>0}?.let{"HTTP $it"},error.optString("code")).joinToString(" · "))
            }
            val elapsed=task.optLong("elapsedMs")
                if (elapsed>0 && !task.optBoolean("running")) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        SkillIcon(host.skills.artwork(id,"icon"),"O",Modifier.size(24.dp))
                        Text(t("Activity time","任务耗时"),Modifier.weight(1f))
                        Text(duration(elapsed),fontWeight=FontWeight.SemiBold)
                    }
            }
        }
        val data=response
        if(data==null){ LinearProgressIndicator();return }
        if(data.has("error")){ Text(t("Records unavailable","记录不可用"));return }
        val m=data.getJSONObject("metrics")
        if(m.optInt("events")==0){Text(t("No recorded activity","暂无活动记录"));return}
        val e=m.getJSONObject("evaluation")
        Text(if(aggregate)t("All retained sessions","已保留的全部会话") else t("Session totals","本会话累计"),
            style=MaterialTheme.typography.titleMedium)
        val stats=listOfNotNull(
            m.optInt("modelResponses").takeIf{it>0}?.let{t("Model responses","模型响应") to it.toString()},
            m.optInt("toolResults").takeIf{it>0}?.let{t("Tool results","工具回执") to it.toString()},
            m.optInt("errorEvents").takeIf{it>0}?.let{t("Errors","错误记录") to it.toString()},
            m.optDouble("firstPublicMeanMs").takeIf{it>0}?.let{t("First update · avg","平均首条进展") to duration(it.toLong())}
        )
        if(stats.isNotEmpty() || e.optInt("sample")>0) Column(Modifier.fillMaxWidth()
            .background(androidx.compose.ui.graphics.Color(0xfff3f7f6),MaterialTheme.shapes.large)
            .padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            for((label,value) in stats) Row(verticalAlignment=Alignment.CenterVertically) {
                Text(label,Modifier.weight(1f))
                Text(value,fontWeight=FontWeight.SemiBold)
            }
            if(e.optInt("sample")>0) Evidence(e,zh)
        } else Text(t("No completed samples","暂无完成样本"))
        val counters=listOf("inputTokens" to t("Input tokens","输入 Token"),"outputTokens" to t("Output tokens","输出 Token"),
            "withoutResponse" to t("No response","未响应"),"http400" to "HTTP 400",
            "uniqueToolSuccess" to t("Distinct successes","去重成功工具"),"lookups" to t("Lookups","查找"),
            "repeated" to t("Repeated lookups","重复查找"),"lookupBytes" to t("Loaded bytes","加载字节"),
            "sameReadResults" to t("Repeated reads","重复读取")).filter{m.optLong(it.first)>0}
        if(counters.isNotEmpty()) {
            var details by remember(aggregate){mutableStateOf(false)}
            TextButton({ details=!details }, contentPadding = PaddingValues(vertical = 8.dp)){Text(t("Usage details","用量明细")+if(details)"  −" else "  +")}
            if(details) Column { for((key,label) in counters) SkillField(label,m.optString(key)) }
        }
        if(m.optBoolean("segmentsExpired")||m.optLong("lost")>0)Text(t("Incomplete log · retained records only","日志不完整，仅统计保留部分"))
        if(!aggregate) {
            Text(t("Full session log · JSONL","完整会话日志 · JSONL"),style=MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                for (share in listOf(false,true)) {
                    val action=if(share)"share" else "save"
                    val label=if(share)t("Share","分享") else t("Save","保存")
                    OutlinedButton({LogExport.open(host,log.project,share)},Modifier.weight(1f).heightIn(min=48.dp),
                        contentPadding=PaddingValues(8.dp)) {
                        SkillIcon(host.skills.artwork(id,action),label,Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(label,color=MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            var show by remember(log){ mutableStateOf(false) }
            TextButton({show=!show}, contentPadding = PaddingValues(vertical = 8.dp)){ Text(t("Diagnostic events","诊断事件")+if(show)"  −" else "  +") }
            if(show) Diagnostics(log,zh)
        }
    }

    @Composable private fun Diagnostics(log:SessionLog,zh:Boolean) {
        fun t(en:String,cn:String)=if(zh)cn else en
        var cursor by remember { mutableLongStateOf(0L) }
        var errors by remember { mutableStateOf(false) }
        var response by remember(cursor,errors) { mutableStateOf<JSONObject?>(null) }
        LaunchedEffect(log,cursor,errors) {
            response=null
            val request=JSONObject().put("metrics",false).put("after",cursor).put("limit",16)
            if(errors)request.put("status","error")
            response=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { log.query(request,null) }
                    .getOrNull() ?: JSONObject().put("error",true)
            }
        }
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                for (filter in listOf(false,true)) FilterChip(
                    selected=errors==filter, onClick={cursor=0;errors=filter},
                    colors=FilterChipDefaults.filterChipColors(selectedContainerColor=MaterialTheme.colorScheme.onSurface,
                        selectedLabelColor=MaterialTheme.colorScheme.surface),
                    label={Text(if(filter)t("Errors","错误") else t("All","全部"))})
            }
        val data=response
        if (data==null) { LinearProgressIndicator();return }
        if (data.has("error")) { Text(t("Records unavailable","记录不可用"));return }
            val rows=data.getJSONArray("rows")
            if(rows.length()==0)Text(if(errors)t("No errors recorded","没有错误记录") else t("No events","暂无事件"))
            Column {
                for(i in 0 until rows.length()) {
                    val row=rows.getJSONObject(i)
                    val seq=row.getLong("seq")
                    var expanded by remember(seq) { mutableStateOf(false) }
                    HorizontalDivider()
                    Column(Modifier.fillMaxWidth().clickable { expanded=!expanded }.padding(vertical=12.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("#$seq  "+row.optString("kind"),Modifier.weight(1f),fontWeight=FontWeight.Medium)
                            Text(listOf(row.optString("status"),row.optInt("http").takeIf{it>0}?.toString())
                                .filterNotNull().joinToString(" · "),style=MaterialTheme.typography.bodyMedium)
                        }
                        val code=row.optString("code")
                        if(code.isNotBlank())Text(code,color=if(row.optString("status")=="error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        AnimatedVisibility(expanded) {
                            Column {
                                Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.optLong("at"))))
                                for(field in listOf("ms","receivedBytes","retainedChars","bytes","inputItems","retryIndex","exitCode","count"))
                                    if(row.has(field) && (row.optLong(field)>0 || field=="exitCode"))
                                        SkillField(field,row.optString(field))
                            }
                        }
                    }
                }
            }
            Row {
                if(cursor>0)TextButton({cursor=0}) { Text(t("First page","返回首屏")) }
                if(data.has("next"))TextButton({cursor=data.getLong("next")}) { Text(t("Next page","下一页")) }
            }
    }
    @Composable private fun Evidence(e:JSONObject,zh:Boolean) {
        val values=listOf(e.optInt("verified"),e.optInt("failed"),e.optInt("pending"))
        if(values.sum()==0) {
            Text(if(zh)"暂无目标评价" else "No assessed goals yet")
            return
        }
        val colors=listOf(0xff186554,0xffaa3c32,0xff956610).map { androidx.compose.ui.graphics.Color(it) }
        val labels=if(zh)listOf("已验证","失败","待核实") else listOf("Verified","Failed","Pending")
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                values.forEachIndexed { i,n ->
                    if(n>0) Box(Modifier.weight(n.toFloat()).height(8.dp).background(colors[i]))
                }
            }
            for ((i,n) in values.withIndex()) if(n>0) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(9.dp).background(colors[i],androidx.compose.foundation.shape.CircleShape))
                    Text(labels[i],Modifier.weight(1f))
                    Text(n.toString(),fontWeight=FontWeight.SemiBold)
                }
            }
        }
    }

    private fun duration(ms:Long)=if(ms<1000)"$ms ms" else "%.1f s".format(ms/1000.0)
}
