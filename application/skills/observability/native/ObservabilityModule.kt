package app.vivy.android

import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.platform.LocalDensity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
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
        PageTabs(listOf(t("Application","应用"),t("This chat","当前会话"))) { index ->
            Summary(host,log,zh,index==0)
        }
    }

    @Composable private fun Summary(host:Main,log:SessionLog,zh:Boolean,aggregate:Boolean) {
        fun t(en:String,cn:String)=if(zh)cn else en
        val colors=MaterialTheme.colorScheme
        val task=host.skills.sessionInfo()
        val running=task.optBoolean("running")
        var response by remember(log,aggregate) {mutableStateOf<JSONObject?>(null)}
        var refresh by remember {mutableIntStateOf(0)}
        LaunchedEffect(log,aggregate,running,task.optString("status"),refresh){
            response=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                runCatching{if(aggregate)log.appMetrics() else log.query(JSONObject().put("metrics",true),null)}
                    .getOrNull() ?: JSONObject().put("error",true)
            }
        }
        val data=response
        if(data==null){Reading(zh);return}
        val m=data.optJSONObject("metrics")
        if(m==null){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(t("Records unavailable","无法读取记录"),Modifier.weight(1f))
                TextButton({refresh++}){Text(t("Retry","重试"))}
            }
            return
        }
        val events=m.optInt("events")
        val errors=m.optInt("errorEvents")
        val incomplete=m.optBoolean("segmentsExpired") || m.optLong("lost")>0 || m.optLong("missing")>0
        val hasResults=listOf("finishedTurns","failedTurns","cancelledTurns","firstPublicSamples","toolResults","errorEvents")
            .any { m.optLong(it)>0 }
        if(!hasResults && (aggregate || !running)){
            if(events>0)ExportRow(host,log,aggregate,zh)
            Column(Modifier.fillMaxWidth().padding(top=32.dp),horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(10.dp)){
                SkillIcon(host.skills.artwork(id,"activity"),"Activity",Modifier.size(30.dp))
                Text(if(incomplete)t("No retained activity","暂无留存记录") else if(events>0)t("No task results yet","暂无任务结果") else t("No activity yet","暂无运行记录"),
                    fontWeight=FontWeight.SemiBold,fontSize=18.sp)
                Text(if(aggregate)t("Run a task in chat to see its results here.","在会话中运行任务后，这里会汇总执行结果。")
                    else t("Start a task in this chat, or view Application for other chats.","可先在此会话运行任务，或切到「应用」查看其他会话。"),
                    textAlign=TextAlign.Center,color=colors.onSurfaceVariant,fontSize=15.sp,lineHeight=21.sp)
            }
            return
        }
        ExportRow(host,log,aggregate,zh)
        if(incomplete)Text(t("Partial history · retained records only","历史不完整 · 仅统计留存记录"),
            color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
        if(!aggregate){
            val status=task.optString("status")
            val failed=!running && status in setOf("Provider failed","Failed")
            val summary=when{
                running->t("In progress","进行中")
                status=="Cancelled"->t("Stopped","已停止")
                status=="Interrupted"->t("Interrupted","已中断")
                status=="Provider failed"->t("Request failed","请求失败")
                status=="Failed"->t("Task failed","任务失败")
                else->taskStatusLabel(status,zh,t("Recorded","已记录"))
            }
            if(running || failed || status.isNotBlank()){
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        if(failed)SkillIcon(host.skills.artwork(id,"circle-alert"),"!",Modifier.size(20.dp))
                        Text(t("Latest task · ","最近任务 · ")+summary,Modifier.weight(1f),fontWeight=FontWeight.Medium)
                        if(!running && task.optLong("elapsedMs")>0)Text(duration(task.optLong("elapsedMs")),color=colors.onSurfaceVariant)
                    }
                    if(failed && task.optString("failure").isNotBlank())SkillNote(task.optString("failure"))
                }
            }
        }
        Outcomes(m,zh)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(18.dp)){
            val n=m.optInt("firstPublicSamples")
            val tools=m.optInt("toolResults")
            @Composable fun measure(modifier:Modifier,label:String,value:String,note:String){
                Column(modifier,verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text(label,color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=19.sp)
                    Text(value,fontSize=20.sp,lineHeight=26.sp,fontWeight=FontWeight.SemiBold)
                    Text(note,color=colors.onSurfaceVariant,fontSize=13.sp,lineHeight=18.sp)
                }
            }
            val none=t("No samples","暂无样本")
            measure(Modifier.weight(1f),t("First feedback","首次反馈"),
                if(n>0)duration(m.optDouble("firstPublicMeanMs").toLong()) else "—",
                if(n==1)t("1 turn","1 轮") else if(n>1)t("Mean · $n turns","$n 轮平均") else none)
            measure(Modifier.weight(1f),t("Tool calls","工具调用"),
                if(tools>0)"${m.optInt("uniqueToolSuccess")} / $tools" else "—",
                if(tools>0)t("Succeeded / results","成功 / 去重回执") else none)
        }
        SkillBreakdown(host,m,zh)
        Column(Modifier.fillMaxWidth()){
            HorizontalDivider()
            if(!aggregate){
                val title=t("Diagnostic events","诊断事件")
                val errorLabel=if(errors>0)t("$errors errors","$errors 条错误记录") else t("All events","全部事件")
                Detail(host,"list-filter",title,errorLabel,navigate={
                    host.pages.open(title,scroll=false){
                        val all=t("All","全部")
                        val only=t("Errors only","仅错误")
                        PageTabs(if(errors>0)listOf(only,all) else listOf(all,only),scrollContent=false){
                            Diagnostics(log,zh,if(errors>0)it==0 else it==1)
                        }
                    }
                }){}
            }
            Detail(host,"activity",t("Detailed statistics","详细统计"),""){
                val requests=m.optInt("modelResponses")
                SkillField(t("Model requests","模型请求"),requests.toString())
                if(requests>0)SkillField(t("Total request time","请求总耗时"),duration(m.optLong("modelMsTotal")))
                SkillField(t("Error events","错误事件"),errors.toString())
                val counters=listOf("inputTokens" to t("Input tokens","输入 Token"),"outputTokens" to t("Output tokens","输出 Token"),
                    "withoutResponse" to t("No response","未响应"),"http400" to "HTTP 400",
                    "lookups" to t("Lookups","查找"),"repeated" to t("Repeated lookups","重复查找"),
                    "lookupBytes" to t("Loaded bytes","加载字节"),"sameReadResults" to t("Repeated reads","重复读取"),
                    (if(m.has("missing"))"missing" else "lost") to t("Missing records","缺失记录"))
                for((key,label) in counters)if(m.optLong(key)>0)SkillField(label,m.optString(key))
                m.optJSONObject("evaluation")?.let{e->
                    val n=e.optInt("sample")
                    if(n>0){
                        Text(t("Task evaluations · $n","任务评价 · $n 项"),fontWeight=FontWeight.Medium)
                        Evidence(e,zh)
                    }
                }
            }
        }
    }

    @Composable private fun ExportRow(host:Main,log:SessionLog,aggregate:Boolean,zh:Boolean){
        fun t(en:String,cn:String)=if(zh)cn else en
        val subject=if(aggregate)t("All chats","全部会话") else t("This chat","当前会话")
        val save=if(aggregate)t("Export all diagnostic logs","导出全部诊断日志") else t("Save chat log","保存会话日志")
        val share=t("Share logs · ","分享日志 · ")+subject
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
            TextButton(onClick={if(aggregate)host.skills.exportAllLogs(false) else LogExport.open(host,log.project,false)},
                contentPadding=PaddingValues(horizontal=0.dp),modifier=Modifier.weight(1f,fill=false).heightIn(min=48.dp)){
                SkillIcon(host.skills.artwork(id,"save"),"Save",Modifier.size(19.dp))
                Spacer(Modifier.width(9.dp))
                Text(save,color=MaterialTheme.colorScheme.onSurface,fontSize=15.sp)
            }
            IconButton(onClick={if(aggregate)host.skills.exportAllLogs(true) else LogExport.open(host,log.project,true)},
                modifier=Modifier.semantics{contentDescription=share}){
                SkillIcon(host.skills.artwork(id,"share"),"Share",Modifier.size(20.dp))
            }
        }
    }

    @Composable private fun Outcomes(m:JSONObject,zh:Boolean){
        fun t(en:String,cn:String)=if(zh)cn else en
        val colors=MaterialTheme.colorScheme
        val muted=colors.onSurfaceVariant
        val array=m.optJSONArray("buckets")
        val days=remember(m){List(array?.length() ?: 0){array!!.getJSONObject(it)}.sortedBy{it.getString("day")}}
        var day by remember(m){mutableStateOf("")}
        val selected=days.find{it.optString("day")==day}
        val failed=selected?.optInt("failed") ?: m.optInt("failedTurns")
        val cancelled=selected?.optInt("cancelled") ?: m.optInt("cancelledTurns")
        val completed=selected?.optInt("completed") ?: (m.optInt("finishedTurns")-failed).coerceAtLeast(0)
        val total=completed+failed
        val dates=remember(m){
            val date=SimpleDateFormat("yyyy-MM-dd",Locale.ROOT).apply{timeZone=TimeZone.getTimeZone("UTC")}
            listOf(m.optLong("firstMs"),m.optLong("lastMs")).filter{it>0}.map{date.format(Date(it))}.distinct().joinToString(" – ")
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surfaceVariant).padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(if(selected!=null)"$day UTC" else if(dates.isNotBlank())"$dates UTC" else t("Retained activity","留存记录"),
                fontSize=13.sp,lineHeight=18.sp,color=muted)
            Text(if(total>0)t("$completed of $total completed","完成 $completed / $total 轮")
                else t("No finished turns","暂无已结束轮次"),fontWeight=FontWeight.SemiBold,fontSize=21.sp,lineHeight=27.sp)
            Text(t("$failed failed · $cancelled cancelled separately","失败 $failed 轮 · 另取消 $cancelled 轮"),
                fontSize=14.sp,lineHeight=19.sp,color=if(failed>0)colors.error else muted)
            if(days.size>1){
                val scale=LocalDensity.current.fontScale.coerceAtLeast(1f)
                BoxWithConstraints(Modifier.fillMaxWidth()){
                    val count=(maxWidth.value/(48f*scale)).toInt().coerceIn(1,7)
                    val visible=days.takeLast(count)
                    fun size(d:JSONObject)=d.optInt("completed")+d.optInt("failed")
                    val peak=visible.maxOf(::size).coerceAtLeast(1)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)){
                        visible.forEach{d->
                            val date=d.getString("day")
                            val on=date==day
                            val done=d.optInt("completed")
                            val failures=d.optInt("failed")
                            val label=t("$date, $done completed, $failures failed, ","$date，完成 $done，失败 $failures，")+
                                t("${d.optInt("cancelled")} cancelled","取消 ${d.optInt("cancelled")}")
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                .background(colors.onSurface.copy(alpha=if(on).09f else 0f))
                                .semantics{contentDescription=label}.selectable(on,role=Role.Button){day=if(on)"" else date}
                                .padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                Text(size(d).toString(),fontSize=12.sp,lineHeight=17.sp,color=if(on)colors.onSurface else muted)
                                Column(Modifier.height(62.dp).width(17.dp),verticalArrangement=Arrangement.Bottom){
                                    if(failures>0)Box(Modifier.fillMaxWidth().height((58f*failures/peak).dp).background(colors.error))
                                    if(done>0)Box(Modifier.fillMaxWidth().height((58f*done/peak).dp).background(colors.onSurface))
                                }
                                Text(date.takeLast(5).replace('-','/'),fontSize=12.sp,lineHeight=17.sp,
                                    fontWeight=if(on)FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(t("Recent days","近期活跃日"),Modifier.weight(1f),color=muted,fontSize=13.sp,lineHeight=18.sp)
                    Box(Modifier.size(8.dp).background(colors.onSurface))
                    Text(t("Done","完成"),fontSize=13.sp,lineHeight=18.sp)
                    Box(Modifier.size(8.dp).background(colors.error))
                    Text(t("Failed","失败"),fontSize=13.sp,lineHeight=18.sp)
                }
            }else if(total>0){
                Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))){
                    if(completed>0)Box(Modifier.weight(completed.toFloat()).fillMaxHeight().background(colors.onSurface))
                    if(failed>0)Box(Modifier.weight(failed.toFloat()).fillMaxHeight().background(colors.error))
                }
            }
        }
    }

    @Composable private fun SkillBreakdown(host:Main,m:JSONObject,zh:Boolean){
        val list=m.optJSONArray("skills") ?: return
        val rows=remember(m){List(list.length()){list.getJSONObject(it)}.filter{it.optInt("toolsN")>0}.sortedByDescending{it.optInt("toolsN")}}
        if(rows.isEmpty())return
        var all by remember {mutableStateOf(false)}
        Column(Modifier.fillMaxWidth()){
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                Text(if(zh)"技能调用" else "Skill calls",Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                Text(if(zh)"成功 / 回执" else "Succeeded / results",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for(row in rows.take(if(all)rows.size else 3)){
                val key=row.getString("id")
                val name=remember(key){host.skills.loggedSkillName(key).orEmpty().ifBlank{
                    if(zh)"已移除技能" else "Removed skill"
                }}
                Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(name,Modifier.weight(1f),fontSize=15.sp,lineHeight=21.sp)
                    Text("${row.optInt("toolsOk")} / ${row.optInt("toolsN")}",fontWeight=FontWeight.Medium)
                }
            }
            if(rows.size>3)TextButton({all=!all}){
                Text(if(all){if(zh)"收起" else "Show less"} else if(zh)"查看全部 ${rows.size} 项" else "All ${rows.size} skills")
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
