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
    val thread=host.thread
    host.pages.open(host.getString(R.string.vi_schedule_title)){ page->
        var revision by remember {mutableIntStateOf(0)}
        val changed=host.sessions.observe()
        val rows=remember(revision,changed){Schedules.rows(host.versions.db,thread)}
        if(rows.isEmpty()){
            Column(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Glyph("schedule",LocalContentColor.current,Modifier.size(26.dp))
                Text(host.getString(R.string.vi_schedule_empty),
                    style=MaterialTheme.typography.titleLarge)
                Text(host.getString(R.string.vi_schedule_instructions),
                    style=MaterialTheme.typography.bodyLarge)
                Text(host.getString(R.string.vi_schedule_example),
                    style=MaterialTheme.typography.bodyMedium,color=LocalContentColor.current.copy(alpha=.72f))
            }
        }else Text(host.getString(R.string.vi_schedule_current_chat),fontSize=15.sp,fontWeight=FontWeight.Medium)
        for(row in rows){
            val id=row.getInt("id")
            key(id){
                val state=row.getString("state")
                val period=row.getLong("period")/60000
                var editing by remember {mutableStateOf(false)}
                val systemEvent=when(row.getString("event")){
                    "system:charging"->host.getString(R.string.vi_schedule_power_started)
                    "system:online"->host.getString(R.string.vi_schedule_network_returned)
                    else->null
                }
                fun date()=DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(row.getLong("due")))
                val info=listOfNotNull(
                    systemEvent ?: row.getString("event").ifBlank{date()},
                    if(systemEvent!=null && (state in setOf("armed","done") || row.optInt("pausedEvent")==1))
                        host.getString(R.string.vi_schedule_matched)+" · "+date() else null,
                    if(period>0)host.getString(R.string.vi_schedule_period, period)else null,
                    if(!editing && row.getInt("network")==1)host.getString(R.string.vi_schedule_online)else null,
                    if(!editing && row.getInt("charging")==1)host.getString(R.string.vi_schedule_charging)else null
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
                                    host.message(host.getString(R.string.vi_schedule_changed))
                                }else if(systemEvent!=null && action=="resume" && it is IllegalArgumentException)
                                    host.message(host.getString(R.string.vi_schedule_resume_condition))
                                else host.message(host.getString(R.string.vi_schedule_change_failed))
                            }
                    }
                    if(editing){
                        OutlinedTextField(value=draft,onValueChange={draft=it},modifier=Modifier.fillMaxWidth(),
                            label={Text(host.getString(R.string.vi_schedule_task))},maxLines=4)
                        ScheduleCondition(host.getString(R.string.vi_schedule_require_network),network){network=it}
                        ScheduleCondition(host.getString(R.string.vi_schedule_require_power),charging){charging=it}
                    }
                    else Row(Modifier.fillMaxWidth()){
                        val name=row.getString("body")
                        var full by remember(name){mutableStateOf(false)}
                        var clipped by remember(name){mutableStateOf(false)}
                        val expand=if(clipped||full) Modifier.clickable(
                            onClickLabel=if(full)host.getString(R.string.vi_schedule_collapse) else host.getString(R.string.vi_schedule_read_more)
                        ){full=!full} else Modifier
                        Text(name,Modifier.weight(1f).then(expand).padding(vertical=10.dp),
                            fontSize=18.sp,lineHeight=25.sp,maxLines=if(full)Int.MAX_VALUE else 3,
                            overflow=TextOverflow.Ellipsis,onTextLayout={if(!full)clipped=it.didOverflowHeight})
                        Box{
                            var options by remember {mutableStateOf(false)}
                            val ink=LocalContentColor.current
                            IconButton({options=true},Modifier.semantics{
                                contentDescription=host.getString(R.string.vi_schedule_options, name.take(48))
                            }){Glyph("options",ink.copy(alpha=.7f),Modifier.size(19.dp))}
                            AnchoredMenu(options,{options=false}){
                                if(state in setOf("armed","waiting","paused")){
                                    if(systemEvent==null)DropdownMenuItem(text={Text(host.getString(R.string.vi_schedule_edit))},
                                        leadingIcon={Glyph("edit",ink,Modifier.size(20.dp))},
                                        onClick={
                                            options=false
                                            draft=name
                                            network=row.getInt("network")==1
                                            charging=row.getInt("charging")==1
                                            editRevision=row.getInt("revision")
                                            editing=true
                                        })
                                    DropdownMenuItem(text={Text(if(state=="paused")host.getString(R.string.vi_schedule_resume) else host.getString(R.string.vi_schedule_pause))},
                                        leadingIcon={Glyph("schedule",ink,Modifier.size(20.dp))},
                                        onClick={options=false;change(if(state=="paused")"resume" else "pause")})
                                }
                                DropdownMenuItem(text={Text(host.getString(R.string.vi_schedule_remove),color=MaterialTheme.colorScheme.error)},
                                    leadingIcon={Glyph("delete",MaterialTheme.colorScheme.error,Modifier.size(20.dp))},
                                    onClick={options=false;deleting=true})
                            }
                        }
                    }
                    Text(info.joinToString(" · "),fontSize=14.sp,color=LocalContentColor.current.copy(alpha=.68f))
                    val last=when(val outcome=row.optString("last")){
                        "Running"->host.getString(R.string.vi_schedule_running)
                        "Completed","Answered"->host.getString(R.string.vi_schedule_completed)
                        "Failed","Provider failed"->host.getString(R.string.vi_schedule_failed)
                        "Cancelled"->host.getString(R.string.vi_schedule_cancelled)
                        "Interrupted"->host.getString(R.string.vi_schedule_interrupted)
                        else->outcome
                    }
                    if(last.isNotEmpty())Text(host.getString(R.string.vi_schedule_last, last),fontSize=14.sp)
                    if(state=="retired")Text(host.getString(R.string.vi_schedule_removed),fontSize=14.sp)
                    if(state in setOf("armed","waiting","paused")){
                        when(remember(revision,changed,state){Schedules.blocked(host,row)}){
                            "connection"->Text(host.getString(R.string.vi_schedule_connection),fontSize=14.sp)
                            "background"->Text(host.getString(R.string.vi_schedule_background),fontSize=14.sp)
                        }
                    }
                    if(state=="paused")Text(host.getString(R.string.vi_schedule_paused),fontSize=14.sp)
                    if(deleting)ConfirmAction(host.getString(R.string.vi_schedule_remove_title),
                        row.getString("body").take(100)+"\n\n"+host.getString(R.string.vi_schedule_remove_note),
                        host.getString(R.string.vi_schedule_remove),host.getString(R.string.vi_workspace_cancel),{deleting=false},
                        {if(deleting){deleting=false;change("delete")}})
                    if(editing)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                        TextButton({editing=false;draft=row.getString("body")}){Text(host.getString(R.string.vi_workspace_cancel))}
                        TextButton({change("update")},enabled=draft.isNotBlank()){Text(host.getString(R.string.vi_workspace_save))}
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
