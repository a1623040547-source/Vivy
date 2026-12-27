package app.vivy.android

import androidx.compose.foundation.layout.*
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
@Composable internal fun InlineQuestion(s: ChatScreen, key: String, body: String, zh: Boolean) {
    fun t(en:String,cn:String)=if(zh)cn else en
    val message=remember(body){ JSONObject(body) }
    val questions=message.getJSONArray("questions")
    val live=s.host.requests.question(key)
    val ink=Color(s.spec.ink)
    val count=questions.length()
    if(count==0)return
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
        HorizontalDivider()
        if(live==null){
            val state=when(message.optString("state")){
                "answered" -> t("Answered","已回答")
                "skipped" -> t("Skipped","已跳过")
                "cancelled" -> t("Cancelled","已取消")
                else -> t("Request no longer active","请求已失效")
            }
            Text(state,style=MaterialTheme.typography.labelLarge)
            repeat(count) { i ->
                val q=questions.getJSONObject(i)
                Text(q.optString("question"),fontWeight=FontWeight.Medium)
                message.optJSONObject("answers")?.optJSONObject(q.optString("id"))
                    ?.optJSONArray("answers")?.optString(0)?.let { Text(it) }
            }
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
        fun page(n:Int){live.index=n;index=n}
        fun finish(skip:Boolean){
            if(submitted || live!==s.host.requests.question(key))return
            val result=JSONObject()
            if(!skip) repeat(count){i->
                val name=questions.getJSONObject(i).getString("id")
                val value=live.draft[name]?.trim()?.takeIf {it.isNotEmpty()} ?: return page(i)
                result.put(name,JSONObject().put("answers",JSONArray().put(value)))
            }
            submitted=live.reply.complete(result)
        }
        Text(t("Your answer","待回答") + if(count>1)"  ·  ${index+1}/$count" else "",style=MaterialTheme.typography.labelLarge)
        Text(q.getString("question"),style=MaterialTheme.typography.titleMedium)
        if(!q.optBoolean("isSecret")) for(i in 0 until choices.length()){
            val choice=choices.getJSONObject(i)
            val label=choice.getString("label")
            val selected=!custom&&answer==label
            Row(Modifier.fillMaxWidth().selectable(selected,enabled=!submitted,role=Role.RadioButton){
                select(label,false)
            }.heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f).padding(end=12.dp)){
                    Text(label,fontWeight=if(selected)FontWeight.Bold else FontWeight.Medium)
                    val detail=choice.optString("description")
                    if(detail.isNotBlank())Text(detail,style=MaterialTheme.typography.bodyMedium,color=ink.copy(alpha=.72f))
                }
                RadioButton(selected,null,colors=RadioButtonDefaults.colors(selectedColor=ink))
            }
        }
        if(custom||q.optBoolean("isSecret")){
            val focus=remember { FocusRequester() }
            OutlinedTextField(answer,{select(it,true)},modifier=Modifier.fillMaxWidth().focusRequester(focus),
                enabled=!submitted,label={ Text(t("Your reply","自己回答")) },maxLines=5,
                visualTransformation=if(q.optBoolean("isSecret")) PasswordVisualTransformation() else VisualTransformation.None)
            LaunchedEffect(id){if(choices.length()>0&&!q.optBoolean("isSecret"))focus.requestFocus()}
        } else if(q.optBoolean("isOther",true)){
            TextButton({select("",true)},enabled=!submitted){Text(t("Write my own answer","自己回答"),color=ink)}
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            TextButton({if(index>0)page(index-1)else finish(true)},enabled=!submitted){
                Text(if(index>0)t("Previous","上一题") else t("Skip","跳过"),color=ink)
            }
            Spacer(Modifier.weight(1f))
            Button({if(index<count-1)page(index+1)else finish(false)}, enabled=!submitted && answer.isNotBlank(),
                colors=ButtonDefaults.buttonColors(containerColor=ink)){
                Text(if(index<count-1)t("Next","下一题")else t("Submit answer","提交回答"))
            }
        }
    }
}
