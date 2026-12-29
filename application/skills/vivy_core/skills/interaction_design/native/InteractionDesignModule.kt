package app.vivy.android

import org.json.JSONObject

internal class InteractionDesignModule : SkillModule, SkillPages {
    override val routes=setOf("compare")
    @androidx.compose.runtime.Composable
    override fun Page(host:Main,route:String,zh:Boolean,open:(String)->Unit)=ComparisonStudio(host,zh)

    override val id = "interaction_design"
    override val actions = setOf("check","sources","publish")

    override fun execute(guide: SkillGuide, request: JSONObject) {
        when (request.optString("action")) {
            "sources" -> return guide.comparison(null)
            "publish" -> {
                val check=InteractionCheck.inspect(request)
                if (!check.optBoolean("valid") || check.optString("type")!="comparison" || request.has("receipt"))
                    return guide.fail("invalid")
                return guide.comparison(request.getJSONObject("source"))
            }
            "check" -> Unit
            else -> return guide.fail("unavailable")
        }
        guide.finish(JSONObject().put("ok", true).put("data", InteractionCheck.inspect(request)))
    }
}
