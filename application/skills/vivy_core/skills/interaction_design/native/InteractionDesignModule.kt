package app.vivy.android

import org.json.JSONObject

internal class InteractionDesignModule : SkillModule {
    override val id = "interaction_design"
    override val actions = setOf("check")

    override fun execute(guide: SkillGuide, request: JSONObject) {
        if (request.optString("action") != "check") return guide.fail("unavailable")
        guide.finish(JSONObject().put("ok", true).put("data", InteractionCheck.inspect(request)))
    }
}
