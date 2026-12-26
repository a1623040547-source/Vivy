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
    override val routes=setOf("browse","resources")
    @Composable override fun Home(host:Main,item:InstalledSkill,zh:Boolean,open:(String)->Unit) {
        TextButton({open("browse")}) { Text(if(zh)"打开网页" else "Open website") }
        TextButton({open("resources")}) { Text(if(zh)"可读资源" else "Readable resources") }
    }
    @Composable override fun Page(host:Main,route:String,zh:Boolean,hasDraft: Boolean, startChat: () -> Unit, open:(String)->Unit) {
        if(route=="resources") {
            val resources=host.skills.library.installed().find{it.id==id}?.resources.orEmpty()
            Text(if(zh)"已声明资源" else "Declared resources")
            Text(resources.keys.joinToString().ifBlank { if(zh)"没有声明可读资源。网页登录状态不会交给模型。" else "No readable resources declared. Browser credentials stay private." })
            return
        }
        Text(if (zh) "打开网页" else "Open a website", style = MaterialTheme.typography.headlineSmall)
        var address by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("https://") }
        var error by remember { mutableStateOf(false) }
        OutlinedTextField(address,{address=it;error=false},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text("HTTPS")},isError=error)
        Button({error=!WebBrowser.open(host,address.trim())}, Modifier.fillMaxWidth().heightIn(min=50.dp)) { Text(if(zh)"浏览" else "Browse") }
        if(error) Text(if(zh)"无法打开，请检查 HTTPS 地址。" else "Unable to open. Check the HTTPS address.")
        Text(if (zh) "直接在浏览器内登录。登录信息不会传给模型。" else "Sign in directly in the browser. Browser credentials stay private.",
            color=MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        TextButton({open("resources")}) { Text(if(zh)"可读资源" else "Readable resources") }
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
