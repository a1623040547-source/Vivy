package app.vivy.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun RunningSend(s:ChatScreen,zh:Boolean,files:Boolean) {
    val host=s.host
    val queue=host.tasks.queue
    var choosing by remember(s){mutableStateOf(false)}
    var sending by remember(s){mutableStateOf(false)}
    val ink=Color(s.spec.ink)
    fun t(en:String,cn:String)=if(zh)cn else en
    var target by remember(s){ mutableStateOf("") }
    var predecessor by remember(s){ mutableStateOf("") }
    TextButton({
        target=host.requests.steerTarget()
        predecessor=host.task.optString("taskId")
        choosing=true
    },enabled=!sending && !queue.saving,modifier=Modifier.width(84.dp).heightIn(min=48.dp)
        .semantics {contentDescription=t("Send options","发送选项")},contentPadding=PaddingValues(0.dp)) {
        Text(if(sending)t("Sending…","发送中…") else t("Send to…","发送到…"),color=ink,maxLines=1)
    }
    if(!choosing)return
    ModalBottomSheet({choosing=false},containerColor=Color(s.spec.paper)){
        val allowed=!files && target.isNotBlank() && host.requests.canSteer()
        Column(Modifier.padding(bottom=16.dp)){
            ListItem(headlineContent={Text(t("Steer this turn","引导本轮"),fontWeight=FontWeight.Medium)},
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
            ListItem(headlineContent={Text(t("Add to queue","加入队列"),fontWeight=FontWeight.Medium)},
                supportingContent={Text(t("Start after this task finishes.","当前任务完成后按顺序开始。"))},
                modifier=Modifier.clickable(role=Role.Button){
                    choosing=false
                    if(s.current() && predecessor==host.task.optString("taskId") && queue.add(s.draft.trim()))s.draft=""
                },colors=ListItemDefaults.colors(containerColor=Color.Transparent,headlineColor=ink))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun QueuedMessages(s:ChatScreen,zh:Boolean){
    val q=s.host.tasks.queue
    val entries=q.entries()
    if(entries.isEmpty())return
    var open by remember(s){mutableStateOf(false)}
    fun t(en:String,cn:String)=if(zh)cn else en
    val ink=Color(s.spec.ink)
    val title=t("Queued","排队中")+" · "+entries.size
    Row(Modifier.fillMaxWidth().clickable {open=true}.heightIn(min=48.dp).padding(horizontal=20.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Text(title,fontWeight=FontWeight.Medium,color=ink)
        val first=entries.first()
        Text(first.text.ifBlank{first.files.joinToString()},Modifier.weight(1f),maxLines=1,
            overflow=TextOverflow.Ellipsis,color=ink.copy(alpha=.72f))
        Glyph("arrow",ink)
    }
    if(!open)return
    DisposableEffect(s){ q.reviewing(true); onDispose { q.reviewing(false) } }
    ModalBottomSheet({open=false},containerColor=Color(s.spec.paper)){
        Row(Modifier.fillMaxWidth().padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically){
            Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
            if(!s.working)TextButton({q.start();open=false},enabled=!q.saving){
                Text(t("Continue queue","继续队列"),color=ink)
            }
        }
        LazyColumn(Modifier.fillMaxWidth().imePadding(),contentPadding=PaddingValues(20.dp)){
            itemsIndexed(entries,key={_,item->item.id}) { i,item->
                var menu by remember{ mutableStateOf(false) }
                var editing by remember{mutableStateOf(false)}
                var text by remember(item.text){mutableStateOf(item.text)}
                Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Text((i+1).toString(),Modifier.width(30.dp),color=ink.copy(alpha=.6f))
                    Column(Modifier.weight(1f)){
                        if(editing){
                            OutlinedTextField(text,{if(it.length<=4000)text=it},maxLines=6)
                            Row {
                                TextButton({text=item.text;editing=false}) {Text(t("Cancel","取消"),color=ink)}
                                TextButton({if(q.edit(item.id,text.trim()))editing=false},
                                    enabled=!q.saving&&(text.isNotBlank()||item.files.isNotEmpty())) {Text(t("Save","保存"),color=ink)}
                            }
                        } else Text(item.text,color=ink)
                        if(item.plan || item.effort.isNotBlank())Text(
                            listOfNotNull(if(item.plan)t("Plan","计划") else null,item.effort.takeIf{it.isNotBlank()}).joinToString(" · "),
                            style=MaterialTheme.typography.labelMedium,color=ink.copy(alpha=.7f))
                        for(file in item.files)Text(file,style=MaterialTheme.typography.bodySmall)
                    }
                    if(!editing) Box {
                        IconButton({menu=true},enabled=!q.saving,modifier=Modifier.semantics{
                            contentDescription=t("Manage queued message ","管理队列消息 ")+(i+1)
                        }) {Text("•••",color=ink)}
                        DropdownMenu(menu,{menu=false},containerColor=Color(s.spec.paper)){
                            DropdownMenuItem({Text(t("Edit","编辑"))},{menu=false;editing=true})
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
