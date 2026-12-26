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
    override val routes = setOf("observability","metrics","evaluation","diagnostics")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, hasDraft:Boolean, startChat:()->Unit, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val log=remember(host.thread){SessionLog.of(host)}
        val home=route=="observability"
        val raw=route=="diagnostics"
        val goals=route=="evaluation"
        var aggregate by remember { mutableStateOf(false) }
        var cursor by remember { mutableLongStateOf(0L) }
        var errors by remember { mutableStateOf(false) }
        var response by remember { mutableStateOf<JSONObject?>(null) }
        LaunchedEffect(log,route,cursor,errors,aggregate) {
            response=null
            val request=JSONObject().put("metrics",!raw).put("after",cursor).put("limit",16)
            if(errors)request.put("status","error")
            response=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { if(aggregate) log.appMetrics() else log.query(request,null) }
                    .getOrNull() ?: JSONObject().put("error",true)
            }
        }
        if (raw) {
            Text(t("Diagnostic events","诊断事件"),style=MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                for (filter in listOf(false,true)) FilterChip(
                    selected=errors==filter, onClick={cursor=0;errors=filter},
                    colors=FilterChipDefaults.filterChipColors(selectedContainerColor=MaterialTheme.colorScheme.onSurface,
                        selectedLabelColor=MaterialTheme.colorScheme.surface),
                    label={Text(if(filter)t("Errors","错误") else t("All","全部"))})
            }
        } else if (!home) TextButton({ aggregate=!aggregate }) {
            Text(if(aggregate)t("Show current session","查看当前会话") else t("Show application totals","查看应用汇总"))
        }
        val data=response
        if (data==null) { LinearProgressIndicator();return }
        if (data.has("error")) { Text(t("Records unavailable","记录不可用"));return }
        if(raw) {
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
                        AnimatedVisibility(expanded) { Text(row.toString(2),style=MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            Row {
                if(cursor>0)TextButton({cursor=0}) { Text(t("First page","返回首屏")) }
                if(data.has("next"))TextButton({cursor=data.getLong("next")}) { Text(t("Next page","下一页")) }
            }
            return
        }
        val m=data.getJSONObject("metrics")
        val e=m.getJSONObject("evaluation")
        val scope=if(aggregate)t("Application","应用汇总") else t("Current session","当前会话")
        val pending=e.optInt("pending")
        val failures=m.optInt("errorEvents")
        val time=if(m.isNull("firstPublicMeanMs")) "—" else duration(m.optDouble("firstPublicMeanMs").toLong())
        if (home) {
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
            SkillHeading(scope,summary)
            task.takeIf{status=="Provider failed"}?.let { error ->
                Text(listOfNotNull(error.optInt("http").takeIf{it>0}?.let{"HTTP $it"},error.optString("code")).joinToString(" · "))
            }
            Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xfff3f7f6),
                MaterialTheme.shapes.large).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                val elapsed=task.optLong("elapsedMs")
                if (elapsed>0 && !task.optBoolean("running")) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        SkillIcon(host.skills.artwork(id,"icon"),"O",Modifier.size(24.dp))
                        Text(t("Activity time","任务耗时"),Modifier.weight(1f))
                        Text(duration(elapsed),fontWeight=FontWeight.SemiBold)
                    }
                    HorizontalDivider()
                }
                Row {
                    for ((caption,value) in listOf(t("First update · avg","平均首条进展") to time,
                        t("Tool results","工具结果") to m.optString("toolResults"))) {
                        Column(Modifier.weight(1f)) {
                            Text(caption,style=MaterialTheme.typography.labelMedium)
                            Text(value,style=MaterialTheme.typography.headlineSmall)
                        }
                    }
                }
                Evidence(e,zh)
            }
            Column {
                Link(t("Goal evidence","目标证据"),t("$pending pending","$pending 项待核实")) { open("evaluation") }
                Link(t("Session metrics","会话指标"),t("$failures errors","$failures 条错误")) { open("metrics") }
                Link(t("Diagnostic events","诊断事件"),m.optString("events")) { open("diagnostics") }
            }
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
        } else if(goals) {
            SkillHeading(scope,t("$pending pending","待验证 $pending 项"))
            val count=e.optInt("sample")
            if (count>0) Column {
                Evidence(e,zh)
                SkillField(t("Assessed","评价总数"),count.toString())
                SkillField(t("Coverage","可判定覆盖率"),"%.1f%%".format(e.optDouble("coverage")*100))
                if(e.optInt("verified")+e.optInt("failed")>0) SkillField(t("Verified rate","验证率"),"%.1f%%".format(e.optDouble("verifiedRate")*100))
            } else Text(t("No assessments recorded","暂无评价记录"))
            SkillField(t("Active","进行中"),e.optString("active"))
            SkillField(t("Cancelled","已取消"),e.optString("cancelled"))
        } else {
            SkillHeading(scope,t("${m.optInt("events")} events","共 ${m.optInt("events")} 条记录"))
            fun value(key:String)=if(m.isNull(key))"—" else m.optString(key)
            Column {
                Text(t("Requests","模型请求"),style=MaterialTheme.typography.titleMedium)
                SkillField(t("First public update · mean","首条公开消息均值"),time)
                SkillField(t("Model responses","模型响应"),value("modelResponses"))
                SkillField(t("Without response","未收到响应"),value("withoutResponse"))
                SkillField(t("Error events","错误事件"),value("errorEvents"))
                SkillField("HTTP 400",value("http400"))
                SkillField(t("Tokens · in / out","Token · 输入 / 输出"),value("inputTokens")+" / "+value("outputTokens"))
            }
            Column {
                Text(t("Tools","工具"),style=MaterialTheme.typography.titleMedium)
                SkillField(t("Results","回执"),value("toolResults"))
                SkillField(t("Unique successes","去重成功数"),value("uniqueToolSuccess"))
                SkillField(t("Lookups / repeated","查找 / 重复"),value("lookups")+" / "+value("repeated"))
                SkillField(t("Loaded bytes","加载字节"),value("lookupBytes"))
                SkillField(t("Repeated reads","重复读取"),value("sameReadResults"))
            }
        }
        if(m.optBoolean("segmentsExpired")||m.optLong("lost")>0)Text(t("Incomplete log · retained records only","日志不完整，仅统计保留部分"))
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
    @Composable private fun Link(label:String,value:String,go:()->Unit) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().clickable(onClick=go).heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(label,Modifier.weight(1f),fontWeight=FontWeight.Medium)
            Text(value,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text("  ›")
        }
    }
}
