package app.vivy.android


import android.content.Intent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class WebModule : MessageProvider, BrowserService, SkillPages {
    private val sessions=mutableStateMapOf<String,WebSession>()
    override val types=setOf("browser")
    @Composable override fun Render(message:MessageContent,context:MessageRenderContext){
        WebCard(message,context,sessions[message.job])
    }
    override val routes = setOf("browse")
    @Composable override fun Page(host:Main,route:String,zh:Boolean,open:(String)->Unit) {
        fun t(en:String, cn:String) = if (zh) cn else en
        val colors=MaterialTheme.colorScheme
        var address by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        fun browse() {
            val input=address.trim()
            val url=if(input.contains("://"))input else "https://$input"
            error=when{
                !WebBrowser.allowed(url)->t("Enter an HTTPS address.","请输入 HTTPS 网址。")
                !WebBrowser.open(host,url)->t("Couldn’t open this page. Try again.","未能打开网页，请重试。")
                else->""
            }
        }
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            val label=t("HTTPS address","HTTPS 网址")
            TextField(address,{address=it;error=""},modifier=Modifier.fillMaxWidth().semantics{contentDescription=label},
                singleLine=true,placeholder={Text(label)},isError=error.isNotEmpty(),
                leadingIcon={SkillIcon(host.skills.artwork(id,"icon"),"Web",Modifier.size(21.dp))},
                trailingIcon={
                    val action=t("Browse","浏览")
                    IconButton(::browse,Modifier.semantics{contentDescription=action},enabled=address.isNotBlank(),
                        colors=IconButtonDefaults.filledIconButtonColors(containerColor=colors.onSurface,contentColor=colors.surface,
                            disabledContainerColor=androidx.compose.ui.graphics.Color.Transparent,disabledContentColor=colors.onSurfaceVariant)){
                        Glyph("send",LocalContentColor.current,Modifier.size(20.dp).rotate(90f))
                    }
                },
                keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType=androidx.compose.ui.text.input.KeyboardType.Uri,
                    imeAction=androidx.compose.ui.text.input.ImeAction.Go,autoCorrectEnabled=false),
                keyboardActions=androidx.compose.foundation.text.KeyboardActions(onGo={browse()}),
                shape=androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
                colors=TextFieldDefaults.colors(focusedContainerColor=colors.surfaceVariant,unfocusedContainerColor=colors.surfaceVariant,
                    errorContainerColor=colors.surfaceVariant,focusedIndicatorColor=androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor=androidx.compose.ui.graphics.Color.Transparent,errorIndicatorColor=androidx.compose.ui.graphics.Color.Transparent))
            if(error.isNotEmpty())Text(error,color=colors.error,fontSize=14.sp,lineHeight=20.sp)
            Text(t("To sign in for an agent task, take over the tab in chat.","为任务登录网站时，请在会话中接管对应标签页。"),
                color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
        }
        WebSettingsPanel(host,zh)
        val resources=remember { host.skills.library.installed().find{it.id==id}?.resources.orEmpty() }
        if(resources.isNotEmpty()) {
            var shown by remember { mutableStateOf(false) }
            TextButton({shown=!shown}, contentPadding = PaddingValues(vertical = 8.dp)) { Text(if(zh)"可读资源" else "Readable resources") }
            if(shown) for((key,description) in resources) SkillField(key,description)
        }
    }
    override val id = "web"
    override val actions = setOf("search","fetch","status","open","guide","switch","tabs","close","navigate","snapshot","read","find",
        "click","fill","select","press","scroll","wait","screenshot")

    override fun status(host: Main): JSONObject =
        JSONObject().put("ok", android.webkit.WebView.getCurrentWebViewPackage()!=null).put("https", true).put("isolated", true)

    override fun onResult(host: Main, code: Int, result: Int) = WebBrowser.result(host, code, result)

    override fun browserIntent(host: Main, url: String, brief: String): Intent? =
        WebBrowser.guidedIntent(host, url, brief)

    override fun browse(host: Main, url: String, brief: String, done: (Boolean) -> Unit) =
        WebBrowser.guide(host, url, brief) { done(it) }

    override fun execute(guide: SkillGuide, request: JSONObject) {
        if (request.optString("action") in setOf("search","fetch")) {
            guide.host.knowledge.request(request) { result ->
                val receipt = if (result.optBoolean("ok")) JSONObject().put("ok",true)
                    else SkillSpace.failure(result.optString("reason","unavailable"))
                guide.finish(receipt.put("data",result))
            }
            return
        }
        val session=sessions.getOrPut(guide.taskKey){WebSession(guide.host,guide.taskKey)}
        session.execute(guide,request)
    }
    override fun cancel(thread:String){
        sessions.values.filter{it.thread==thread}.forEach { it.stop();sessions.remove(it.job) }
    }
}
