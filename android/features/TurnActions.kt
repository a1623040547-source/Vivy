package app.vivy.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.util.UUID

@Composable internal fun SteeringReceipt(text:String,zh:Boolean,ink:Color) {
    val data=remember(text){JSONObject(text)}
    val title=when(data.optString("status")){
        "accepted" -> if(zh)"已引导本轮" else "Sent to current turn"
        "rejected" -> if(zh)"本轮未接收" else "Not accepted"
        else -> if(zh)"未确认送达，未重发" else "Delivery unknown · not resent"
    }
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End){
        Text(title,style=MaterialTheme.typography.labelMedium,color=ink.copy(alpha=.7f))
        Text(data.optString("text"),color=ink)
    }
}

@Composable internal fun RunningSend(s:ChatScreen,zh:Boolean,files:Boolean) {
    val host=s.host
    val queue=host.tasks.queue
    var choosing by remember(s){mutableStateOf(false)}
    var sending by remember(s){mutableStateOf(false)}
    val ink=Color(s.spec.ink)
    fun t(en:String,cn:String)=if(zh)cn else en
    var target by remember(s){ mutableStateOf("") }
    var predecessor by remember(s){ mutableStateOf("") }
    Box {
        TextButton({
            target=host.requests.steerTarget()
            predecessor=host.task.optString("taskId")
            choosing=true
        },enabled=!sending && !queue.saving,modifier=Modifier.width(84.dp).heightIn(min=48.dp)
            .semantics {contentDescription=t("Send options","发送选项")},contentPadding=PaddingValues(0.dp)) {
            Text(if(sending)t("Sending…","发送中…") else t("Send to","发送到"),color=ink,maxLines=1)
            if(!sending) Glyph("arrow",ink,Modifier.size(16.dp))
        }
        ActionMenu(choosing,{choosing=false},Color(s.spec.paper),282){
            val allowed=!files && target.isNotBlank() && host.requests.canSteer()
            Column(Modifier.fillMaxWidth()){
                ListItem(leadingContent={Glyph("steer",if(allowed)ink else ink.copy(alpha=.5f),Modifier.size(21.dp))},headlineContent={Text(t("Steer this turn","引导本轮"),fontWeight=FontWeight.Medium)},
                    supportingContent={Text(when {
                        files -> t("Files can be queued for a new turn.","附件可加入下一轮。")
                        !allowed -> t("This turn cannot accept input now.","当前步骤暂时无法接收补充。")
                        else -> t("Send a correction while the task is running.","把补充交给正在执行的任务。")
                    })},modifier=Modifier.clickable(enabled=allowed,role=Role.Button){
                        choosing=false
                        val draft=s.draft
                        if(!s.current() || sending || draft.isBlank())return@clickable
                        sending=true
                        if(target!=host.requests.steerTarget() ||
                            !host.requests.steer(UUID.randomUUID().toString(),draft.trim()){status->
                                sending=false
                                if(s.current() && s.draft==draft && status=="accepted")s.draft=""
                            }){
                            sending=false
                            host.message(t("Turn ended. Draft kept.","本轮已结束，草稿已保留。"))
                        }
                    },colors=ListItemDefaults.colors(containerColor=Color.Transparent,
                        headlineColor=if(allowed)ink else ink.copy(alpha=.48f)))
                ListItem(leadingContent={Glyph("queue",ink,Modifier.size(21.dp))},headlineContent={Text(t("Add to queue","加入队列"),fontWeight=FontWeight.Medium)},
                    supportingContent={Text(t("Start after this task finishes.","当前任务完成后按顺序开始。"))},
                    modifier=Modifier.clickable(role=Role.Button){
                        choosing=false
                        if(s.current() && predecessor==host.task.optString("taskId") && queue.add(s.draft.trim()))s.draft=""
                        else if(s.current())host.message(t("Could not queue. Draft kept.","未能加入队列，草稿已保留。"))
                    },colors=ListItemDefaults.colors(containerColor=Color.Transparent,headlineColor=ink))
            }
        }
    }
}

