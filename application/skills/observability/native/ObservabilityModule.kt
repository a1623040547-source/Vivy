package app.vivy.android

import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class ObservabilityModule : SkillModule, SkillPages {
    override val id = "observability"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("observability")

    override fun ownsScroll(route:String) = true

    @Composable override fun Page(host:Main, route:String, zh:Boolean, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val log=remember(host.thread){SessionLog.of(host)}
        PageTabs(listOf(t("This chat","当前会话"),t("Application","应用汇总"))) { index ->
            Summary(host,log,zh,index==1)
        }
    }

    @Composable private fun Summary(host:Main,log:SessionLog,zh:Boolean,aggregate:Boolean) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val task = host.skills.sessionInfo()
        val running = task.optBoolean("running")
        var response by remember(log,aggregate) { mutableStateOf<JSONObject?>(null) }
        LaunchedEffect(log,aggregate,running,task.optString("status")) {
            val app = aggregate
            response=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { if(app) log.appMetrics() else log.query(JSONObject().put("metrics",true),null) }
                    .getOrNull() ?: JSONObject().put("error",true)
            }
        }
        val data = response
        if (data == null) { Reading(zh); return }
        val m = data.optJSONObject("metrics")
        if (m == null) {
            SkillTitle(t("Records unavailable","记录暂不可用"))
            SkillNote(if(aggregate)t("Could not read app logs.","无法读取应用日志。")
                else t("Could not read this chat’s logs.","无法读取此会话的日志。"))
            return
        }
        if (m.optInt("events") == 0 && (aggregate || !running)) {
            SkillTitle(if(aggregate)t("No retained records","暂无留存记录") else t("No activity yet","暂无运行记录"))
            SkillNote(if(aggregate)t("Run a task to see totals across chats.","运行任务后，这里将汇总各会话的记录。")
                else t("After a task, find timings and diagnostics here.","任务运行后，这里会显示耗时和诊断事件。"))
            return
        }
        val evaluation=m.getJSONObject("evaluation")
        val sample=evaluation.optInt("sample")
        if (aggregate) {
            SkillNote(t("All retained chats","全部保留会话"))
            SkillTitle(if(sample>0)t(if(sample==1)"1 task evaluation" else "$sample task evaluations","${sample} 项任务评价") else t("No evaluated tasks yet","暂无任务评价"))
            if(sample>0) Evidence(evaluation,zh)
        } else {
            val status=task.optString("status")
            val failed=!running && status in setOf("Provider failed","Failed")
            val summary=when {
                running -> t("In progress","进行中")
                status=="Cancelled" -> t("Stopped","已停止")
                status=="Interrupted" -> t("Interrupted","已中断")
                status=="Provider failed" -> t("Request failed","请求失败")
                status=="Failed" -> t("Task failed","任务失败")
                status.isNotBlank() || task.optLong("elapsedMs") > 0 || task.optBoolean("reply") ->
                    taskStatusLabel(status,zh,if(task.optBoolean("reply")) t("Reply received","已收到回复")
                        else t("Task recorded","已记录任务"))                else -> t("No recent task","暂无任务")
            }
            SkillNote(if(failed && status=="Provider failed")t("Latest model request","最近一次模型请求") else t("Latest task","最近任务"))
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                if(failed) SkillIcon(host.skills.artwork(id,"circle-alert"),"!",Modifier.size(24.dp))
                SkillTitle(summary)
            }
            if (failed && task.optString("failure").isNotBlank()) SkillNote(task.optString("failure"))
            val elapsed=task.optLong("elapsedMs")
            if (elapsed>0 && !running) SkillField(t("Task time","任务耗时"),duration(elapsed))
            HorizontalDivider()
            SkillNote(t("Session totals","本会话累计"))
        }
        if(m.optBoolean("segmentsExpired")||m.optLong("lost")>0)
            SkillNote(t("Incomplete log · retained records only","日志不完整，仅统计保留部分。"))
        val errors=m.optInt("errorEvents")
        if(!aggregate) {
            val diagnostics=t("Diagnostic events","诊断事件")
            Detail(host,"list-filter",diagnostics,
                if(errors>0)t(if(errors==1)"1 error event" else "$errors error events","$errors 条错误记录") else "",
                navigate = {
                    host.pages.open(diagnostics,scroll=false) {
                        PageTabs(listOf(t("All","全部"),t("Errors only","仅错误")),scrollContent=false) { Diagnostics(log,zh,it==1) }
                    }
                }) {}
            if(sample>0) Disclosure(t("Task evaluations ($sample)","任务评价（$sample 项）")) { Evidence(evaluation,zh) }
        }
        if(m.optInt("firstPublicSamples")>0) {
            val n=m.getInt("firstPublicSamples")
            SkillField(t("Average first feedback","平均首次反馈"),duration(m.optDouble("firstPublicMeanMs").toLong()))
            SkillNote(t((if(n==1)"1 turn" else "$n turns")+", from start to first visible update.","共 $n 轮，从开始到首次可见反馈。"))
        }
        Detail(host,"activity",t("Request statistics","请求统计"),"") {
            val requests=m.optInt("modelResponses")
            SkillField(t("Model requests","模型请求"),t("$requests","$requests 次"))
            if(requests>0) SkillField(t("Total request time","请求总耗时"),duration(m.optLong("modelMsTotal")))
            SkillField(t("Tool results (unique)","工具回执（去重）"),m.optString("toolResults"))
            if(aggregate) SkillField(t("Error events","错误事件"),errors.toString())
            val counters=listOf("inputTokens" to t("Input tokens","输入 Token"),"outputTokens" to t("Output tokens","输出 Token"),
                "withoutResponse" to t("No response","未响应"),"http400" to "HTTP 400",
                "uniqueToolSuccess" to t("Distinct successes","去重成功工具"),"lookups" to t("Lookups","查找"),
                "repeated" to t("Repeated lookups","重复查找"),"lookupBytes" to t("Loaded bytes","加载字节"),
                "sameReadResults" to t("Repeated reads","重复读取")).filter{m.optLong(it.first)>0}

            for((key,label) in counters) SkillField(label,m.optString(key))
        }

        if(!aggregate) {
            Text(t("All retained logs for this chat","本会话全部留存日志"),style=MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                for (share in listOf(false,true)) {
                    val action=if(share)"share" else "save"
                    val label=if(share)t("Share","分享") else t("Save","保存")
                    OutlinedButton({LogExport.open(host,log.project,share)},Modifier.weight(1f).heightIn(min=48.dp),
                        shape=MaterialTheme.shapes.medium, contentPadding=PaddingValues(8.dp)) {
                        SkillIcon(host.skills.artwork(id,action),label,Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(label,color=MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }

    @Composable private fun Reading(zh:Boolean) {
        var slow by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(350); slow=true }
        if (slow) SkillNote(if(zh)"正在读取记录…" else "Reading records…")
    }

    @Composable private fun Diagnostics(log:SessionLog,zh:Boolean,errors:Boolean) {
        fun t(en:String,cn:String)=if(zh)cn else en
        val records=remember(log,errors){mutableStateListOf<JSONObject>()}
        var cursor by remember(log,errors){mutableLongStateOf(0L)}
        var done by remember(log,errors){mutableStateOf(false)}
        var failed by remember(log,errors){mutableStateOf(false)}
        var retry by remember(log,errors){mutableIntStateOf(0)}
        LazyColumn(Modifier.fillMaxSize()) {
            items(records,key={it.getLong("seq")}) { row ->
                    val seq=row.getLong("seq")
                    var expanded by rememberSaveable(seq) { mutableStateOf(false) }
                    HorizontalDivider()
                    Column(Modifier.fillMaxWidth().clickable { expanded=!expanded }.padding(vertical=12.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            val status = row.optString("status")
                            val title = when (row.optString("kind")) {
                                "model" -> t("Model request","模型请求")
                                "tool" -> if(row.optString("code")=="grep") t("Text search","文本查找") else t("Tool call","工具调用")
                                "build" -> t("Build","构建")
                                "install" -> t("Installation","安装")
                                "turn" -> t("Task","会话任务")
                                "assessment" -> t("Evaluation","任务评价")
                                "feedback" -> t("Feedback","首次反馈")
                                "usage" -> t("Usage","用量")
                                "checkpoint" -> t("Checkpoint","进度保存")
                                "read" -> t("Read","读取")
                                "discovery" -> t("Discovery","查找")
                                "recovery" -> t("Recovery","恢复")
                                "retry" -> t("Retry","重试")
                                "export" -> t("Export","导出")
                                "cancel" -> t("Stop","停止")
                                "platform" -> t("System","系统")
                                "startup" -> t("Launch","启动")
                                "crash" -> t("Crash","异常退出")
                                else -> t("Event","运行事件")
                            }
                            val state = when(row.optString("code")) {
                                "verified" -> t("Verified","已验证")
                                "pending" -> t("Pending","待核实")
                                "failed" -> t("Failed","失败")
                                "completed" -> t("Completed","已完成")
                                else -> when(status) {
                                "error" -> t("Failed","失败")
                                "ok" -> t("Succeeded","成功")
                                "cancelled" -> t("Cancelled","已取消")
                                "start" -> t("Started","开始")
                                "waiting" -> t("Waiting","等待中")
                                else -> t("Ended","结束")
                                }
                            }
                            Text("$title · $state", Modifier.weight(1f),fontWeight=FontWeight.Medium)
                            Glyph("arrow",MaterialTheme.colorScheme.onSurfaceVariant,Modifier.size(18.dp).disclosureRotation(expanded))
                        }
                        val code=row.optString("code")
                        val http=row.optInt("http")
                        if(row.optString("status")=="error") {
                            val reason=if(code.startsWith("tool_format")) t("Tool format rejected","工具格式不符") else ""
                            SkillNote(listOf(reason,if(http>0)"HTTP $http" else "").filter{it.isNotBlank()}.joinToString(" · ")
                                .ifEmpty { t("See event details","展开查看事件详情") })
                        }
                        CollapseBody(expanded) {
                            Column {
                                Text("#$seq · "+row.optString("kind")+" "+code)
                                if(http>0) Text("HTTP $http")
                                if(row.has("ms")) SkillField(t("Duration","耗时"),duration(row.optLong("ms")))
                                Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.optLong("at"))))
                                for(field in listOf("receivedBytes","retainedChars","bytes","inputItems","retryIndex","exitCode","count"))
                                    if(row.has(field) && (row.optLong(field)>0 || field=="exitCode"))
                                        SkillField(field,row.optString(field))
                            }
                        }
                    }
                }
            if(done && records.isEmpty())item {
                Text(if(errors)t("No errors recorded","没有错误记录") else t("No events","暂无事件"),Modifier.padding(vertical=14.dp))
            }
            if(!done)item("next") {
                LaunchedEffect(log,errors,cursor,retry) {
                    if(failed)return@LaunchedEffect
                    val request=JSONObject().put("metrics",false).put("after",cursor).put("limit",32)
                    if(errors)request.put("status","error")
                    val result=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { log.query(request,null) }.getOrNull()
                    }
                    if(result==null)failed=true else {
                        val batch=result.getJSONArray("rows")
                        for(i in 0 until batch.length())records.add(batch.getJSONObject(i))
                        val next=result.optLong("next",-1)
                        done=next<=cursor
                        if(!done)cursor=next
                    }
                }
                if(failed)TextButton({failed=false;retry++}) { Text(t("Retry loading events","重新加载事件")) }
                else Reading(zh)
            }
        }
    }
    @Composable private fun Evidence(e:JSONObject,zh:Boolean) {
        for ((key, label) in listOf("verified" to "已验证","failed" to "失败","pending" to "待核实")) {
            SkillField(if(zh)label else key.replaceFirstChar{it.uppercase()}, e.optString(key)+(if(zh)" 项" else ""))
        }
        SkillNote(if(zh)"按每项任务的最新评价统计，不含进行中与已取消。"
            else "Latest evaluation per task. Active and cancelled tasks are excluded.")
    }

    @Composable private fun Detail(host:Main, icon:String, label:String, summary:String, navigate:(()->Unit)?=null, body:@Composable ()->Unit) {
        var expanded by remember { mutableStateOf(false) }
        Column {
            Row(Modifier.fillMaxWidth().clickable(role=Role.Button){if(navigate!=null)navigate() else expanded=!expanded}.heightIn(min=56.dp)
                .padding(vertical=10.dp), verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                SkillIcon(host.skills.artwork(id,icon),label,Modifier.size(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(label,fontWeight=FontWeight.Medium)
                    if(summary.isNotBlank()) SkillNote(summary)
                }
                Glyph("arrow",MaterialTheme.colorScheme.onSurfaceVariant,Modifier.size(18.dp).then(if(navigate!=null) Modifier.rotate(-90f) else Modifier.disclosureRotation(expanded)))
            }
            CollapseBody(expanded) { Column { body() } }
            HorizontalDivider()
        }
    }

    private fun duration(ms:Long)=if(ms<1000)"$ms ms" else "%.1f s".format(ms/1000.0)
}
