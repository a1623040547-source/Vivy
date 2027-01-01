package app.vivy.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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

@Composable internal fun SteeringReceipt(text:String,ink:Color) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val data=remember(text){JSONObject(text)}
    val title=when(data.optString("status")){
        "accepted" -> ctx.getString(R.string.vi_turn_accepted)
        "rejected" -> ctx.getString(R.string.vi_turn_rejected)
        else -> ctx.getString(R.string.vi_turn_uncertain)
    }
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End){
        Text(title,style=MaterialTheme.typography.labelMedium,color=ink.copy(alpha=.7f))
        Text(data.optString("text"),color=ink)
    }
}

@Composable internal fun RunningSend(s:ChatScreen,files:Boolean) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val host=s.host
    val queue=host.tasks.queue
    var choosing by remember(s){mutableStateOf(false)}
    var sending by remember(s){mutableStateOf(false)}
    val ink=Color(s.spec.ink)
    var target by remember(s){ mutableStateOf("") }
    var predecessor by remember(s){ mutableStateOf("") }
    Box {
        TextButton({
            target=host.requests.steerTarget()
            predecessor=host.task.optString("taskId")
            choosing=true
        },enabled=!sending && !queue.saving,modifier=Modifier.width(84.dp).heightIn(min=48.dp)
            .semantics {contentDescription=ctx.getString(R.string.vi_turn_options)},contentPadding=PaddingValues(0.dp)) {
            Text(if(sending)ctx.getString(R.string.vi_turn_sending) else ctx.getString(R.string.vi_turn_send_to),color=ink,maxLines=1)
            if(!sending) Glyph("arrow",ink,Modifier.size(16.dp))
        }
        ActionMenu(choosing,{choosing=false},Color(s.spec.paper),282){
            val allowed=!files && target.isNotBlank() && host.requests.canSteer()
            Column(Modifier.fillMaxWidth()){
                ListItem(leadingContent={Glyph("steer",if(allowed)ink else ink.copy(alpha=.5f),Modifier.size(21.dp))},headlineContent={Text(ctx.getString(R.string.vi_turn_steer),fontWeight=FontWeight.Medium)},
                    supportingContent={Text(when {
                        files -> ctx.getString(R.string.vi_turn_files)
                        !allowed -> ctx.getString(R.string.vi_turn_blocked)
                        else -> ctx.getString(R.string.vi_turn_correction)
                    })},modifier=Modifier.clickable(enabled=allowed,role=Role.Button){
                        choosing=false
                        val draft=s.draft
                        val owner=host.thread
                        if(!s.current() || sending || draft.isBlank())return@clickable
                        sending=true
                        if(target!=host.requests.steerTarget() ||
                            !host.requests.steer(UUID.randomUUID().toString(),draft.trim()){status->
                                sending=false
                                if(s.current() && owner==host.thread && s.draft==draft && status=="accepted") {
                                    s.draft=""
                                    host.sessions.consumeSteeredInput(owner,draft)
                                }
                            }){
                            sending=false
                            host.message(ctx.getString(R.string.vi_turn_ended))
                        }
                    },colors=ListItemDefaults.colors(containerColor=Color.Transparent,
                        headlineColor=if(allowed)ink else ink.copy(alpha=.48f)))
                ListItem(leadingContent={Glyph("queue",ink,Modifier.size(21.dp))},headlineContent={Text(ctx.getString(R.string.vi_turn_enqueue),fontWeight=FontWeight.Medium)},
                    supportingContent={Text(ctx.getString(R.string.vi_turn_after))},
                    modifier=Modifier.clickable(role=Role.Button){
                        choosing=false
                        if(s.current() && predecessor==host.task.optString("taskId") && queue.add(s.draft.trim()))s.draft=""
                        else if(s.current())host.message(ctx.getString(R.string.vi_turn_failed))
                    },colors=ListItemDefaults.colors(containerColor=Color.Transparent,headlineColor=ink))
            }
        }
    }
}

