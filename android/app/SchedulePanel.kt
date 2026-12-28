package app.vivy.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/** Scheduling starts with a request in the current conversation. Management never needs a model. */
internal fun openSchedules(host:Main){
    val zh=host.outcomes.chinese()
    fun t(en:String,cn:String)=if(zh)cn else en
    val thread=host.thread
    host.pages.open(t("Scheduled tasks","定时任务")){ page->
        var revision by remember {mutableIntStateOf(0)}
        val changed=host.sessions.observe()
        val rows=remember(revision,changed){Schedules.rows(host.versions.db,thread)}
        Text(t("In this chat","当前会话"),fontSize=15.sp,fontWeight=FontWeight.Medium)
        if(rows.isEmpty()){
            Text(t("Tell Vivy when and what to do.","告诉 Vivy 什么时候做什么。"),fontSize=21.sp,lineHeight=29.sp)
            Text(t("“Tomorrow at 5 pm, summarize this project’s changes.”",
                "“明天下午五点，总结这个工程今天的改动。”"),color=LocalContentColor.current.copy(alpha=.68f))
        }
        for(row in rows){
            val id=row.getInt("id")
            key(id){
                val state=row.getString("state")
                val period=row.getLong("period")/60000
                val info=listOfNotNull(
                    if(row.getString("event").isNotBlank())row.getString("event")
                    else DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(row.getLong("due"))),
                    if(period>0)t("Every $period min","每 $period 分钟")else null,
                    if(row.getInt("network")==1)t("Online","联网")else null,
                    if(row.getInt("charging")==1)t("Charging","充电时")else null
                )
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    var editing by remember {mutableStateOf(false)}
                    var draft by remember(row.getString("body")){ mutableStateOf(row.getString("body")) }
                    var deleting by remember{ mutableStateOf(false) }
                    fun change(action:String){
                        val input=JSONObject().put("id",id).put("action",action)
                        if(action=="update")input.put("prompt",draft)
                        runCatching{Schedules.manage(host,thread,input)}
                            .onSuccess{revision++;editing=false}
                            .onFailure{host.message(t("Couldn’t change schedule","未能修改任务"))}
                    }
                    if(editing) OutlinedTextField(value=draft,onValueChange={draft=it},modifier=Modifier.fillMaxWidth())
                    else Text(row.getString("body"),fontSize=18.sp,lineHeight=25.sp)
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
                    if(state=="paused")Text(t("Paused","已暂停"),fontSize=14.sp)
                    if(deleting)Text(t("Remove this schedule? Past messages stay in this chat.","移除定时任务？已有消息将保留。"))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                        if(deleting || editing){
                            TextButton({editing=false;deleting=false;draft=row.getString("body")}){Text(t("Cancel","取消"))}
                            TextButton({change(if(deleting)"delete" else "update")}){Text(if(deleting)t("Remove","移除")else t("Save","保存"))}
                        }else{
                            if(state!="done"){
                                TextButton({editing=true}){Text(t("Edit","编辑"))}
                                TextButton({change(if(state=="paused")"resume" else "pause")}){
                                    Text(if(state=="paused")t("Resume","恢复") else t("Pause","暂停"))
                                }
                            }
                            TextButton({deleting=true}){Text(t("Remove","移除"))}
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
