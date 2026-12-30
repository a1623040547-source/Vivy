package app.vivy.android

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/** The live RPC owns the draft. Persisted answers are read-only transcript items. */
@Composable internal fun InlineQuestion(s: ChatScreen, key: String, body: String) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val message=remember(body){ JSONObject(body) }
    val questions=message.getJSONArray("questions")
    val live=s.host.requests.question(key)
    val ink=Color(s.spec.ink)
    val count=questions.length()
    if(count==0)return
    val focusManager=LocalFocusManager.current
    val muted=ink.copy(alpha=.72f)
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
        HorizontalDivider(Modifier.padding(bottom=6.dp))
        if(live==null){
            val state=when(message.optString("state")){
                "answered" -> ctx.getString(R.string.vi_question_answered)
                "skipped" -> ctx.getString(R.string.vi_question_skipped)
                "cancelled" -> ctx.getString(R.string.vi_question_cancelled)
                else -> ctx.getString(R.string.vi_question_expired)
            }
            Text(state,style=MaterialTheme.typography.labelLarge,color=muted)
            repeat(count) { i ->
                val q=questions.getJSONObject(i)
                Text(q.optString("question"),color=muted)
                if(q.optBoolean("isSecret"))return@repeat
                message.optJSONObject("answers")?.optJSONObject(q.optString("id"))
                    ?.optJSONArray("answers")?.optString(0)?.let { Text(it,fontWeight=FontWeight.SemiBold) }
            }
            HorizontalDivider()
            return@Column
        }
        var index by remember(live){mutableIntStateOf(live.index)}
        var submitted by remember(live){mutableStateOf(false)}
        val q=questions.getJSONObject(index)
        val id=q.getString("id")
        val choices=q.optJSONArray("options")?:JSONArray()
        var custom by remember(live,id){mutableStateOf(choices.length()==0 || id in live.custom)}
        var answer by remember(live,id){mutableStateOf(live.draft[id].orEmpty())}
        fun select(text:String,other:Boolean){
            answer=text
            custom=other
            if(other) live.custom.add(id) else live.custom.remove(id)
            live.draft[id]=text
        }
        fun page(n:Int){focusManager.clearFocus();live.index=n;index=n}
        fun finish(skip:Boolean){
            if(submitted || live!==s.host.requests.question(key))return
            val result=JSONObject()
            if(!skip) repeat(count){i->
                val name=questions.getJSONObject(i).getString("id")
                val value=live.draft[name]?.trim()?.takeIf {it.isNotEmpty()} ?: return page(i)
                result.put(name,JSONObject().put("answers",JSONArray().put(value)))
            }
            focusManager.clearFocus()
            submitted=live.reply.complete(result)
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text(ctx.getString(R.string.vi_question_waiting),Modifier.weight(1f),color=muted,fontSize=14.sp)
            if(count>1)Text("${index+1} / $count",color=muted,fontSize=14.sp)
        }
        Text(q.getString("question"),fontWeight=FontWeight.SemiBold,fontSize=18.sp,lineHeight=26.sp)
        if(!q.optBoolean("isSecret")) for(i in 0 until choices.length()){
            val choice=choices.getJSONObject(i)
            val label=choice.getString("label")
            val selected=!custom&&answer==label
            val shape=RoundedCornerShape(16.dp)
            val tint by animateColorAsState(if(selected)Color(s.spec.bubble) else Color.Transparent,
                tween(120),label="answer selection")
            Row(Modifier.fillMaxWidth().clip(shape).background(tint)
                .border(1.dp,if(selected)ink else Color(0xffd9dde2),shape)
                .selectable(selected,enabled=!submitted,role=Role.RadioButton){
                    focusManager.clearFocus()
                    select(label,false)
                }.heightIn(min=52.dp).padding(horizontal=14.dp,vertical=12.dp),
                verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f).padding(end=12.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text(label,fontWeight=FontWeight.SemiBold)
                    val detail=choice.optString("description")
                    if(detail.isNotBlank())Text(detail,fontSize=14.sp,lineHeight=21.sp,color=muted)
                }
                RadioButton(selected,null,colors=RadioButtonDefaults.colors(selectedColor=ink,
                    unselectedColor=Color(0xff737980)))
            }
        }
        if(custom||q.optBoolean("isSecret")){
            val focus=remember { FocusRequester() }
            OutlinedTextField(answer,{select(it,true)},modifier=Modifier.fillMaxWidth().focusRequester(focus),
                enabled=!submitted,label={
                    val subject=q.optString("header").trim()
                    Text(listOf(subject,ctx.getString(R.string.vi_question_reply)).filter { it.isNotBlank() }.joinToString(" · "),
                        maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                },maxLines=5,shape=RoundedCornerShape(14.dp),
                keyboardOptions=if(q.optBoolean("isSecret"))KeyboardOptions(keyboardType=KeyboardType.Password)
                    else KeyboardOptions.Default,
                visualTransformation=if(q.optBoolean("isSecret")) PasswordVisualTransformation() else VisualTransformation.None)
            LaunchedEffect(id){if(choices.length()>0&&!q.optBoolean("isSecret"))focus.requestFocus()}
        } else if(q.optBoolean("isOther",true)){
            TextButton({select("",true)},enabled=!submitted){
                Glyph("edit",ink,Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(ctx.getString(R.string.vi_question_custom),color=ink)
            }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
            TextButton({if(index>0)page(index-1)else finish(true)},enabled=!submitted,
                modifier=Modifier.weight(1f,fill=false),contentPadding=PaddingValues(horizontal=4.dp)){
                if(index>0)Glyph("prev",ink,Modifier.size(17.dp))
                Text(when{
                    index>0->ctx.getString(R.string.vi_question_previous)
                    count>1->ctx.getString(R.string.vi_question_skip_all)
                    else->ctx.getString(R.string.vi_question_skip)
                },color=ink)
            }
            Button({if(index<count-1)page(index+1)else finish(false)}, enabled=!submitted && answer.isNotBlank(),
                modifier=Modifier.heightIn(min=48.dp).widthIn(max=190.dp),
                contentPadding=PaddingValues(horizontal=15.dp,vertical=8.dp),
                colors=ButtonDefaults.buttonColors(containerColor=ink,disabledContainerColor=Color(0xffeff0f2),
                    disabledContentColor=Color(0xff666b72))){
                Text(when{
                    index<count-1->ctx.getString(R.string.vi_question_next)
                    count>1->ctx.getString(R.string.vi_question_submit_many, count)
                    else->ctx.getString(R.string.vi_question_submit)
                })
            }
        }
        HorizontalDivider(Modifier.padding(top=4.dp))
    }
}
