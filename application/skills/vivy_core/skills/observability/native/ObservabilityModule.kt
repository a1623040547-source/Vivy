package app.vivy.android

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.flow.first
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import java.util.Locale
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

    override fun usesPageTabs(route:String) = true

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
        val hasResults=listOf("finishedTurns","failedTurns","cancelledTurns","firstPublicSamples","toolResults","modelRequests","errorEvents")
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
                status=="Completed"->t("Completed","已完成")
                status=="Answered"->t("Answered","已回复")
                else->taskStatusLabel(status,host,t("Status unknown","状态未知"))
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
        val n=m.optInt("firstPublicSamples")
        val tools=m.optInt("toolResults")
        @Composable fun measure(label:String,value:String,note:String){
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(16.dp)){
                Column(Modifier.weight(1f)){
                    Text(label,fontWeight=FontWeight.Medium,fontSize=16.sp)
                    Text(note,color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
                }
                Text(value,fontWeight=FontWeight.SemiBold,fontSize=19.sp)
            }
        }
        if(n>0)measure(t("First feedback","首次反馈"),duration(m.optDouble("firstPublicMeanMs").toLong()),
            if(n==1)t("1 sample","1 次采样") else t("Mean of $n samples","平均值 · $n 次采样"))
        if(tools>0)measure(t("Tool calls","工具调用"),"${m.optInt("uniqueToolSuccess")} / $tools",
            t("Succeeded / results","成功 / 结果总数"))
        SkillBreakdown(host,m,zh)
        Column(Modifier.fillMaxWidth()){
            if(!aggregate){
                HorizontalDivider()
                val title=t("Diagnostic events","诊断事件")
                val errorLabel=if(errors>0)t(if(errors==1)"1 error event" else "$errors error events","$errors 条错误记录") else t("All events","全部事件")
                DiagnosticsLink(host,title,errorLabel){
                    host.pages.open(title,paged=true){
                        val all=t("All","全部")
                        val only=t("Errors only","仅错误")
                        PageTabs(if(errors>0)listOf(only,all) else listOf(all,only),scrollContent=false){
                            Diagnostics(log,zh,if(errors>0)it==0 else it==1)
                        }
                    }
                }
            }
            Section(t("Detailed statistics","详细统计"),rememberSaveable{mutableStateOf(false)}){
                val requests=m.optInt("modelRequests")
                SkillField(t("Model requests","模型请求"),requests.toString())
                val cancelled=m.optInt("cancelledModels")
                val unresolved=m.optInt("unresolvedModels")
                if(cancelled>0 || unresolved>0)SkillField(t("Results (incl. errors)","已返回结果（含错误）"),m.optInt("modelResponses").toString())
                if(cancelled>0)SkillField(t("Cancelled","已取消"),cancelled.toString())
                if(unresolved>0)SkillField(t("No end recorded","未记录结束"),unresolved.toString())
                if(requests>unresolved)SkillField(t("Recorded request time","已记录请求耗时"),duration(m.optLong("modelMsTotal")))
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
        val busy=host.skills.exportBusy.value
        val save=if(busy)t("Exporting…","导出中…") else if(aggregate)t("Export all diagnostic logs","导出全部诊断日志") else t("Save chat log","保存会话日志")
        val share=t("Share logs · ","分享日志 · ")+subject
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
            TextButton(enabled=!busy,onClick={if(aggregate)host.skills.exportAllLogs(false) else LogExport.open(host,log.project,false)},
                contentPadding=PaddingValues(horizontal=0.dp),modifier=Modifier.weight(1f,fill=false).heightIn(min=48.dp)){
                SkillIcon(host.skills.artwork(id,"save"),"Save",Modifier.size(19.dp))
                Spacer(Modifier.width(9.dp))
                Text(save,color=MaterialTheme.colorScheme.onSurface,fontSize=15.sp)
            }
            IconButton(enabled=!busy,onClick={if(aggregate)host.skills.exportAllLogs(true) else LogExport.open(host,log.project,true)},
                modifier=Modifier.semantics{contentDescription=share}){
                SkillIcon(host.skills.artwork(id,"share"),"Share",Modifier.size(20.dp))
            }
        }
    }

    @Composable private fun Outcomes(m:JSONObject,zh:Boolean){
        fun t(en:String,cn:String)=if(zh)cn else en
        val muted=MaterialTheme.colorScheme.onSurfaceVariant
        val days=remember(m){
            val a=m.optJSONArray("buckets")
            List(a?.length() ?: 0){a!!.getJSONObject(it)}.sortedByDescending{it.getString("day")}
        }
        val labels=listOf(t("Completed","完成"),t("Failed","失败"),t("Cancelled","取消"))
        val inks=listOf(Color(0xff244f60),Color(0xffb34830),Color(0xffa2aab3))
        val finished=m.optInt("finishedTurns")
        val failed=m.optInt("failedTurns")
        val counts=listOf(finished-failed,failed,m.optInt("cancelledTurns"))
        val total=counts.sum()
        if(total<=0)return
        val dates=remember(days){
            val fmt=java.time.format.DateTimeFormatter.ofPattern(if(zh)"M月d日" else "MMM d",
                if(zh) Locale.CHINESE else Locale.ENGLISH)
            days.map{java.time.LocalDate.parse(it.getString("day"))}.let{values->
                val years=values.map{it.year}.distinct().size>1
                values.map{if(years)it.toString() else it.format(fmt)}
            }
        }
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)){
            val period=listOfNotNull(dates.lastOrNull(),dates.firstOrNull()).distinct().joinToString(" – ")
            Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(t("Turn outcomes","轮次结果"),fontSize=21.sp,lineHeight=26.sp,fontWeight=FontWeight.SemiBold)
                if(period.isNotEmpty())Text("$period UTC",fontSize=14.sp,lineHeight=19.sp,color=muted)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stack=maxWidth.value/LocalDensity.current.fontScale<305 || total>=100000
                @Composable fun ring(){
                    Box(Modifier.size(if(stack)156.dp else 140.dp),contentAlignment=Alignment.Center){
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize().padding(8.dp)){
                            val line=androidx.compose.ui.graphics.drawscope.Stroke(width=13.dp.toPx())
                            var angle=-90f
                            val gap=if(counts.count{it>0}>1) 2.4f else 0f
                            counts.forEachIndexed{i,n->
                                val sweep=360f*n/total
                                // Never enlarge a very small class just to fit a separator.
                                val inset=minOf(gap,sweep*.12f)
                                if(n>0)drawArc(inks[i],angle+inset/2,sweep-inset,false,style=line)
                                angle+=sweep
                            }
                        }
                        Column(horizontalAlignment=Alignment.CenterHorizontally){
                            Text("%,d".format(Locale.US,total),maxLines=1,
                                fontSize=(if(total<1000)32f else if(total<100000)23f else 15f).div(LocalDensity.current.fontScale.coerceAtLeast(1f)).sp,
                                fontWeight=FontWeight.SemiBold)
                            Text(if(total==1)t("Turn","总轮次") else t("Turns","总轮次"),fontSize=13.sp,color=muted)
                        }
                    }
                }
                @Composable fun legend(modifier:Modifier){
                    Column(modifier){
                        labels.forEachIndexed{i,label->
                            Row(Modifier.fillMaxWidth().heightIn(min=40.dp).semantics(mergeDescendants=true){},
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                                Box(Modifier.size(9.dp).background(inks[i],androidx.compose.foundation.shape.CircleShape))
                                Text(label,Modifier.weight(1f),fontSize=15.sp,lineHeight=20.sp)
                                Text(counts[i].toString(),fontSize=17.sp,fontWeight=FontWeight.SemiBold,
                                    color=if(i==1 && failed>0)inks[i] else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
                if(stack)Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
                    ring()
                    legend(Modifier.fillMaxWidth())
                } else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(22.dp)){
                    ring()
                    legend(Modifier.weight(1f))
                }
            }
            if(days.size>1){
                Section(t("Daily breakdown","按日查看"),remember(m){mutableStateOf(false)}){
                    Column{
                        var limit by remember {mutableIntStateOf(7)}
                        val brief=listOf(t("Done","完成"),t("Failed","失败"),t("Cancelled","取消"))
                        @Composable fun line(date:String,values:List<String>,header:Boolean=false){
                            Row(Modifier.fillMaxWidth().padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
                                Text(date,Modifier.weight(1.35f),fontSize=14.sp,color=muted)
                                for(j in values.indices)Text(values[j],Modifier.weight(if(j==2)1.45f else 1f),
                                    textAlign=TextAlign.End,fontSize=if(header)13.sp else 15.sp,
                                    color=if(header)muted else if(j==1 && values[j]!="0")inks[j] else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        BoxWithConstraints(Modifier.fillMaxWidth()){
                            val compact=maxWidth.value/LocalDensity.current.fontScale<300
                            Column{
                                if(!compact)line("UTC",brief,true)
                                for((i,d) in days.take(limit).withIndex()){
                                    HorizontalDivider()
                                    val values=listOf("completed","failed","cancelled").map{d.optInt(it).toString()}
                                    if(compact){
                                        Text(dates[i],fontWeight=FontWeight.Medium,modifier=Modifier.padding(top=10.dp))
                                        for(j in labels.indices)Row(Modifier.fillMaxWidth().padding(vertical=4.dp)){
                                            Text(labels[j],Modifier.weight(1f),fontSize=14.sp,color=muted)
                                            Text(values[j],fontSize=14.sp)
                                        }
                                    }else line(dates[i],values)
                                }
                            }
                        }
                        if(limit<days.size)TextButton({limit+=7}){Text(t("Earlier days","更早日期"))}
                    }
                }
            }
            if(m.optInt("firstPublicSamples")>0 || m.optInt("toolResults")>0)HorizontalDivider()
        }
    }

    @Composable private fun SkillBreakdown(host:Main,m:JSONObject,zh:Boolean){
        val list=m.optJSONArray("skills") ?: return
        val rows=remember(m){List(list.length()){list.getJSONObject(it)}.filter{it.optInt("toolsN")>0}.sortedByDescending{it.optInt("toolsN")}}
        if(rows.isEmpty())return
        Column(Modifier.fillMaxWidth()){
            HorizontalDivider()
            val hasFailures=rows.any{it.optInt("toolsOk")<it.optInt("toolsN")}
            Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                Text(if(zh)"技能调用" else "Skill calls",Modifier.weight(0.8f),fontWeight=FontWeight.SemiBold)
                Text(if(zh)"成功 / 回执" else "Succeeded / results",Modifier.weight(1.2f),textAlign=TextAlign.End,fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(hasFailures)Spacer(Modifier.width(28.dp))
            }
            @Composable fun skillRow(row:JSONObject){
                val key=row.getString("id")
                val skill=remember(key){host.skills.loggedSkill(key)}
                val name=skill?.name.orEmpty().ifBlank{
                    if(zh)"已移除技能" else "Removed skill"
                }
                val failed=row.optInt("toolsOk")<row.optInt("toolsN")
                var expanded by remember(row){mutableStateOf(false)}
                Row(Modifier.fillMaxWidth().then(if(failed) Modifier.semantics { stateDescription=foldState(zh,expanded) }.clickable(role=Role.Button){expanded=!expanded}.heightIn(min=48.dp) else Modifier)
                    .padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
                    skill?.let{host.skills.artwork(it.id,"icon")}?.let{icon->
                        SkillIcon(icon,name.take(1),Modifier.size(21.dp))
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(name,Modifier.weight(1f),fontSize=15.sp,lineHeight=21.sp)
                    Text("${row.optInt("toolsOk")} / ${row.optInt("toolsN")}",fontWeight=FontWeight.Medium)
                    if(hasFailures){
                        Spacer(Modifier.width(8.dp))
                        if(failed)Glyph("arrow",MaterialTheme.colorScheme.onSurfaceVariant,Modifier.size(20.dp).disclosureRotation(expanded))
                        else Spacer(Modifier.width(20.dp))
                    }
                }
                if(expanded){
                    var result by remember(row){mutableStateOf<Array<String>?>(null)}
                    var ready by remember(row){mutableStateOf(false)}
                    LaunchedEffect(row){
                        result=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){runCatching{host.skills.locateEvent(row)}.getOrNull()}
                        ready=true
                    }
                    val source=result
                    if(source!=null){
                        ListItem(headlineContent={Text(source[0].orEmpty().ifBlank{if(zh)"未命名会话" else "Untitled chat"},maxLines=2)},
                            overlineContent={Text(if(zh)"最近失败的调用" else "Latest failed call")},
                            supportingContent={Text(if(zh)"复制轮次 ID" else "Copy Turn ID")},
                            modifier=Modifier.clickable { host.copyTraceId("Turn ID",source[1],zh) })
                    }else if(ready)SkillNote(if(zh)"原会话已不可用" else "Original chat unavailable")
                }
            }
            val shown=minOf(3,rows.size)
            for(i in 0 until shown) skillRow(rows[i])
            val extra=rows.size-shown
            if(extra>0){
                val label=if(zh)"其他技能 · $extra 项" else if(extra==1)"1 more skill" else "$extra more skills"
                Section(label,remember(m){mutableStateOf(false)}){
                    Column { for(i in shown until rows.size) skillRow(rows[i]) }
                }
            }
        }
    }

    @Composable private fun Reading(zh:Boolean) {
        var slow by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(350); slow=true }
        if (slow) SkillNote(if(zh)"正在读取记录…" else "Reading records…")
    }

    private fun foldState(zh:Boolean,expanded:Boolean)=
        if(zh){if(expanded)"已展开" else "已收起"} else if(expanded)"Expanded" else "Collapsed"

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
                    Column(Modifier.fillMaxWidth().semantics { stateDescription=foldState(zh,expanded) }
                        .clickable(role=Role.Button){expanded=!expanded}.heightIn(min=48.dp).padding(vertical=12.dp)) {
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

    // Reveal only the start of a newly opened section, never the full table.
    // The tab retains its own scroll state. Restoration and data updates must not scroll it.
    @Composable private fun Section(label:String,open:MutableState<Boolean>,content:@Composable ()->Unit){
        val anchor=remember { BringIntoViewRequester() }
        var node by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var height by remember { mutableIntStateOf(0) }
        var target by remember { mutableIntStateOf(0) }
        var previous by remember { mutableStateOf(open.value) }
        val preview=with(LocalDensity.current){112.dp.roundToPx()}
        LaunchedEffect(open.value){
            val opening=open.value && !previous
            previous=open.value
            if(!opening) return@LaunchedEffect
            val row=node?.takeIf { it.isAttached } ?: return@LaunchedEffect
            val origin=row.positionInRoot()
            // Wait for the animated container to have enough scroll range. An early re-tap
            // or dragging the page takes precedence, including a horizontal tab swipe.
            val bottom=snapshotFlow { if(height>=target) target else 0 }.first { it>0 }
            if(row.isAttached && row.positionInRoot()==origin)
                anchor.bringIntoView(Rect(0f,0f,row.size.width.toFloat(),bottom.toFloat()))
        }
        Box(Modifier.fillMaxWidth().bringIntoViewRequester(anchor)
            .onGloballyPositioned { node=it; height=it.size.height }){
            Disclosure(label,open){
                Column(Modifier.fillMaxWidth().onGloballyPositioned { child ->
                    val row=node
                    if(open.value && row!=null && row.isAttached){
                        val header=(child.positionInRoot().y-row.positionInRoot().y).toInt()
                        target=header+minOf(preview,child.size.height)
                    }
                },verticalArrangement=Arrangement.spacedBy(8.dp)) { content() }
            }
        }
    }

    @Composable private fun DiagnosticsLink(host:Main,label:String,summary:String,navigate:()->Unit) {
        Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=navigate).heightIn(min=56.dp)
            .padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)){
            SkillIcon(host.skills.artwork(id,"list-filter"),label,Modifier.size(20.dp))
            Column(Modifier.weight(1f)){
                Text(label,fontWeight=FontWeight.Medium)
                SkillNote(summary)
            }
            Glyph("arrow",MaterialTheme.colorScheme.onSurfaceVariant,Modifier.size(20.dp).rotate(-90f))
        }
    }

    private fun duration(ms:Long)=if(ms<1000)"$ms ms" else "%.1f s".format(ms/1000.0)
}