@Composable internal fun QueuedMessages(s:ChatScreen,zh:Boolean,maxHeight:Dp){
    val q=s.host.tasks.queue
    val entries=q.entries()
    if(entries.isEmpty())return
    var open by remember(s){mutableStateOf(false)}
    var editor by remember(s){mutableStateOf<String?>(null)}
    val edit=entries.firstOrNull{ it.id==editor }
    fun t(en:String,cn:String)=if(zh)cn else en
    val ink=Color(s.spec.ink)
    val title=(if(s.working)t("Queued","排队中") else t("Queue paused","队列已暂停"))+" · "+entries.size
    // Keep the editor reachable even when the IME leaves little vertical space.
    Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).heightIn(max=maxHeight).animateContentSize(tween(150))){
        HorizontalDivider()
        if(edit!=null){
            var text by remember(edit.id){mutableStateOf(edit.text)}
            val focus=remember(edit.id){androidx.compose.ui.focus.FocusRequester()}
            BackHandler { editor=null }
            Column(Modifier.verticalScroll(rememberScrollState())){
                OutlinedTextField(text,{if(it.length<=4000)text=it},maxLines=4,
                    shape=RoundedCornerShape(14.dp),label={Text(t("Edit queued message","修改队列消息"))},
                    modifier=Modifier.fillMaxWidth().focusRequester(focus))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextButton({editor=null}) { Text(t("Cancel","取消")) }
                    Spacer(Modifier.weight(1f))
                    Button({if(q.edit(edit.id,text.trim()))editor=null},enabled=!q.saving&&text.isNotBlank()) {
                        Text(t("Save","保存"))
                    }
                }
            }
            LaunchedEffect(edit.id){focus.requestFocus()}
        }else{
            Row(Modifier.fillMaxWidth().clickable(role=Role.Button){open=!open}
                .heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Glyph("queue",ink,Modifier.size(20.dp))
                Text(title,Modifier.weight(1f),fontSize=15.sp,fontWeight=FontWeight.Medium,color=ink)
                Glyph("arrow",ink,Modifier.size(18.dp).rotate(if(open)0f else 180f))
            }
        }
        if(open){
            DisposableEffect(s){ q.reviewing(true); onDispose { q.reviewing(false) } }
            if(edit==null){
                BackHandler { open=false }
                LazyColumn(Modifier.fillMaxWidth()){
                    if(!s.working)item{
                        TextButton({q.start();open=false},enabled=!q.saving){Text(t("Continue queue","继续队列"))}
                    }
                    itemsIndexed(entries,key={_,item->item.id}) { i,item->
                        var menu by remember{ mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                            Text((i+1).toString(),Modifier.width(30.dp),color=ink.copy(alpha=.6f))
                            Column(Modifier.weight(1f)){
                                Text(item.text,color=ink,fontSize=15.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
                                if(item.plan || item.effort.isNotBlank())Text(
                                    listOfNotNull(if(item.plan)t("Plan","计划") else null,item.effort.takeIf{it.isNotBlank()}).joinToString(" · "),
                                    style=MaterialTheme.typography.labelMedium,color=ink.copy(alpha=.7f))
                                for(file in item.files)Text(file,style=MaterialTheme.typography.bodySmall)
                            }
                            Box {
                                IconButton({menu=true},enabled=!q.saving,modifier=Modifier.semantics{
                                    contentDescription=t("Manage queued message ","管理队列消息 ")+(i+1)
                                }) {Glyph("options",ink,Modifier.size(20.dp))}
                                ActionMenu(menu,{menu=false},Color(s.spec.paper),180){
                                    DropdownMenuItem({Text(t("Edit","编辑"))},{menu=false;editor=item.id})
                                    if(i>0)DropdownMenuItem({Text(t("Move up","上移"))},{menu=false;q.move(item.id,-1)})
                                    if(i<entries.lastIndex)DropdownMenuItem({Text(t("Move down","下移"))},{menu=false;q.move(item.id,1)})
                                    DropdownMenuItem({Text(t("Remove","撤回"))},{menu=false;q.remove(item.id)})
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
