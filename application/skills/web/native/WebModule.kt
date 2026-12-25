package app.vivy.android

import android.content.Intent
import java.net.URI
import org.json.JSONObject

internal class WebModule : SkillModule, BrowserService {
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
