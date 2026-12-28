package app.vivy.android

import android.content.Intent
import androidx.compose.foundation.layout.*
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
    var sites by remember {mutableStateOf(listOf<String>())}
    var notice by remember {mutableStateOf("")}
    var confirm by remember {mutableStateOf(false)}
    fun run(action:String,origin:String=""){
        WebClient.send(host,JSONObject().put("action",action).put("origin",origin)){data,_->
            if(data.has("error"))notice=t("Unavailable","操作未完成") else {
                if(action!="sites")notice=t("Done","已完成")
                if(action=="clear")sites=emptyList()
                if(action=="revoke")sites=sites-origin
                data.optJSONArray("sites")?.let { rows->sites=List(rows.length()){rows.getString(it)} }
            }
        }
    }
    LaunchedEffect(host){run("sites")}
    HorizontalDivider()
    SkillTitle(t("Agent browser","Agent 浏览器"))
    SkillNote(t("Site permissions apply to the selected connection and model. Revoking removes access for all connections.","站点权限仅用于授权时的连接和模型。撤销将取消所有连接对该站点的授权。"))
    if(sites.isNotEmpty())SkillNote(t("Remembered sites","已授权站点"))
    for(site in sites)Row(verticalAlignment=Alignment.CenterVertically){
        Text(site,Modifier.weight(1f));TextButton({run("revoke",site)}){Text(t("Revoke","撤销"))}
    }
    Column(Modifier.fillMaxWidth()){
        for((action,label) in listOf("closeAll" to t("Close all tabs","关闭全部标签页"),
                "cache" to t("Clear cached files","清除缓存文件"),
                "clear" to t("Clear site data and sign-ins","清除网站数据和登录状态"))){
            TextButton({if(action=="clear")confirm=true else run(action)},Modifier.fillMaxWidth(),
                contentPadding=PaddingValues(vertical=10.dp)){
                Text(label,Modifier.weight(1f),color=if(action=="clear")MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    if(notice.isNotEmpty())SkillNote(notice)
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text(t("Close all tabs and clear site data and grants?","关闭所有标签页并清除网站数据和授权？"))},
        confirmButton={TextButton({confirm=false;run("clear")}){Text(t("Clear","清除"))}},
        dismissButton={TextButton({confirm=false}){Text(t("Cancel","取消"))}})
}