@Composable internal fun QueuedMessages(s:ChatScreen,maxHeight:Dp){
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val q=s.host.tasks.queue
    val entries=q.entries()
    if(entries.isEmpty())return
    var open by remember(s){mutableStateOf(false)}
    var editor by remember(s){mutableStateOf<String?>(null)}
    val edit=entries.firstOrNull{ it.id==editor }
    val ink=Color(s.spec.ink)
    val title=(if(s.working)ctx.getString(R.string.vi_turn_queued) else ctx.getString(R.string.vi_turn_paused))+" · "+entries.size
    // Keep the editor reachable even when the IME leaves little vertical space.
    Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).heightIn(max=maxHeight).animateContentSize(tween(150))){
        HorizontalDivider()
        if(edit!=null){
            DisposableEffect(s){ q.editingQueue(true); onDispose { q.editingQueue(false) } }
            var text by remember(edit.id){mutableStateOf(edit.text)}
            val focus=remember(edit.id){androidx.compose.ui.focus.FocusRequester()}
            BackHandler { editor=null }
            Column(Modifier.verticalScroll(rememberScrollState())){
                OutlinedTextField(text,{if(it.length<=4000)text=it},maxLines=4,
                    shape=RoundedCornerShape(14.dp),label={Text(ctx.getString(R.string.vi_turn_edit_message))},
                    modifier=Modifier.fillMaxWidth().focusRequester(focus))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextButton({editor=null}) { Text(ctx.getString(R.string.vi_turn_cancel)) }
                    Spacer(Modifier.weight(1f))
                    Button({if(q.edit(edit.id,text.trim()))editor=null},enabled=!q.saving&&text.isNotBlank()) {
                        Text(ctx.getString(R.string.vi_turn_save))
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
                Glyph("arrow",ink,Modifier.size(18.dp).disclosureRotation(!open))
            }
        }
        if(open){
            if(edit==null){
                BackHandler { open=false }
                LazyColumn(Modifier.fillMaxWidth()){
                    if(!s.working)item{
                        TextButton({q.start();open=false},enabled=!q.saving){Text(ctx.getString(R.string.vi_turn_resume))}
                    }
                    itemsIndexed(entries,key={_,item->item.id}) { i,item->
                        var menu by remember{ mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                            Text((i+1).toString(),Modifier.width(30.dp),color=ink.copy(alpha=.6f))
                            Column(Modifier.weight(1f)){
                                Text(item.text,color=ink,fontSize=15.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
                                if(item.plan || item.effort.isNotBlank())Text(
                                    listOfNotNull(if(item.plan)ctx.getString(R.string.vi_turn_plan) else null,item.effort.takeIf{it.isNotBlank()}).joinToString(" · "),
                                    style=MaterialTheme.typography.labelMedium,color=ink.copy(alpha=.7f))
                                for(file in item.files)Text(file,style=MaterialTheme.typography.bodySmall)
                            }
                            Box {
                                IconButton({menu=true},enabled=!q.saving,modifier=Modifier.semantics{
                                    contentDescription=ctx.getString(R.string.vi_turn_manage, i+1)
                                }) {Glyph("options",ink,Modifier.size(20.dp))}
                                ActionMenu(menu,{menu=false},Color(s.spec.paper),180){
                                    DropdownMenuItem({Text(ctx.getString(R.string.vi_turn_edit))},{menu=false;editor=item.id})
                                    if(i>0)DropdownMenuItem({Text(ctx.getString(R.string.vi_turn_up))},{menu=false;q.move(item.id,-1)})
                                    if(i<entries.lastIndex)DropdownMenuItem({Text(ctx.getString(R.string.vi_turn_down))},{menu=false;q.move(item.id,1)})
                                    DropdownMenuItem({Text(ctx.getString(R.string.vi_turn_remove))},{menu=false;q.remove(item.id)})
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
