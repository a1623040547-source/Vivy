package app.vivy.android

import androidx.compose.ui.graphics.Color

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
    @Composable override fun Page(host:Main,route:String,zh:Boolean,hasDraft: Boolean, startChat: () -> Unit, open:(String)->Unit) {
        SkillIllustration(host.skills.artwork(id,"illustration"))
        SkillTitle(if(zh)"打开网页，\n自己登录。" else "Sign in on the site. Continue in chat.")
        Text(if(zh)"在网站上完成验证，再回到会话继续。请勿把密码发到聊天里。" else "Complete verification on the site. Keep passwords out of chat.")
        var address by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("https://") }
        var error by remember { mutableStateOf(false) }
        OutlinedTextField(address,{address=it;error=false},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text(if(zh)"HTTPS 地址" else "HTTPS address")},isError=error,
            colors=OutlinedTextFieldDefaults.colors(focusedBorderColor=androidx.compose.ui.graphics.Color(0xff245f9e)))
        if(error) Text(if(WebBrowser.allowed(address.trim())) (if(zh)"未能打开网页，地址已保留。" else "Unable to open. Your address has been kept.")
            else (if(zh)"请输入完整的 HTTPS 地址。" else "Enter a complete HTTPS address."),color=MaterialTheme.colorScheme.error)
        Button({error=!WebBrowser.open(host,address.trim())}, Modifier.fillMaxWidth().heightIn(min=50.dp),colors=ButtonDefaults.buttonColors(containerColor=androidx.compose.ui.graphics.Color(0xff21578e))) { Text(if(zh)"浏览" else "Browse") }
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
