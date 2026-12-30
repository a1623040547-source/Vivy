package app.vivy.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

@Composable
private fun ScheduleCondition(label:String, checked:Boolean, change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(checked,role=Role.Switch,onValueChange=change),
        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge)
        Switch(checked,onCheckedChange=null)
    }
}

/** Scheduling starts with a request in the current conversation. Management never needs a model. */
internal fun openSchedules(host:Main){
    val zh=host.outcomes.chinese()
    fun t(en:String,cn:String)=if(zh)cn else en
    val thread=host.thread
    host.pages.open(t("Scheduled tasks","定时任务")){ page->
        var revision by remember {mutableIntStateOf(0)}
        val changed=host.sessions.observe()
        val rows=remember(revision,changed){Schedules.rows(host.versions.db,thread)}
        if(rows.isEmpty()){
            Column(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Glyph("schedule",LocalContentColor.current,Modifier.size(26.dp))
                Text(t("No tasks scheduled in this chat","当前会话还没有定时任务"),
                    style=MaterialTheme.typography.titleLarge)
                Text(t("To schedule a task, go back to this chat and tell Vivy what to do and when.",
                    "返回当前会话，告诉 Vivy 什么时候做什么。"),
                    style=MaterialTheme.typography.bodyLarge)
                Text(t("Example: Summarize today’s changes at 5 pm.",
                    "例如，今天下午五点总结工程改动。"),
                    style=MaterialTheme.typography.bodyMedium,color=LocalContentColor.current.copy(alpha=.72f))
            }
        }else Text(t("In this chat","当前会话"),fontSize=15.sp,fontWeight=FontWeight.Medium)
        for(row in rows){
            val id=row.getInt("id")
            key(id){
                val state=row.getString("state")
                val period=row.getLong("period")/60000
                var editing by remember {mutableStateOf(false)}
                val systemEvent=when(row.getString("event")){
                    "system:charging"->t("Charging starts","开始充电")
                    "system:online"->t("Internet returns","恢复联网")
                    else->null
                }
                fun date()=DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(row.getLong("due")))
                val info=listOfNotNull(
                    systemEvent ?: row.getString("event").ifBlank{date()},
                    if(systemEvent!=null && (state in setOf("armed","done") || row.optInt("pausedEvent")==1))
                        t("Matched","已触发")+" · "+date() else null,
                    if(period>0)t("Every $period min","每 $period 分钟")else null,
                    if(!editing && row.getInt("network")==1)t("Online","联网")else null,
                    if(!editing && row.getInt("charging")==1)t("Charging","充电时")else null
                )
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    var network by remember {mutableStateOf(false)}
                    var charging by remember {mutableStateOf(false)}
                    var editRevision by remember {mutableIntStateOf(0)}
                    var draft by remember(row.getString("body")){ mutableStateOf(row.getString("body")) }
                    var deleting by remember{ mutableStateOf(false) }
                    fun change(action:String){
                        val input=JSONObject().put("id",id).put("action",action)
                        if(action=="update")input.put("prompt",draft).put("network",network)
                            .put("charging",charging).put("expectedRevision",editRevision)
                        runCatching{Schedules.manage(host,thread,input)}
                            .onSuccess{revision++;editing=false}
                            .onFailure{
                                revision++
                                if(action=="update" && Schedules.rows(host.versions.db,thread)
                                        .find{it.getInt("id")==id}?.getInt("revision")!=editRevision){
                                    editing=false
                                    host.message(t("Task changed. Reopen to edit.","任务已变化，请重新打开编辑。"))
                                }else if(systemEvent!=null && action=="resume" && it is IllegalArgumentException)
                                    host.message(t("Resume while disconnected.","请在未充电或未联网时恢复对应订阅。"))
                                else host.message(t("Couldn’t change schedule","未能修改任务"))
                            }
                    }
                    if(editing){
                        OutlinedTextField(value=draft,onValueChange={draft=it},modifier=Modifier.fillMaxWidth(),
                            label={Text(t("Task","任务"))},maxLines=4)
                        ScheduleCondition(t("Require internet","需要联网"),network){network=it}
                        ScheduleCondition(t("Only while charging","仅在充电时"),charging){charging=it}
                    }
                    else Row(Modifier.fillMaxWidth()){
                        val name=row.getString("body")
                        var full by remember(name){mutableStateOf(false)}
                        var clipped by remember(name){mutableStateOf(false)}
                        val expand=if(clipped||full) Modifier.clickable(
                            onClickLabel=if(full)t("Collapse","收起") else t("Read full task","查看完整任务")
                        ){full=!full} else Modifier
                        Text(name,Modifier.weight(1f).then(expand).padding(vertical=10.dp),
                            fontSize=18.sp,lineHeight=25.sp,maxLines=if(full)Int.MAX_VALUE else 3,
                            overflow=TextOverflow.Ellipsis,onTextLayout={if(!full)clipped=it.didOverflowHeight})
                        Box{
                            var options by remember {mutableStateOf(false)}
                            val ink=LocalContentColor.current
                            IconButton({options=true},Modifier.semantics{
                                contentDescription=t("More options for ","更多选项，")+name.take(48)
                            }){Glyph("options",ink.copy(alpha=.7f),Modifier.size(19.dp))}
                            AnchoredMenu(options,{options=false}){
                                if(state in setOf("armed","waiting","paused")){
                                    if(systemEvent==null)DropdownMenuItem(text={Text(t("Edit task","编辑任务"))},
                                        leadingIcon={Glyph("edit",ink,Modifier.size(20.dp))},
                                        onClick={
                                            options=false
                                            draft=name
                                            network=row.getInt("network")==1
                                            charging=row.getInt("charging")==1
                                            editRevision=row.getInt("revision")
                                            editing=true
                                        })
                                    DropdownMenuItem(text={Text(if(state=="paused")t("Resume","恢复") else t("Pause","暂停"))},
                                        leadingIcon={Glyph("schedule",ink,Modifier.size(20.dp))},
                                        onClick={options=false;change(if(state=="paused")"resume" else "pause")})
                                }
                                DropdownMenuItem(text={Text(t("Remove","移除"),color=MaterialTheme.colorScheme.error)},
                                    leadingIcon={Glyph("delete",MaterialTheme.colorScheme.error,Modifier.size(20.dp))},
                                    onClick={options=false;deleting=true})
                            }
                        }
                    }
                    Text(info.joinToString(" · "),fontSize=14.sp,color=LocalContentColor.current.copy(alpha=.68f))
                    val last=when(val outcome=row.optString("last")){
                        "Running"->t("Running","执行中")
                        "Completed","Answered"->t("Completed","已完成")
                        "Failed","Provider failed"->t("Failed","执行失败")
                        "Cancelled"->t("Cancelled","已取消")
                        "Interrupted"->t("Interrupted","已中断")
                        else->outcome
                    }
                    if(last.isNotEmpty())Text(t("Last run · ","最近执行 · ")+last,fontSize=14.sp)
                    if(state=="retired")Text(t("Stopped · Project removed","工程已移除，调度已停止"),fontSize=14.sp)
                    if(state in setOf("armed","waiting","paused")){
                        when(remember(revision,changed,state){Schedules.blocked(host,row)}){
                            "connection"->Text(t("Waiting for the original connection. Switch back or create a new schedule.",
                                "等待原连接。切回原连接，或用当前连接重新创建任务。"),fontSize=14.sp)
                            "background"->Text(t("Allow background use in Connection to run this task.",
                                "需在连接中允许后台使用，才能执行这项任务。"),fontSize=14.sp)
                        }
                    }
                    if(state=="paused")Text(t("Paused","已暂停"),fontSize=14.sp)
                    if(deleting)ConfirmAction(t("Remove schedule?","移除定时任务？"),
                        row.getString("body").take(100)+"\n\n"+t("Future runs will stop. Past messages stay in this chat.","将停止后续执行，保留此会话中的消息。"),
                        t("Remove","移除"),t("Cancel","取消"),{deleting=false},
                        {if(deleting){deleting=false;change("delete")}})
                    if(editing)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                        TextButton({editing=false;draft=row.getString("body")}){Text(t("Cancel","取消"))}
                        TextButton({change("update")},enabled=draft.isNotBlank()){Text(t("Save","保存"))}
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
