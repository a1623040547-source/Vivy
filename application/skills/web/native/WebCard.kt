package app.vivy.android

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable internal fun WebCard(message:MessageContent,c:MessageRenderContext,session:WebSession?){
    fun t(en:String,cn:String)=if(c.zh)cn else en
    val host=c.screen.host
    val job=message.job
    val data=remember(message){runCatching{JSONObject(message.reference)}.getOrNull()} ?: return
    val active=c.active(job) && session!=null
    val prompt=if(active)session?.prompt.orEmpty() else ""
    var state by remember(job){mutableStateOf(JSONObject())}
    var expired by remember(job){mutableStateOf(false)}
    var offline by remember(job){mutableStateOf(false)}
    fun send(action:String,valid:()->Boolean={c.current()}){
        WebClient.send(host,JSONObject().put("job",job).put("action",action),valid){result,_->
            offline=result.has("error")
            if(!offline){
                state=result
                expired=result.optString("tab").isEmpty()
            }
        }
    }
    LaunchedEffect(job,active,prompt){
        if(!active)return@LaunchedEffect
        val scope=this
        val valid={scope.coroutineContext[kotlinx.coroutines.Job]?.isActive==true && c.current()}
        do {
            send("state",valid)
            delay(1200)
        }while(active)
    }
    val paused=state.optBoolean("paused")
    val origin=if(prompt=="site")session?.promptOrigin.orEmpty() else state.optString("origin").ifBlank {data.optString("origin")}
    fun view(take:Boolean){
        if(!c.current())return
        if(expired){if(WebBrowser.allowed(origin))WebBrowser.open(host,origin);return}
        val intent=Intent(host,WebAgentActivity::class.java).putExtra("job",job).putExtra("take",take)
        val pending=session?.answer
        if(prompt=="guide" && pending!=null){
            intent.putExtra("handoff",WebClient.portable(object:android.os.ResultReceiver(android.os.Handler(android.os.Looper.getMainLooper())){
                override fun onReceiveResult(code:Int,result:android.os.Bundle?){
                    if(code==1 && c.active(job) && session.answer===pending)pending("returned")
                }
            }))
        }
        runCatching {host.startActivity(intent)}
            .onFailure {expired=true}
    }
    val status=when {
        offline->t("Browser disconnected","浏览器连接中断")
        data.optString("state")=="declined"->t("Access declined","已拒绝授权")
        state.has("externalApp")->t("Open external app?","网页请求打开外部应用")
        data.optString("state")=="error"->WebFailure.label(data.optString("reason"),data.optInt("http"),c.zh)
        state.optBoolean("failed")->WebFailure.label(state.optString("reason"),state.optInt("http"),c.zh)
        expired->t("Tab closed","标签页已关闭")
        data.optString("state")=="skipped"->t("Step skipped","已跳过这一步")
        !active->t("Finished","已结束")
        paused->t("Manual control","已暂停 · 手动控制")
        prompt=="site"->t("Site access","站点授权")
        prompt=="guide"->t("Your turn","等待接管")
        !state.optBoolean("ready")->t("Loading","加载中")+" ${state.optInt("progress")}%"
        else->when(data.optString("action")){
            "snapshot","read","find"->t("Reading page","正在读取网页")
            "wait"->t("Waiting for page","等待页面响应")
            "screenshot"->t("Capturing page","正在截取网页")
            else->t("Browsing","正在浏览")
        }
    }
    val controls=buildList {
        if(!active)return@buildList
        if(offline)add(t("Reconnect","重新连接") to "retry")
        else if(expired){if(WebBrowser.allowed(origin))add(t("Open site","打开站点") to "view")}
        else if(state.optString("tab").isNotBlank() && prompt!="guide"){
            add((if(state.has("externalApp"))t("Review link","查看跳转") else t("View","查看")) to "view")
            if(active && prompt.isEmpty())add(if(paused)t("Resume","恢复") to "resume" else t("Pause","暂停") to "pause")
            if(active && !paused && prompt.isEmpty())add(t("Take over","接管") to "take")
        }
    }
    WebPanel(origin,status,state.optInt("count"),data.optInt("steps"),c.zh,c.ink,
        offline || state.optBoolean("failed") || data.optString("state")=="error",
        host.skills.artwork("web","icon"),controls,{key->
            when(key){
                "retry"->send("state")
                "view"->view(false)
                "take"->if(c.active(job))view(true)
                else->if(c.active(job))send(key)
            }
        }){
        val answer=session?.answer
        if(active && answer!=null){
            WebDecision(prompt,session.detail,c.zh,c.ink){key->
                if(c.active(job) && session.answer===answer){
                    if(key=="take")view(true) else answer(key)
                }
            }
        }
    }
}

