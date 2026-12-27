package app.vivy.android


import android.content.Intent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.net.URI
import org.json.JSONObject

internal class WebModule : SkillModule, BrowserService, SkillPages {
    override val routes = setOf("browse")
    @Composable override fun Page(host:Main,route:String,zh:Boolean,open:(String)->Unit) {
        fun t(en:String, cn:String) = if (zh) cn else en
        SkillTitle(t("Browse the web", "浏览网页"))
        SkillNote(t("Sign in or verify your account on the website.", "在网站上完成登录或验证。"))
        var address by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("https://") }
        var error by remember { mutableStateOf(false) }
        fun browse() { error = !WebBrowser.open(host,address.trim()) }
        OutlinedTextField(address,{address=it;error=false},modifier=Modifier.fillMaxWidth(),singleLine=true,
            label={Text(t("HTTPS address","HTTPS 地址"))},isError=error,
            leadingIcon={ SkillIcon(host.skills.artwork(id,"icon"),"Web",Modifier.size(22.dp)) },
            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(
                keyboardType=androidx.compose.ui.text.input.KeyboardType.Uri,
                imeAction=androidx.compose.ui.text.input.ImeAction.Go,autoCorrectEnabled=false),
            keyboardActions=androidx.compose.foundation.text.KeyboardActions(onGo={browse()}),
            shape=MaterialTheme.shapes.medium,
            colors=OutlinedTextFieldDefaults.colors(focusedBorderColor=MaterialTheme.colorScheme.onSurface))
        if(error) Text(if(WebBrowser.allowed(address.trim())) t("Unable to open. Your address has been kept.","未能打开网页，地址已保留。")
            else t("Enter a complete HTTPS address.","请输入完整的 HTTPS 地址。"),color=MaterialTheme.colorScheme.error)
        Button(::browse, Modifier.fillMaxWidth().heightIn(min=50.dp),
            shape=MaterialTheme.shapes.large,
            colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.onSurface)) { Text(t("Browse","浏览")) }
        SkillNote(t("Keep passwords out of chat.","请勿把密码发到聊天里。"))
        val resources=remember { host.skills.library.installed().find{it.id==id}?.resources.orEmpty() }
        if(resources.isNotEmpty()) {
            var shown by remember { mutableStateOf(false) }
            TextButton({shown=!shown}, contentPadding = PaddingValues(vertical = 8.dp)) { Text(if(zh)"可读资源" else "Readable resources") }
            if(shown) for((key,description) in resources) SkillField(key,description)
        }
    }
    override val id = "web"
    override val actions = setOf("status", "open", "guide")

    override fun status(host: Main): JSONObject =
        JSONObject().put("ok", true).put("https", true).put("isolated", true)

    override fun onResult(host: Main, code: Int, result: Int) = WebBrowser.result(host, code, result)

    override fun browserIntent(host: Main, url: String, brief: String): Intent? =
        WebBrowser.guidedIntent(host, url, brief)

    override fun browse(host: Main, url: String, brief: String, done: (Boolean) -> Unit) =
        WebBrowser.guide(host, url, brief) { done(it) }

    override fun execute(guide: SkillGuide, request: JSONObject) {
        val url = request.optString("url")
        if (!WebBrowser.allowed(url)) return guide.fail("invalid")
        val ok = JSONObject().put("ok", true)
        when (request.optString("action")) {
            "guide" -> {
                val brief = request.optString("brief").trim().take(240)
                if (brief.isEmpty()) return guide.fail("invalid")
                guide.external(URI(url).host, brief, guide.t("Open website", "前往网页"), { done ->
                    if (!browse(guide.host, url, brief, done)) done(false)
                }) { guide.finish(ok.put("status", "userReported").put("userReported", true)) }
            }
            "open" -> {
                if (!WebBrowser.open(guide.host, url)) return guide.fail("invalid")
                guide.finish(ok.put("status", "opened").put("origin", "https://" + URI(url).rawAuthority))
            }
            else -> guide.fail("unavailable")
        }
    }
}