@Composable internal fun WebSettingsPanel(host:Main,zh:Boolean){
    fun t(en:String,cn:String)=if(zh)cn else en
    val colors=MaterialTheme.colorScheme
    val ink=colors.onSurface
    val muted=colors.onSurfaceVariant
    var sites by remember {mutableStateOf(listOf<String>())}
    var pending by remember {mutableStateOf("")}
    var selected by remember {mutableStateOf("")}
    var last by remember {mutableStateOf("")}
    var notice by remember {mutableStateOf("")}
    var failed by remember {mutableStateOf(false)}
    fun run(action:String,origin:String=""){
        if(pending.isNotEmpty())return
        selected=""
        pending=action
        notice=""
        WebClient.send(host,JSONObject().put("action",action).put("origin",origin)){data,_->
            pending=""
            last=action
            failed=data.has("error")
            if(failed){
                notice=t("Couldn’t confirm the result.","未能确认操作结果。")
            } else {
                val message=when(action){
                    "closeAll"->t("All tabs closed","已关闭全部标签页")
                    "cache"->t("Cache cleared","缓存已清除")
                    "clear"->t("Agent site data and permissions cleared","已清除网站数据和授权")
                    "revoke"->t("Access revoked","已撤销授权")
                    else->""
                }
                if(message.isNotEmpty())host.message(message)
                if(action=="clear")sites=emptyList()
                if(action=="revoke")sites=sites-origin
                data.optJSONArray("sites")?.let { rows->sites=List(rows.length()){rows.getString(it)}.sorted() }
            }
        }
    }
    LaunchedEffect(host){run("sites")}
    val ready=pending.isEmpty()
    @Composable fun outcome(key:String){
        if(failed && last==key && notice.isNotEmpty())Text(notice,Modifier.padding(start=34.dp,bottom=8.dp)
            .semantics{liveRegion=LiveRegionMode.Polite},fontSize=14.sp,lineHeight=20.sp,
            color=colors.error)
    }
    @Composable fun action(key:String,icon:String,label:String,detail:String="",confirmation:String="",origin:String=""){
        val danger=key=="clear"
        val ask=selected==key+origin
        val tone=if(danger)colors.error else ink
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled=ready,role=Role.Button){
            if(confirmation.isEmpty())run(key,origin) else selected=key+origin
        }.heightIn(min=54.dp).padding(vertical=10.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)){
            Glyph(icon,tone,Modifier.size(21.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(label,fontWeight=FontWeight.Medium,color=tone,fontSize=16.sp,lineHeight=22.sp)
                if(detail.isNotEmpty())Text(detail,fontSize=14.sp,lineHeight=19.sp,color=muted)
            }
            if(pending==key && key!="revoke")CircularProgressIndicator(Modifier.size(18.dp),color=ink,strokeWidth=2.dp)
            else if(key=="revoke")Text(t("Revoke","撤销"),fontSize=14.sp,color=muted)
        }
        if(ask && ready)ConfirmAction(
            when(key){
                "revoke"->t("Revoke access to $label?","撤销对 $label 的授权？")
                "clear"->t("Clear agent site data?","清除助手的网站数据？")
                else->t("Close all agent tabs?","关闭全部 Agent 标签页？")
            },confirmation,
            when(key){
                "revoke"->t("Revoke","撤销授权")
                "clear"->t("Clear data","清除数据")
                else->t("Close all","全部关闭")
            },t("Cancel","取消"),{selected=""},{if(selected==key+origin)run(key,origin)})
        if(key!="revoke")outcome(key)
    }
    Column(Modifier.fillMaxWidth()){
        HorizontalDivider()
        Text(t("Agent browser","助手浏览器"),Modifier.padding(top=20.dp,bottom=4.dp).semantics{heading()},
            fontSize=17.sp,lineHeight=22.sp,fontWeight=FontWeight.SemiBold)
        if(host.skills.fullAccess){
            Text(t("With Full Access, tasks can use signed-in sites across models. Revoked sites still ask.",
                "完全访问下，切换模型后任务也能使用已登录的网站。已撤销授权的网站仍会询问。"),
                fontSize=14.sp,lineHeight=20.sp,color=muted)
        }else if(sites.isNotEmpty()){
            Text(t("Saved permissions apply to one connection and model.","记住的授权仅适用于当时的连接和模型。"),
                fontSize=14.sp,lineHeight=20.sp,color=muted)
        }
        if(sites.isNotEmpty()){
            for(site in sites)key(site){
                action("revoke","access",site.removePrefix("https://"),
                    confirmation=t("All connections will ask before using this site again.","所有连接再次访问此站点时都会先询问。"),origin=site)
            }
        }
        if(last=="sites" && failed)TextButton({run("sites")},enabled=ready){
            Text(t("Retry loading site permissions","重新读取网站授权"))
        }
        outcome("revoke")
        Text(t("Tabs and site data","标签页与网站数据"), Modifier.padding(top=24.dp,bottom=4.dp).semantics{heading()},
            style=MaterialTheme.typography.labelLarge,color=muted)
        action("closeAll","layers",t("Close all tabs","关闭全部标签页"),
            t("Affects browsing in all chats","影响所有会话中的网页任务"),
            confirmation=t("This can interrupt browsing tasks in other chats.","这可能中断其他会话的网页任务。"))
        HorizontalDivider(Modifier.padding(start=34.dp))
        action("cache","folder",t("Clear cached files","清除缓存文件"),t("Keeps you signed in","保留网站登录状态"))
        HorizontalDivider(Modifier.padding(start=34.dp))
        action("clear","delete",t("Clear agent site data","清除助手的网站数据"),
            t("Signs you out and removes site permissions","退出网站登录并移除网站授权"),
            confirmation=t("Closes all agent tabs, signs out of websites and removes site permissions.",
                "将关闭全部 Agent 标签页，退出网站登录并移除网站授权。"))
    }
}
